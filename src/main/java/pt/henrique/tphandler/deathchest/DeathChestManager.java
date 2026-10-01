package pt.henrique.tphandler.deathchest;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import pt.henrique.tphandler.TPHandler;
import pt.henrique.tphandler.teleport.TeleportType;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages death chest teleport offers:
 * - Listens for PlayerDeathEvent and creates offers
 * - Shows BossBar countdown for post-death wait
 * - Tracks one-time-use offers with expiry
 * - Handles the /deathchest tp command execution
 */
public class DeathChestManager implements Listener {

    private final TPHandler plugin;
    private final DeathChestHook hook;

    // Active offers: player UUID -> offer
    private final Map<UUID, DeathChestOffer> activeOffers = new ConcurrentHashMap<>();
    // Active BossBar tasks: player UUID -> task
    private final Map<UUID, BukkitTask> activeBossBarTasks = new ConcurrentHashMap<>();
    // Active BossBars: player UUID -> bossbar
    private final Map<UUID, BossBar> activeBossBars = new ConcurrentHashMap<>();

    public DeathChestManager(TPHandler plugin, DeathChestHook hook) {
        this.plugin = plugin;
        this.hook = hook;

        if (hook.isAvailable() && plugin.getConfig().getBoolean("deathchestTeleport.enabled", true)) {
            Bukkit.getPluginManager().registerEvents(this, plugin);
            startExpiryCleanup();
            plugin.getLogger().info("[DeathChest] DeathChest teleport manager enabled.");
        } else {
            plugin.getLogger().info("[DeathChest] DeathChest teleport manager disabled (plugin missing or feature disabled).");
        }
    }

    public boolean isEnabled() {
        return hook.isAvailable() && plugin.getConfig().getBoolean("deathchestTeleport.enabled", true);
    }

    // ==================== Death Event ====================

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        UUID uuid = player.getUniqueId();

        if (!isEnabled()) return;

        // Schedule 1 tick later to let DeathChest create the chest first
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Location chestLoc = hook.getDeathChestLocation(uuid);
            if (chestLoc == null) {
                // No chest found - optionally notify
                if (plugin.getConfig().getBoolean("deathchestTeleport.notifyNoChest", false)) {
                    Player p = Bukkit.getPlayer(uuid);
                    if (p != null && p.isOnline()) {
                        plugin.getLangManager().send(p, "deathchest-no-chest");
                    }
                }
                return;
            }

            // Create offer
            long postDeathWaitMs = plugin.getConfig().getInt("deathchestTeleport.postDeathWaitSeconds", 60) * 1000L;
            long expiryMs = plugin.getConfig().getInt("deathchestTeleport.offerExpiryMinutes", 20) * 60 * 1000L;

            DeathChestOffer offer = new DeathChestOffer(uuid, chestLoc, postDeathWaitMs, expiryMs);
            activeOffers.put(uuid, offer);

