package pt.henrique.tphandler.tpa;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import pt.henrique.tphandler.TPHandler;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages TPA requests and sessions:
 * - PENDING requests (awaiting /tpaccept)
 * - Active sessions with state machine (ACCEPT_COUNTDOWN → WARMUP → TELEPORT)
 * - BossBar countdowns for both players
 * - Movement/combat/damage checks during WARMUP
 * - Cancellation with automatic economy refund
 */
public class TpaManager implements Listener {

    private final TPHandler plugin;

    // ==================== Pending Requests (PENDING state) ====================
    // target UUID -> TpaRequest
    private final Map<UUID, TpaRequest> pendingRequests = new ConcurrentHashMap<>();
    // sender UUID -> target UUID (outgoing tracking)
    private final Map<UUID, UUID> outgoingRequests = new ConcurrentHashMap<>();
    // sender UUID -> last request timestamp (cooldown)
    private final Map<UUID, Long> cooldowns = new ConcurrentHashMap<>();

    // ==================== Active Sessions (ACCEPT_COUNTDOWN / WARMUP) ====================
    // requester UUID -> TpaSession
    private final Map<UUID, TpaSession> sessionsByRequester = new ConcurrentHashMap<>();
    // target UUID -> TpaSession
    private final Map<UUID, TpaSession> sessionsByTarget = new ConcurrentHashMap<>();

    public TpaManager(TPHandler plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        startExpiryTask();
    }

    // ==================================================================================
    //  PENDING Request Management
    // ==================================================================================

    public void createRequest(UUID senderUuid, UUID targetUuid) {
        long timeoutMs = plugin.getConfig().getInt("tpa.request-timeout-seconds", 60) * 1000L;
        TpaRequest request = new TpaRequest(senderUuid, targetUuid, timeoutMs);
        pendingRequests.put(targetUuid, request);
        outgoingRequests.put(senderUuid, targetUuid);
        cooldowns.put(senderUuid, System.currentTimeMillis());
    }

    public TpaRequest getRequestForTarget(UUID targetUuid) {
        TpaRequest request = pendingRequests.get(targetUuid);
        if (request != null && request.isExpired()) {
            removeRequest(targetUuid);
            return null;
        }
        return request;
    }

    public boolean hasOutgoingRequest(UUID senderUuid) {
        UUID targetUuid = outgoingRequests.get(senderUuid);
        if (targetUuid == null) return false;
        TpaRequest request = pendingRequests.get(targetUuid);
        if (request == null || request.isExpired()) {
            outgoingRequests.remove(senderUuid);
            return false;
        }
        return true;
    }

    public void removeRequest(UUID targetUuid) {
        TpaRequest request = pendingRequests.remove(targetUuid);
        if (request != null) {
            outgoingRequests.remove(request.getSenderUuid());
        }
    }

    /**
     * Cancel a pending outgoing request by the sender. Used by /tpa cancel.
     */
    public void cancelOutgoingRequest(UUID senderUuid) {
        UUID targetUuid = outgoingRequests.remove(senderUuid);
        if (targetUuid != null) {
            TpaRequest request = pendingRequests.remove(targetUuid);

            // Refund if charged on request
            if (request != null && request.isChargedOnRequest()) {
                double cost = plugin.getConfig().getDouble("tpa.cost", 400.0);
                Player sender = Bukkit.getPlayer(senderUuid);
                if (sender != null && sender.isOnline()) {
                    plugin.getEconomyManager().deposit(sender, cost);
                    plugin.getLangManager().send(sender, "tpa-refunded",
                            Map.of("amount", plugin.getEconomyManager().format(cost)));
                }
            }

            // Notify target
            Player target = Bukkit.getPlayer(targetUuid);
            Player sender = Bukkit.getPlayer(senderUuid);
            String senderName = sender != null ? sender.getName() : "Unknown";
            if (target != null && target.isOnline()) {
                plugin.getLangManager().send(target, "tpa-cancelled-by-requester",
                        Map.of("player", senderName));
            }
        }
    }

