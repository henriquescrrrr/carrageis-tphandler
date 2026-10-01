package pt.henrique.tphandler.home;

import org.bukkit.Location;
import pt.henrique.tphandler.TPHandler;
import pt.henrique.tphandler.storage.DatabaseManager;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Manages player homes with economy integration for set-home costs.
 * <p>
 * A player has exactly one home: {@code player_homes} is keyed by UUID and
 * {@code setHome} is an INSERT OR REPLACE, so there is no per-player growth to
 * bound. {@code home.sethome.free-sets} caps how many times it can be moved for
 * free; every move after that is charged.
 */
public class HomeManager {

    private final TPHandler plugin;
    private final DatabaseManager db;

    public HomeManager(TPHandler plugin) {
        this.plugin = plugin;
        this.db = plugin.getDatabaseManager();
    }

    public CompletableFuture<DatabaseManager.HomeRecord> getHome(UUID uuid) {
        return db.getHome(uuid);
    }

    public CompletableFuture<Boolean> hasHome(UUID uuid) {
        return db.hasHome(uuid);
    }

    /**
     * Work out what a set-home would cost this player, without writing anything.
     * <p>
     * Deciding and committing are deliberately separate: the decision is a DB read
     * on the DB thread, the charge has to happen on the main thread, and the write
     * must only happen once the charge succeeded. Doing all three in one chain
     * wrote the home first and charged afterwards, so a withdrawal that failed in
     * the gap (the balance moved between the check and the charge) left the player
     * with a free home and a "not enough money" message.
     */
    public CompletableFuture<SetHomePlan> planSetHome(UUID uuid) {
        int freeSets = plugin.getConfig().getInt("home.sethome.free-sets", 5);
        double costAfterFree = plugin.getConfig().getDouble("home.sethome.cost-after-free", 250.0);

        return db.getHomeSetCount(uuid).thenApply(count -> {
            boolean chargeable = count >= freeSets;
            return new SetHomePlan(count, freeSets, chargeable ? costAfterFree : 0);
        });
    }

    /**
     * Persist the home and count the set. Call only after any charge succeeded.
     */
    public CompletableFuture<Void> commitSetHome(UUID uuid, Location loc) {
        return db.setHome(uuid, loc).thenCompose(v -> db.incrementHomeSetCount(uuid));
    }

    public CompletableFuture<Void> deleteHome(UUID uuid) {
        return db.deleteHome(uuid);
    }

    /**
     * What a set-home would cost, and the free-set counters used for messaging.
     *
     * @param usedFreeSets how many sets the player has already made
     * @param freeSets     how many are free
     * @param cost         what this set costs, 0 when it is still free
     */
    public record SetHomePlan(int usedFreeSets, int freeSets, double cost) {

        public boolean isCharged() {
            return cost > 0;
        }

        /** Placeholders shared by every set-home outcome message. */
        public Map<String, String> counters() {
            return Map.of("used", String.valueOf(usedFreeSets + 1),
                    "max", String.valueOf(freeSets));
        }
    }
}