            // Send offer message to player (they may have respawned by now)
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) {
                sendOfferMessage(p, offer);
                startBossBarCountdown(p, offer);
            }
            // If player is not online yet (hasn't respawned), we handle it on join
        }, 5L);
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        DeathChestOffer offer = activeOffers.get(uuid);
        if (offer == null || offer.isExpired() || offer.isUsed()) return;

        // Re-send offer message and resume BossBar if still in wait period
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (offer.isExpired() || offer.isUsed()) return;
            sendOfferMessage(player, offer);
            if (!offer.isAvailable()) {
                startBossBarCountdown(player, offer);
            }
        }, 20L);
    }

    // ==================== Offer Message ====================

    private void sendOfferMessage(Player player, DeathChestOffer offer) {
        double cost = plugin.getConfig().getDouble("deathchestTeleport.cost", 2000.0);
        String costFormatted = plugin.getEconomyManager().format(cost);

        String command = getDeathChestCommand();

        // Build the offer message with clickable command (player-aware locale)
        Component offerMsg = plugin.getLangManager().get(player, "deathchest-offer",
                Map.of("cost", costFormatted, "command", command));

        Component clickableCmd = LegacyComponentSerializer.legacyAmpersand()
                .deserialize("&a&l[" + command + "]")
                .clickEvent(ClickEvent.runCommand(command));

        player.sendMessage(offerMsg);
        player.sendMessage(clickableCmd);
    }

    /**
     * Determine the correct command to use, with conflict detection.
     */
    public String getDeathChestCommand() {
        boolean preferDeathchestTp = plugin.getConfig().getBoolean("deathchestTeleport.command.preferDeathchestTp", true);
        String fallback = plugin.getConfig().getString("deathchestTeleport.command.fallbackCommand", "/tph dc");

        if (preferDeathchestTp) {
            // Check if DeathChest plugin already has a "deathchest" command
            org.bukkit.plugin.Plugin dcPlugin = Bukkit.getPluginManager().getPlugin("DeathChest");
            if (dcPlugin != null) {
                // Check if DeathChest registers a /deathchest command
                var dcCommand = Bukkit.getPluginCommand("deathchest");
                if (dcCommand != null && dcCommand.getPlugin() != plugin) {
                    // Conflict — use fallback
                    return fallback;
                }
            }
            return "/deathchest tp";
        }
        return fallback;
    }

    // ==================== BossBar Countdown ====================

    private void startBossBarCountdown(Player player, DeathChestOffer offer) {
        if (!plugin.getConfig().getBoolean("deathchestTeleport.bossbar.enabled", true)) return;

        UUID uuid = player.getUniqueId();

        // Remove any existing bossbar
        removeBossBar(uuid);

        String colorStr = plugin.getConfig().getString("deathchestTeleport.bossbar.color", "BLUE");
        BossBar.Color color;
        try {
            color = BossBar.Color.valueOf(colorStr.toUpperCase());
        } catch (IllegalArgumentException e) {
            color = BossBar.Color.BLUE;
        }

        int totalWaitSeconds = plugin.getConfig().getInt("deathchestTeleport.postDeathWaitSeconds", 60);
        int remainingSeconds = offer.getRemainingWaitSeconds();

        if (remainingSeconds <= 0) return; // Already past wait period

        String titleTemplate = plugin.getConfig().getString("deathchestTeleport.bossbar.title",
                "&eDeathChest TP available in &b{time}s");
        String initialTitle = titleTemplate.replace("{time}", String.valueOf(remainingSeconds));
        Component name = LegacyComponentSerializer.legacyAmpersand().deserialize(initialTitle);

        float initialProgress = (float) remainingSeconds / totalWaitSeconds;
        BossBar bossBar = BossBar.bossBar(name, Math.max(0f, Math.min(1f, initialProgress)), color, BossBar.Overlay.PROGRESS);
        player.showBossBar(bossBar);
        activeBossBars.put(uuid, bossBar);

        int updateTicks = plugin.getConfig().getInt("deathchestTeleport.bossbar.updateTicks", 20);

        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                Player p = Bukkit.getPlayer(uuid);
                if (p == null || !p.isOnline() || offer.isExpired() || offer.isUsed()) {
                    removeBossBar(uuid);
                    this.cancel();
                    return;
                }

                int remaining = offer.getRemainingWaitSeconds();

                if (remaining <= 0) {
                    // Countdown complete
                    removeBossBar(uuid);
                    this.cancel();

                    // Notify player (player-aware locale)
                    int expiryMinutes = offer.getRemainingExpirySeconds() / 60;
                    plugin.getLangManager().send(p, "deathchest-available",
                            Map.of("minutes", String.valueOf(expiryMinutes),
                                    "command", getDeathChestCommand()));
                    return;
                }

                float progress = (float) remaining / totalWaitSeconds;
                bossBar.progress(Math.max(0f, Math.min(1f, progress)));
                String title = titleTemplate.replace("{time}", String.valueOf(remaining));
                bossBar.name(LegacyComponentSerializer.legacyAmpersand().deserialize(title));
            }
        }.runTaskTimer(plugin, updateTicks, updateTicks);

        activeBossBarTasks.put(uuid, task);
    }

    private void removeBossBar(UUID uuid) {
        BukkitTask task = activeBossBarTasks.remove(uuid);
        if (task != null) {
            task.cancel();
        }
        BossBar bar = activeBossBars.remove(uuid);
        if (bar != null) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null) {
                p.hideBossBar(bar);
            }
        }
    }

    // ==================== Command Execution ====================

    /**
     * Execute the death chest teleport for a player. Called from command handler.
     */
    public void executeDeathChestTp(Player player) {
        UUID uuid = player.getUniqueId();

        if (!isEnabled()) {
            plugin.getLangManager().send(player, "deathchest-disabled");
            return;
        }

        DeathChestOffer offer = activeOffers.get(uuid);

        // Check offer exists
        if (offer == null) {
            plugin.getLangManager().send(player, "deathchest-no-offer");
            return;
        }

        // Check not used
        if (offer.isUsed()) {
            plugin.getLangManager().send(player, "deathchest-already-used");
            return;
        }

        // Check not expired
        if (offer.isExpired()) {
            activeOffers.remove(uuid);
            removeBossBar(uuid);
            plugin.getLangManager().send(player, "deathchest-expired");
            return;
        }

        // Check available (post-death wait)
        if (!offer.isAvailable()) {
            int remaining = offer.getRemainingWaitSeconds();
            plugin.getLangManager().send(player, "deathchest-not-yet",
                    Map.of("seconds", String.valueOf(remaining)));
            return;
        }

        // Combat check
        boolean requireNotInCombat = plugin.getConfig().getBoolean("deathchestTeleport.restrictions.requireNotInCombat", true);
        if (requireNotInCombat && !plugin.hasBypass(player, "tphandler.bypass.combat")
                && plugin.getCombatLogHook().isInCombat(player)) {
            int remaining = plugin.getCombatLogHook().getRemainingSeconds(uuid);
            if (remaining > 0) {
                plugin.getLangManager().send(player, "combat-blocked",
                        Map.of("seconds", String.valueOf(remaining)));
            } else {
                plugin.getLangManager().send(player, "combat-blocked-no-time");
            }
            return;
        }

        // Check chest still exists (validate block)
        Location chestLoc = offer.getChestLocation();
        if (chestLoc.getWorld() != null) {
            Block block = chestLoc.getBlock();
            Material type = block.getType();
            if (type != Material.CHEST && type != Material.TRAPPED_CHEST && type != Material.BARREL) {
                // Also check via DeathChest API in case the chest is still tracked
                Location apiLoc = hook.getDeathChestLocation(uuid);
                if (apiLoc == null) {
                    activeOffers.remove(uuid);
                    removeBossBar(uuid);
                    plugin.getLangManager().send(player, "deathchest-gone");
                    return;
                }
            }
        }

        // Check active warmup OR an in-progress TPA session. Without the TPA check a
        // player mid-TPA (accept-countdown/warmup) could fire /tph dc and run two
        // teleport flows at once — paying for both and ending up wherever the last
        // teleport lands, an inconsistent double-charge.
        if (plugin.getTeleportManager().hasActiveWarmup(uuid)
                || plugin.getTpaManager().hasActiveSession(uuid)) {
            return;
        }

        // Economy check & charge
        double cost = plugin.getConfig().getDouble("deathchestTeleport.cost", 2000.0);
        if (cost > 0 && !plugin.hasBypass(player, "tphandler.bypass.cost")) {
            // Ensure economy is actually available before attempting to charge
            if (!plugin.getEconomyManager().isEnabled()) {
                plugin.getLangManager().send(player, "deathchest-cannot-afford",
                        Map.of("cost", String.format("%.2f", cost)));
                plugin.getLogger().warning("[DeathChest] Economy provider unavailable — cannot charge for DeathChest TP. " +
                        "Install MultiBank or Vault to enable paid teleports.");
                return;
            }
            // Claim the one-time offer synchronously (on the main thread) BEFORE the async
            // economy round-trip. Otherwise a player spamming /tph dc during the async gap
            // passes the isUsed() check multiple times and gets charged (and teleported)
            // repeatedly. Released again if the charge fails.
            offer.setUsed(true);

            plugin.getEconomyManager().hasAsync(uuid, cost).thenAccept(hasMoney -> {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!hasMoney) {
                        offer.setUsed(false);
                        plugin.getLangManager().send(player, "deathchest-cannot-afford",
                                Map.of("cost", plugin.getEconomyManager().format(cost)));
                        return;
                    }

                    plugin.getEconomyManager().withdrawAsync(uuid, cost, "DeathChest teleport").thenAccept(result -> {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!result.success()) {
                                offer.setUsed(false);
                                plugin.getLangManager().send(player, "deathchest-cannot-afford",
                                        Map.of("cost", plugin.getEconomyManager().format(cost)));
                                return;
                            }

                            // Already claimed above; just finish the teleport
                            removeBossBar(uuid);

                            plugin.getLangManager().send(player, "deathchest-cost-charged",
                                    Map.of("cost", plugin.getEconomyManager().format(cost)));

                            startDeathChestTeleport(player, offer, cost);
                        });
                    });
                });
            });
        } else {
            // No cost or bypass
            offer.setUsed(true);
            removeBossBar(uuid);
            startDeathChestTeleport(player, offer, 0);
        }
    }

    /**
     * Run the teleport for an offer that has already been claimed and paid for.
     * <p>
     * The offer is only consumed once the player has actually arrived. A refused
     * teleport (another plugin cancelled {@code PlayerTeleportEvent}, the chunk
     * could not be loaded) or a cancelled warmup releases the offer and refunds
     * {@code chargedAmount}, so the player is never charged for a teleport that
     * did not happen.
     *
     * @param chargedAmount what was withdrawn for this teleport, 0 when free or bypassed
     */
    private void startDeathChestTeleport(Player player, DeathChestOffer offer, double chargedAmount) {
        UUID uuid = player.getUniqueId();
        int warmupSeconds = plugin.getConfig().getInt("deathchestTeleport.restrictions.warmupSeconds", 0);

        if (warmupSeconds > 0 && !plugin.hasBypass(player, "tphandler.bypass.warmup")) {
            // Use the teleport manager warmup system
            plugin.getTeleportManager().startWarmup(player, null, offer.getChestLocation(),
                    TeleportType.DEATHCHEST,
                    arrived -> {
                        if (arrived) {
                            activeOffers.remove(uuid);
                        } else {
                            releaseOffer(uuid, offer, chargedAmount);
                        }
                    });
            return;
        }

        // Instant teleport
        if (player.teleport(offer.getChestLocation())) {
            plugin.getLangManager().send(player, "deathchest-teleported");
            activeOffers.remove(uuid);
        } else {
            plugin.getLangManager().send(player, "teleport-failed");
            releaseOffer(uuid, offer, chargedAmount);
        }
    }

    /**
     * Hand the one-time offer back and refund what was charged for it.
     */
    private void releaseOffer(UUID uuid, DeathChestOffer offer, double chargedAmount) {
        offer.setUsed(false);
        // The 10s expiry sweep drops used offers, so it may already have removed
        // this one while it was claimed. Put it back unless it has genuinely expired.
        if (!offer.isExpired()) {
            activeOffers.putIfAbsent(uuid, offer);
        }
        if (chargedAmount <= 0) return;

        plugin.getEconomyManager().depositAsync(uuid, chargedAmount, "DeathChest teleport refund")
                .thenAccept(result -> Bukkit.getScheduler().runTask(plugin, () -> {
                    Player p = Bukkit.getPlayer(uuid);
                    if (!result.success()) {
                        plugin.getLogger().warning("[DeathChest] Could not refund " + chargedAmount
                                + " to " + uuid + " after a failed teleport.");
                        return;
                    }
                    if (p != null && p.isOnline()) {
                        plugin.getLangManager().send(p, "deathchest-refunded",
                                Map.of("amount", plugin.getEconomyManager().format(chargedAmount)));
                    }
                }));
    }

    // ==================== Expiry Cleanup ====================

    private void startExpiryCleanup() {
        new BukkitRunnable() {
            @Override
            public void run() {
                activeOffers.entrySet().removeIf(entry -> {
                    DeathChestOffer offer = entry.getValue();
                    if (offer.isExpired() || offer.isUsed()) {
                        removeBossBar(entry.getKey());
                        return true;
                    }
                    return false;
                });
            }
        }.runTaskTimer(plugin, 200L, 200L); // every 10 seconds
    }

    // ==================== Cleanup ====================

    public void shutdown() {
        for (UUID uuid : activeBossBars.keySet()) {
            removeBossBar(uuid);
        }
        activeOffers.clear();
    }

    public DeathChestOffer getOffer(UUID uuid) {
        return activeOffers.get(uuid);
    }
}