    // ==================== Cooldowns ====================

    public boolean isOnCooldown(UUID senderUuid) {
        Long lastRequest = cooldowns.get(senderUuid);
        if (lastRequest == null) return false;
        long cooldownMs = plugin.getConfig().getInt("tpa.cooldown-seconds", 10) * 1000L;
        return System.currentTimeMillis() - lastRequest < cooldownMs;
    }

    public int getRemainingCooldown(UUID senderUuid) {
        Long lastRequest = cooldowns.get(senderUuid);
        if (lastRequest == null) return 0;
        long cooldownMs = plugin.getConfig().getInt("tpa.cooldown-seconds", 10) * 1000L;
        long elapsed = System.currentTimeMillis() - lastRequest;
        long remaining = cooldownMs - elapsed;
        return remaining > 0 ? (int) Math.ceil(remaining / 1000.0) : 0;
    }

    // ==================== Session Queries ====================

    public TpaSession getSessionByRequester(UUID uuid) {
        return sessionsByRequester.get(uuid);
    }

    public TpaSession getSessionByTarget(UUID uuid) {
        return sessionsByTarget.get(uuid);
    }

    /**
     * Check if a player is involved in an active TPA session (as requester or target).
     */
    public boolean hasActiveSession(UUID uuid) {
        return sessionsByRequester.containsKey(uuid) || sessionsByTarget.containsKey(uuid);
    }

    // ==================================================================================
    //  Accepted Flow: ACCEPT_COUNTDOWN → WARMUP → TELEPORT
    // ==================================================================================

