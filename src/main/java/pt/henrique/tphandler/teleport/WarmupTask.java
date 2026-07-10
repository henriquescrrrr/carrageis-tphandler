package pt.henrique.tphandler.teleport;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import pt.henrique.tphandler.TPHandler;

import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Represents an active warmup for a teleport.
 * Runs every tick (20 ticks/s).
 */
public class WarmupTask extends BukkitRunnable {

    private final TPHandler plugin;
    private final UUID playerUuid;
    private final UUID targetPlayerUuid; // nullable, for TPA
    private final Location destination;
    private final TeleportType type;
    private final int warmupSeconds;
    private final Location startBlockLocation;
    private final Consumer<WarmupTask> onComplete;
    private final Consumer<WarmupTask> onCancel;

    private int ticksElapsed = 0;
    private int lastAnnouncedSecond = -1;
    private boolean cancelled = false;
    private String cancelReason = null;

    // Active bossbar (if feedback mode is BOSSBAR)
    private BossBar bossBar = null;

    // Config cache
    private final boolean cancelOnMove;
    private final boolean cancelOnCombat;
    private final boolean cancelOnTargetCombat;
    private final String movementStrict;
    private final String feedbackMode;

    public WarmupTask(TPHandler plugin, UUID playerUuid, UUID targetPlayerUuid,
                      Location destination, TeleportType type,
                      Consumer<WarmupTask> onComplete, Consumer<WarmupTask> onCancel) {
        this.plugin = plugin;
        this.playerUuid = playerUuid;
        this.targetPlayerUuid = targetPlayerUuid;
        this.destination = destination;
        this.type = type;
        this.onComplete = onComplete;
        this.onCancel = onCancel;

        // Clamp: a negative warmup would flip the completion math and any progress division.
        this.warmupSeconds = Math.max(0, plugin.getConfig().getInt("teleport.warmup-seconds", 5));
        this.cancelOnMove = plugin.getConfig().getBoolean("teleport.cancel-on-move", true);
        this.cancelOnCombat = plugin.getConfig().getBoolean("combatlog.cancel-if-enters-combat-during-warmup", true);
        this.cancelOnTargetCombat = plugin.getConfig().getBoolean("combatlog.cancel-if-target-enters-combat-during-warmup", true);
        this.movementStrict = plugin.getConfig().getString("teleport.movement-strict", "BLOCK");
        this.feedbackMode = plugin.getConfig().getString("teleport.feedback.mode", "ACTIONBAR");

        Player player = Bukkit.getPlayer(playerUuid);
        if (player != null) {
            this.startBlockLocation = player.getLocation().clone();
        } else {
            this.startBlockLocation = null;
        }
    }

    public void start() {
        // Create bossbar upfront so it shows immediately
        Player player = Bukkit.getPlayer(playerUuid);
        if ("BOSSBAR".equalsIgnoreCase(feedbackMode) && player != null) {
            bossBar = createBossBar(player, warmupSeconds);
            player.showBossBar(bossBar);
        }

        this.runTaskTimer(plugin, 0L, 1L); // every tick
    }

    @Override
    public void run() {
        Player player = Bukkit.getPlayer(playerUuid);
        if (player == null || !player.isOnline()) {
            cancelWarmup("warmup-cancelled-target-offline");
            return;
        }

        // Check movement
        if (cancelOnMove && startBlockLocation != null) {
            Location current = player.getLocation();
            boolean moved;
            if ("EXACT".equalsIgnoreCase(movementStrict)) {
                moved = current.getX() != startBlockLocation.getX()
                        || current.getY() != startBlockLocation.getY()
                        || current.getZ() != startBlockLocation.getZ();
            } else {
                // BLOCK mode
                moved = current.getBlockX() != startBlockLocation.getBlockX()
                        || current.getBlockY() != startBlockLocation.getBlockY()
                        || current.getBlockZ() != startBlockLocation.getBlockZ();
            }
            if (moved) {
                cancelWarmup("warmup-cancelled-moved");
                return;
            }
        }

        // Check combat
        if (cancelOnCombat && plugin.getCombatLogHook().isInCombat(player)) {
            cancelWarmup("warmup-cancelled-combat");
            return;
        }

        // Check target player (for TPA)
        if (targetPlayerUuid != null) {
            Player target = Bukkit.getPlayer(targetPlayerUuid);
            if (target == null || !target.isOnline()) {
                cancelWarmup("warmup-cancelled-target-offline");
                return;
            }
            if (cancelOnTargetCombat && plugin.getCombatLogHook().isInCombat(target)) {
                cancelWarmup("warmup-cancelled-target-combat");
                return;
            }
        }

        // Increment first so tick 0 is never the "done" tick
        ticksElapsed++;

        // secondsElapsed=0 on ticks 1-20, =1 on ticks 21-40, etc.
        int secondsElapsed = (ticksElapsed - 1) / 20;
        int remainingSeconds = warmupSeconds - secondsElapsed;

        if (secondsElapsed != lastAnnouncedSecond && remainingSeconds > 0) {
            lastAnnouncedSecond = secondsElapsed;
            sendProgressFeedback(player, remainingSeconds);
        }

        // Check if warmup is complete
        if (ticksElapsed >= warmupSeconds * 20) {
            removeBossBar(player);
            try {
                this.cancel();
            } catch (IllegalStateException ignored) {}
            onComplete.accept(this);
        }
    }

