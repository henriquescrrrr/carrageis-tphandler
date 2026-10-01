package pt.henrique.tphandler.teleport;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import pt.henrique.tphandler.TPHandler;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Central manager for all teleportation warmups and execution.
 */
public class TeleportManager implements Listener {

    private final TPHandler plugin;
    private final Map<UUID, WarmupTask> activeWarmups = new ConcurrentHashMap<>();

    public TeleportManager(TPHandler plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    /**
     * Check if a player currently has an active warmup.
     */
    public boolean hasActiveWarmup(UUID uuid) {
        return activeWarmups.containsKey(uuid);
    }

    /**
     * Cancel any active warmup for a player.
     */
    public void cancelWarmup(UUID uuid, String reason) {
        WarmupTask task = activeWarmups.remove(uuid);
        if (task != null && !task.isCancelled()) {
            task.cancelWarmup(reason);
        }
    }

    /**
     * Start a warmup to teleport a player to a fixed location (e.g. /home).
     */
    public void startWarmup(Player player, Location destination, TeleportType type) {
        startWarmup(player, null, destination, type, null);
    }

    /**
     * Start a warmup to teleport a player to another player (e.g. TPA).
     */
    public void startWarmup(Player player, UUID targetPlayerUuid, Location destination, TeleportType type) {
        startWarmup(player, targetPlayerUuid, destination, type, null);
    }

    /**
     * Start a warmup and report the outcome to the caller.
     *
     * @param outcome called on the main thread with {@code true} only when the player
     *                actually arrived, and {@code false} when the warmup was cancelled
     *                or {@link Player#teleport(Location)} refused (another plugin
     *                cancelled {@code PlayerTeleportEvent}, or the destination could
     *                not be loaded). Callers that charged for the teleport must refund
     *                on {@code false}. May be null.
     */
    public void startWarmup(Player player, UUID targetPlayerUuid, Location destination, TeleportType type,
                            Consumer<Boolean> outcome) {
        UUID uuid = player.getUniqueId();

        // Cancel any existing warmup
        if (hasActiveWarmup(uuid)) {
            cancelWarmup(uuid, "warmup-cancelled-moved");
        }

        // Send warmup start message with the real configured duration
        int warmupSeconds = plugin.getConfig().getInt("teleport.warmup-seconds", 5);


        plugin.getLangManager().send(player, "warmup-start",
                Map.of("time", String.valueOf(warmupSeconds)));

        WarmupTask task = new WarmupTask(plugin, uuid, targetPlayerUuid, destination, type,
                // On complete
                (warmup) -> {
                    activeWarmups.remove(uuid);
                    Player p = Bukkit.getPlayer(uuid);
                    if (p == null || !p.isOnline()) {
                        report(outcome, false);
                        return;
                    }

                    Location dest = warmup.getDestination();
                    // For TPA, get current location of target
                    if (warmup.getTargetPlayerUuid() != null && warmup.getType() == TeleportType.TPA) {
                        Player target = Bukkit.getPlayer(warmup.getTargetPlayerUuid());
                        if (target == null || !target.isOnline()) {
                            plugin.getLangManager().send(p, "warmup-cancelled-target-offline");
                            report(outcome, false);
                            return;
                        }
                        dest = target.getLocation();
                    }

                    // teleport() returns false when PlayerTeleportEvent was cancelled
                    // (a claim plugin refusing the destination, for instance) or the
                    // destination chunk could not be loaded. Reporting success here
                    // would tell a paying player they arrived when they did not.
                    boolean teleported = p.teleport(dest);
                    plugin.getLangManager().send(p, teleported ? "warmup-teleported" : "teleport-failed");
                    report(outcome, teleported);
                },
                // On cancel
                (warmup) -> {
                    activeWarmups.remove(uuid);
                    Player p = Bukkit.getPlayer(uuid);
                    if (p != null && p.isOnline() && warmup.getCancelReason() != null) {
                        warmup.sendCancelFeedback(p, warmup.getCancelReason());
                    }
                    report(outcome, false);
                }
        );

        activeWarmups.put(uuid, task);
        task.start();
    }

    private static void report(Consumer<Boolean> outcome, boolean success) {
        if (outcome != null) outcome.accept(success);
    }

    /**
     * Listen for damage events to cancel warmups if configured.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDamage(EntityDamageEvent event) {
        if (!plugin.getConfig().getBoolean("teleport.cancel-on-damage", true)) return;
        if (!(event.getEntity() instanceof Player player)) return;

        UUID uuid = player.getUniqueId();
        if (activeWarmups.containsKey(uuid)) {
            cancelWarmup(uuid, "warmup-cancelled-damage");
        }
    }
}
// end of file