    /**
     * Start the accepted TPA flow after /tpaccept.
     * @param chargedAmount the amount charged in currency units (0 if not charged)
     */
    public void startAcceptedFlow(UUID requesterUuid, UUID targetUuid, double chargedAmount) {
        TpaSession session = new TpaSession(requesterUuid, targetUuid);
        session.setState(TpaState.ACCEPT_COUNTDOWN);
        session.setCountdownStartTime(System.currentTimeMillis());

        if (chargedAmount > 0) {
            session.markCharged(chargedAmount);
        }

        sessionsByRequester.put(requesterUuid, session);
        sessionsByTarget.put(targetUuid, session);

        // Cancel any existing HOME/DEATHCHEST warmup for the requester
        if (plugin.getTeleportManager().hasActiveWarmup(requesterUuid)) {
            plugin.getTeleportManager().cancelWarmup(requesterUuid, "warmup-cancelled-moved");
        }

        Player requester = Bukkit.getPlayer(requesterUuid);
        Player target = Bukkit.getPlayer(targetUuid);
        // Clamp: a negative value would make runTaskLater throw and break BossBar math.
        int countdownSeconds = Math.max(0, plugin.getConfig().getInt("tpa.accept-countdown-seconds", 3));

        // Notify requester that accept was received
        if (requester != null) {
            plugin.getLangManager().send(requester, "tpa-accept-countdown-requester",
                    Map.of("player", target != null ? target.getName() : "Unknown"));
        }

        // Show BossBar to target during accept countdown
        boolean showBossbar = plugin.getConfig().getBoolean("tpa.show-bossbar-both", true);
        if (showBossbar && target != null) {
            BossBar targetBar = createBossBar();
            String requesterName = requester != null ? requester.getName() : "Unknown";
            targetBar.name(plugin.getLangManager().getNoPrefix(target, "tpa-accept-countdown-bar",
                    Map.of("player", requesterName, "time", String.valueOf(countdownSeconds))));
            target.showBossBar(targetBar);
            session.setTargetBossBar(targetBar);
        }

        // Start BossBar progress update task (every 2 ticks)
        BukkitTask bossBarTask = Bukkit.getScheduler().runTaskTimer(plugin,
                () -> updateSessionBossBars(session), 2L, 2L);
        session.setBossBarTask(bossBarTask);

        // Schedule transition from ACCEPT_COUNTDOWN → WARMUP
        BukkitTask countdownTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (session.getState() != TpaState.ACCEPT_COUNTDOWN) return;
            transitionToWarmup(session);
        }, countdownSeconds * 20L);
        session.setCountdownTask(countdownTask);
    }

    /**
     * Transition from ACCEPT_COUNTDOWN to WARMUP phase.
     */
    private void transitionToWarmup(TpaSession session) {
        Player requester = Bukkit.getPlayer(session.getRequester());
        Player target = Bukkit.getPlayer(session.getTarget());

        if (requester == null || !requester.isOnline()) {
            cancelSession(session, CancelReason.REQUESTER_OFFLINE);
            return;
        }
        if (target == null || !target.isOnline()) {
            cancelSession(session, CancelReason.TARGET_OFFLINE);
            return;
        }

        session.setState(TpaState.WARMUP);
        session.setWarmupStartTime(System.currentTimeMillis());
        session.setStartLocation(requester.getLocation().clone());

        // Clamp: a negative value would make runTaskLater throw and break BossBar math.
        int warmupSeconds = Math.max(0, plugin.getConfig().getInt("tpa.warmup-seconds", 5));
        boolean showBossbar = plugin.getConfig().getBoolean("tpa.show-bossbar-both", true);

        // Show BossBar to requester: "Teleporting in {time}s — don't move!"
        BossBar requesterBar = createBossBar();
        requesterBar.name(plugin.getLangManager().getNoPrefix(requester, "warmup-bar-requester",
                Map.of("time", String.valueOf(warmupSeconds))));
        requester.showBossBar(requesterBar);
        session.setRequesterBossBar(requesterBar);

        // Update/create target BossBar: "{player} is teleporting to you in {time}s"
        if (showBossbar) {
            if (session.getTargetBossBar() != null) {
                target.hideBossBar(session.getTargetBossBar());
            }
            BossBar targetBar = createBossBar();
            targetBar.name(plugin.getLangManager().getNoPrefix(target, "warmup-bar-target",
                    Map.of("player", requester.getName(), "time", String.valueOf(warmupSeconds))));
            target.showBossBar(targetBar);
            session.setTargetBossBar(targetBar);
        }

        // Schedule teleport execution after warmup
        BukkitTask warmupTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (session.getState() != TpaState.WARMUP) return;
            executeTeleport(session);
        }, warmupSeconds * 20L);
        session.setWarmupTask(warmupTask);
    }

    /**
     * Execute the teleport after successful warmup.
     */
    private void executeTeleport(TpaSession session) {
        session.setState(TpaState.TELEPORTING);
        cleanupBossBars(session);

        Player requester = Bukkit.getPlayer(session.getRequester());
        Player target = Bukkit.getPlayer(session.getTarget());

        if (requester == null || !requester.isOnline()) {
            session.setState(TpaState.CANCELLED);
            refundIfCharged(session);
            removeSession(session);
            return;
        }
        if (target == null || !target.isOnline()) {
            plugin.getLangManager().send(requester, "warmup-cancelled-target-offline");
            session.setState(TpaState.CANCELLED);
            refundIfCharged(session);
            removeSession(session);
            return;
        }

        // Teleport requester to target's current location.
        // teleport() returns false when another plugin cancelled PlayerTeleportEvent
        // (a claim refusing the destination) or the destination could not be loaded.
        // The requester has already paid at this point, so a refused teleport has to
        // refund rather than report success.
        if (!requester.teleport(target.getLocation())) {
            plugin.getLangManager().send(requester, "teleport-failed");
            session.setState(TpaState.CANCELLED);
            refundIfCharged(session);
            removeSession(session);
            return;
        }
        session.setState(TpaState.COMPLETED);

        plugin.getLangManager().send(requester, "warmup-teleported");

        removeSession(session);
    }

    // ==================================================================================
    //  Session Cancellation with Refund
    // ==================================================================================

    /**
     * Cancel an active TPA session. Handles task cleanup, BossBar removal,
     * economy refund, and messaging for both players.
     */
    public void cancelSession(TpaSession session, CancelReason reason) {
        if (session.getState() == TpaState.COMPLETED || session.getState() == TpaState.CANCELLED) return;

        session.setState(TpaState.CANCELLED);

        // Cancel scheduled tasks
        cancelTask(session.getCountdownTask());
        cancelTask(session.getWarmupTask());
        cancelTask(session.getBossBarTask());

        // Remove BossBars
        cleanupBossBars(session);

        // Refund if money was charged
        refundIfCharged(session);

        // Send messages based on reason
        Player requester = Bukkit.getPlayer(session.getRequester());
        Player target = Bukkit.getPlayer(session.getTarget());
        String requesterName = requester != null ? requester.getName() : "Unknown";
        String targetName = target != null ? target.getName() : "Unknown";

        switch (reason) {
            case REQUESTER_MOVED -> {
                if (requester != null) plugin.getLangManager().send(requester, "tpa-cancelled-moved");
                if (target != null) plugin.getLangManager().send(target, "tpa-cancelled-other-moved",
                        Map.of("player", requesterName));
            }
            case REQUESTER_CANCELLED -> {
                if (requester != null) plugin.getLangManager().send(requester, "tpa-cancelled-by-you");
                if (target != null) plugin.getLangManager().send(target, "tpa-cancelled-by-requester",
                        Map.of("player", requesterName));
            }
            case TARGET_DENIED -> {
                if (requester != null) plugin.getLangManager().send(requester, "tpa-denied-sender",
                        Map.of("player", targetName));
                if (target != null) plugin.getLangManager().send(target, "tpa-denied",
                        Map.of("player", requesterName));
            }
            case TIMEOUT -> {
                if (requester != null) plugin.getLangManager().send(requester, "tpa-timeout",
                        Map.of("player", targetName));
                if (target != null) plugin.getLangManager().send(target, "tpa-timeout-target",
                        Map.of("player", requesterName));
            }
            case REQUESTER_OFFLINE -> {
                if (target != null && target.isOnline())
                    plugin.getLangManager().send(target, "warmup-cancelled-target-offline");
            }
            case TARGET_OFFLINE -> {
                if (requester != null && requester.isOnline())
                    plugin.getLangManager().send(requester, "warmup-cancelled-target-offline");
            }
            case REQUESTER_COMBAT -> {
                if (requester != null) plugin.getLangManager().send(requester, "warmup-cancelled-combat");
                if (target != null) plugin.getLangManager().send(target, "tpa-cancelled-other-moved",
                        Map.of("player", requesterName));
            }
            case TARGET_COMBAT -> {
                if (requester != null) plugin.getLangManager().send(requester, "warmup-cancelled-target-combat");
                if (target != null) plugin.getLangManager().send(target, "warmup-cancelled-combat");
            }
            case REQUESTER_DAMAGE -> {
                if (requester != null) plugin.getLangManager().send(requester, "warmup-cancelled-damage");
                if (target != null) plugin.getLangManager().send(target, "tpa-cancelled-other-moved",
                        Map.of("player", requesterName));
            }
        }

        removeSession(session);
    }

    private void refundIfCharged(TpaSession session) {
        if (!session.wasCharged()) return;
        double amount = session.getChargedAmount();
        plugin.getEconomyManager().depositAsync(session.getRequester(), amount, "TPHandler: TPA refund")
                .thenAccept(result -> {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        Player requester = Bukkit.getPlayer(session.getRequester());
                        if (requester != null && requester.isOnline()) {
                            String formatted = plugin.getEconomyManager().format(amount);
                            plugin.getLangManager().send(requester, "tpa-refunded",
                                    Map.of("amount", formatted));
                        }
                    });
                });
    }

    // ==================================================================================
    //  BossBar Updates
    // ==================================================================================

    private void updateSessionBossBars(TpaSession session) {
        TpaState state = session.getState();
        if (state == TpaState.CANCELLED || state == TpaState.COMPLETED || state == TpaState.TELEPORTING) {
            cancelTask(session.getBossBarTask());
            return;
        }

        Player requester = Bukkit.getPlayer(session.getRequester());
        Player target = Bukkit.getPlayer(session.getTarget());

        if (state == TpaState.ACCEPT_COUNTDOWN) {
            int totalSeconds = Math.max(1, plugin.getConfig().getInt("tpa.accept-countdown-seconds", 3));
            long elapsed = System.currentTimeMillis() - session.getCountdownStartTime();
            int remaining = Math.max(0, totalSeconds - (int) (elapsed / 1000));
            float progress = Math.max(0f, Math.min(1f, (float) remaining / totalSeconds));

            BossBar targetBar = session.getTargetBossBar();
            if (targetBar != null && target != null) {
                String requesterName = requester != null ? requester.getName() : "Unknown";
                targetBar.progress(progress);
                targetBar.name(plugin.getLangManager().getNoPrefix(target, "tpa-accept-countdown-bar",
                        Map.of("player", requesterName, "time", String.valueOf(remaining))));
            }
        } else if (state == TpaState.WARMUP) {
            int totalSeconds = Math.max(1, plugin.getConfig().getInt("tpa.warmup-seconds", 5));
            long elapsed = System.currentTimeMillis() - session.getWarmupStartTime();
            int remaining = Math.max(0, totalSeconds - (int) (elapsed / 1000));
            float progress = Math.max(0f, Math.min(1f, (float) remaining / totalSeconds));

            BossBar requesterBar = session.getRequesterBossBar();
            if (requesterBar != null && requester != null) {
                requesterBar.progress(progress);
                requesterBar.name(plugin.getLangManager().getNoPrefix(requester, "warmup-bar-requester",
                        Map.of("time", String.valueOf(remaining))));
            }

            BossBar targetBar = session.getTargetBossBar();
            if (targetBar != null && target != null) {
                String requesterName = requester != null ? requester.getName() : "Unknown";
                targetBar.progress(progress);
                targetBar.name(plugin.getLangManager().getNoPrefix(target, "warmup-bar-target",
                        Map.of("player", requesterName, "time", String.valueOf(remaining))));
            }

            // Combat checks during warmup
            if (requester != null && plugin.getConfig().getBoolean("combatlog.cancel-if-enters-combat-during-warmup", true)
                    && plugin.getCombatLogHook().isInCombat(requester)) {
                cancelSession(session, CancelReason.REQUESTER_COMBAT);
                return;
            }
            if (target != null && plugin.getConfig().getBoolean("combatlog.cancel-if-target-enters-combat-during-warmup", true)
                    && plugin.getCombatLogHook().isInCombat(target)) {
                cancelSession(session, CancelReason.TARGET_COMBAT);
            }
        }
    }

    // ==================================================================================
    //  Event Listeners
    // ==================================================================================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        if (!plugin.getConfig().getBoolean("teleport.cancel-on-move", true)) return;

        UUID uuid = event.getPlayer().getUniqueId();
        TpaSession session = sessionsByRequester.get(uuid);
        if (session == null || session.getState() != TpaState.WARMUP) return;

        Location from = event.getFrom();
        Location to = event.getTo();

        String strict = plugin.getConfig().getString("teleport.movement-strict", "BLOCK");
        boolean moved;
        if ("EXACT".equalsIgnoreCase(strict)) {
            moved = from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ();
        } else {
            moved = from.getBlockX() != to.getBlockX()
                    || from.getBlockY() != to.getBlockY()
                    || from.getBlockZ() != to.getBlockZ();
        }

        if (moved) {
            cancelSession(session, CancelReason.REQUESTER_MOVED);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDamage(EntityDamageEvent event) {
        if (!plugin.getConfig().getBoolean("teleport.cancel-on-damage", true)) return;
        if (!(event.getEntity() instanceof Player player)) return;

        UUID uuid = player.getUniqueId();
        TpaSession session = sessionsByRequester.get(uuid);
        if (session != null && session.getState() == TpaState.WARMUP) {
            cancelSession(session, CancelReason.REQUESTER_DAMAGE);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();

        TpaSession reqSession = sessionsByRequester.get(uuid);
        if (reqSession != null && reqSession.getState() != TpaState.COMPLETED
                && reqSession.getState() != TpaState.CANCELLED) {
            cancelSession(reqSession, CancelReason.REQUESTER_OFFLINE);
        }

        TpaSession tgtSession = sessionsByTarget.get(uuid);
        if (tgtSession != null && tgtSession.getState() != TpaState.COMPLETED
                && tgtSession.getState() != TpaState.CANCELLED) {
            cancelSession(tgtSession, CancelReason.TARGET_OFFLINE);
        }

        // Also clean up pending outgoing requests
        if (outgoingRequests.containsKey(uuid)) {
            cancelOutgoingRequest(uuid);
        }
    }

    // ==================================================================================
    //  Expiry Task (PENDING requests)
    // ==================================================================================

    private void startExpiryTask() {
        new BukkitRunnable() {
            @Override
            public void run() {
                Iterator<Map.Entry<UUID, TpaRequest>> it = pendingRequests.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<UUID, TpaRequest> entry = it.next();
                    TpaRequest request = entry.getValue();
                    if (request.isExpired()) {
                        it.remove();
                        outgoingRequests.remove(request.getSenderUuid());

                        if (request.isChargedOnRequest()) {
                            double cost = plugin.getConfig().getDouble("tpa.cost", 400.0);
                            Player sender = Bukkit.getPlayer(request.getSenderUuid());
                            if (sender != null && sender.isOnline()) {
                                plugin.getEconomyManager().deposit(sender, cost);
                                plugin.getLangManager().send(sender, "tpa-refunded",
                                        Map.of("amount", plugin.getEconomyManager().format(cost)));
                            }
                        }

                        Player sender = Bukkit.getPlayer(request.getSenderUuid());
                        Player target = Bukkit.getPlayer(request.getTargetUuid());
                        if (sender != null && sender.isOnline()) {
                            String targetName = target != null ? target.getName() : "Unknown";
                            plugin.getLangManager().send(sender, "tpa-timeout",
                                    Map.of("player", targetName));
                        }
                        if (target != null && target.isOnline()) {
                            String senderName = sender != null ? sender.getName() : "Unknown";
                            plugin.getLangManager().send(target, "tpa-timeout-target",
                                    Map.of("player", senderName));
                        }
                    }
                }
            }
        }.runTaskTimer(plugin, 20L, 20L);
    }

    // ==================================================================================
    //  Helpers
    // ==================================================================================

    private BossBar createBossBar() {
        String colorStr = plugin.getConfig().getString("teleport.feedback.bossbar.color", "BLUE");
        BossBar.Color color;
        try {
            color = BossBar.Color.valueOf(colorStr.toUpperCase());
        } catch (IllegalArgumentException e) {
            color = BossBar.Color.BLUE;
        }
        return BossBar.bossBar(net.kyori.adventure.text.Component.empty(), 1f, color, BossBar.Overlay.PROGRESS);
    }

    private void cleanupBossBars(TpaSession session) {
        Player requester = Bukkit.getPlayer(session.getRequester());
        Player target = Bukkit.getPlayer(session.getTarget());

        if (session.getRequesterBossBar() != null) {
            if (requester != null) requester.hideBossBar(session.getRequesterBossBar());
            session.setRequesterBossBar(null);
        }
        if (session.getTargetBossBar() != null) {
            if (target != null) target.hideBossBar(session.getTargetBossBar());
            session.setTargetBossBar(null);
        }
        cancelTask(session.getBossBarTask());
    }

    private void removeSession(TpaSession session) {
        sessionsByRequester.remove(session.getRequester());
        sessionsByTarget.remove(session.getTarget());
    }

    private void cancelTask(BukkitTask task) {
        if (task != null) {
            try { task.cancel(); } catch (IllegalStateException ignored) {}
        }
    }
}