    /**
     * Send the ongoing countdown feedback (green/normal).
     */
    private void sendProgressFeedback(Player player, int remainingSeconds) {
        Map<String, String> replacements = Map.of("time", String.valueOf(remainingSeconds));

        switch (feedbackMode.toUpperCase()) {
            case "ACTIONBAR" -> player.sendActionBar(
                    plugin.getLangManager().getNoPrefix(player, "warmup-countdown", replacements));
            case "CHAT" -> player.sendMessage(
                    plugin.getLangManager().get(player, "warmup-countdown", replacements));
            case "BOSSBAR" -> {
                if (bossBar != null) {
                    float progress = (float) remainingSeconds / warmupSeconds;
                    bossBar.progress(Math.max(0f, Math.min(1f, progress)));
                    bossBar.name(plugin.getLangManager().getNoPrefix(player, "warmup-countdown", replacements));
                }
            }
            default -> {}
        }
    }

    /**
     * Send the cancel feedback through the active feedback channel (red), then also in chat.
     */
    public void sendCancelFeedback(Player player, String messageKey) {
        Component cancelMsg = plugin.getLangManager().getNoPrefix(player, "warmup-cancel-feedback", Map.of(
                "reason", plugin.getLangManager().getRaw(player, messageKey)
        ));

        switch (feedbackMode.toUpperCase()) {
            case "ACTIONBAR" -> player.sendActionBar(cancelMsg);
            case "BOSSBAR" -> {
                if (bossBar != null) {
                    // Turn bossbar red and set message, then it will be removed shortly after
                    bossBar.color(BossBar.Color.RED);
                    bossBar.progress(1f);
                    bossBar.name(cancelMsg);
                    // Remove after 2 seconds
                    Bukkit.getScheduler().runTaskLater(plugin, () -> removeBossBar(player), 40L);
                } else {
                    player.sendActionBar(cancelMsg);
                }
            }
            default -> {}
        }
        // Always also send in chat (with prefix)
        plugin.getLangManager().send(player, messageKey);
    }

    public void cancelWarmup(String reason) {
        if (cancelled) return;
        cancelled = true;
        cancelReason = reason;
        removeBossBar(Bukkit.getPlayer(playerUuid));
        try {
            this.cancel();
        } catch (IllegalStateException ignored) {}
        onCancel.accept(this);
    }

    private BossBar createBossBar(Player player, int remainingSeconds) {
        String colorStr = plugin.getConfig().getString("teleport.feedback.bossbar.color", "BLUE");
        String styleStr = plugin.getConfig().getString("teleport.feedback.bossbar.style", "SOLID");

        BossBar.Color color;
        try {
            color = BossBar.Color.valueOf(colorStr.toUpperCase());
        } catch (IllegalArgumentException e) {
            color = BossBar.Color.BLUE;
        }

        BossBar.Overlay overlay;
        try {
            overlay = BossBar.Overlay.valueOf(styleStr.toUpperCase());
        } catch (IllegalArgumentException e) {
            overlay = BossBar.Overlay.PROGRESS;
        }

        Component name = plugin.getLangManager().getNoPrefix(player, "warmup-countdown",
                Map.of("time", String.valueOf(remainingSeconds)));
        return BossBar.bossBar(name, 1f, color, overlay);
    }

    private void removeBossBar(Player player) {
        if (bossBar != null && player != null) {
            player.hideBossBar(bossBar);
            bossBar = null;
        }
    }

    // Getters
    public UUID getPlayerUuid() { return playerUuid; }
    public UUID getTargetPlayerUuid() { return targetPlayerUuid; }
    public Location getDestination() { return destination; }
    public TeleportType getType() { return type; }
    public String getCancelReason() { return cancelReason; }
    public boolean isCancelled() { return cancelled; }
    public String getFeedbackMode() { return feedbackMode; }
}

