package pt.henrique.tphandler.home;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import pt.henrique.tphandler.TPHandler;
import pt.henrique.tphandler.storage.DatabaseManager;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Manages player homes with economy integration for set-home costs.
 */
public class HomeManager {

    private final TPHandler plugin;
    private final DatabaseManager db;

    public HomeManager(TPHandler plugin) {
        this.plugin = plugin;
        this.db = plugin.getDatabaseManager();
    }

    public CompletableFuture<Location> getHome(UUID uuid) {
        return db.getHome(uuid);
    }

    public CompletableFuture<Boolean> hasHome(UUID uuid) {
        return db.hasHome(uuid);
    }

    /**
     * Attempt to set a player's home. Handles economy charges and free-set counting.
     * Returns a CompletableFuture with a result message key, or null on success.
     */
    public CompletableFuture<SetHomeResult> setHome(Player player) {
        UUID uuid = player.getUniqueId();
        Location loc = player.getLocation();
        int freeSets = plugin.getConfig().getInt("home.sethome.free-sets", 5);
        double costAfterFree = plugin.getConfig().getDouble("home.sethome.cost-after-free", 250.0);

        return db.getHomeSetCount(uuid).thenCompose(count -> {
            if (count >= freeSets) {
                // Must pay
                if (plugin.hasBypass(player, "tphandler.bypass.cost")) {
                    // Bypass cost
                    return db.setHome(uuid, loc)
                            .thenCompose(v -> db.incrementHomeSetCount(uuid))
                            .thenApply(v -> new SetHomeResult(true, "sethome-success",
                                    Map.of()));
                }

                if (!plugin.getEconomyManager().has(player, costAfterFree)) {
                    return CompletableFuture.completedFuture(
                            new SetHomeResult(false, "sethome-not-enough-money",
                                    Map.of("max", String.valueOf(freeSets),
                                            "cost", plugin.getEconomyManager().format(costAfterFree))));
                }

                // Withdraw must be on main thread for some economy plugins
                return db.setHome(uuid, loc)
                        .thenCompose(v -> db.incrementHomeSetCount(uuid))
                        .thenApply(v -> new SetHomeResult(true, "sethome-charged",
                                Map.of("cost", plugin.getEconomyManager().format(costAfterFree),
                                        "used", String.valueOf(count + 1),
                                        "max", String.valueOf(freeSets)),
                                costAfterFree));
            } else {
                // Free
                return db.setHome(uuid, loc)
                        .thenCompose(v -> db.incrementHomeSetCount(uuid))
                        .thenApply(v -> new SetHomeResult(true, "sethome-free",
                                Map.of("used", String.valueOf(count + 1),
                                        "max", String.valueOf(freeSets))));
            }
        });
    }

    public CompletableFuture<Void> deleteHome(UUID uuid) {
        return db.deleteHome(uuid);
    }

    /**
     * Result of a set-home attempt.
     */
    public record SetHomeResult(boolean success, String messageKey, Map<String, String> replacements,
                                double chargeAmount) {
        public SetHomeResult(boolean success, String messageKey, Map<String, String> replacements) {
            this(success, messageKey, replacements, 0);
        }
    }
}

