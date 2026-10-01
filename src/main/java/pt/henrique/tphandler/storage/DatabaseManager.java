package pt.henrique.tphandler.storage;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import pt.henrique.tphandler.TPHandler;

import java.io.File;
import java.sql.*;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class DatabaseManager {

    private final TPHandler plugin;
    private Connection connection;

    // All SQLite access is funnelled through a single thread: the shared JDBC
    // Connection is NOT safe for concurrent use, and the default
    // CompletableFuture.*Async runs on the common ForkJoinPool where several
    // home/set-count operations could hit the connection at once.
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "TPHandler-DB");
        t.setDaemon(true);
        return t;
    });

    public DatabaseManager(TPHandler plugin) {
        this.plugin = plugin;
        connect();
        createTables();
    }

    private void connect() {
        try {
            String dbName = plugin.getConfig().getString("storage.database", "tphandler.db");
            File dbFile = new File(plugin.getDataFolder(), dbName);
            String url = "jdbc:sqlite:" + dbFile.getAbsolutePath();
            connection = DriverManager.getConnection(url);
            plugin.getLogger().info("Connected to SQLite database.");
        } catch (SQLException e) {
            plugin.getLogger().severe("Failed to connect to SQLite: " + e.getMessage());
        }
    }

    private void createTables() {
        try (Statement stmt = connection.createStatement()) {
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS player_homes (
                    uuid TEXT PRIMARY KEY,
                    world TEXT NOT NULL,
                    x REAL NOT NULL,
                    y REAL NOT NULL,
                    z REAL NOT NULL,
                    yaw REAL NOT NULL,
                    pitch REAL NOT NULL
                )
            """);
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS player_home_set_count (
                    uuid TEXT PRIMARY KEY,
                    count INTEGER NOT NULL DEFAULT 0
                )
            """);
        } catch (SQLException e) {
            plugin.getLogger().severe("Failed to create tables: " + e.getMessage());
        }
    }

    public void close() {
        // Stop accepting new work and let queued writes (e.g. a final /sethome) flush
        // before the connection is closed, to avoid losing data on shutdown.
        dbExecutor.shutdown();
        try {
            if (!dbExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                dbExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            dbExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        try {
            if (connection != null && !connection.isClosed()) {
                connection.close();
            }
        } catch (SQLException e) {
            plugin.getLogger().warning("Failed to close database: " + e.getMessage());
        }
    }

    // ==================== Async plumbing ====================
    // All SQLite work runs on the single-threaded dbExecutor (see field above),
    // serialising access to the shared JDBC Connection.

    private <T> CompletableFuture<T> supplyDb(java.util.function.Supplier<T> supplier) {
        return CompletableFuture.supplyAsync(supplier, dbExecutor);
    }

    private CompletableFuture<Void> runDb(Runnable runnable) {
        return CompletableFuture.runAsync(runnable, dbExecutor);
    }

    // ==================== Home Methods ====================

    /**
     * A stored home exactly as it sits in the table, world unresolved.
     * <p>
     * The world is deliberately NOT looked up here: this runs on the DB thread and
     * {@link Bukkit#getWorld(String)} is main-thread state. Returning the raw row
     * also lets the caller tell "no home set" (null record) apart from "the home's
     * world is gone" (record with an unknown world name) — collapsing both to null
     * made {@code home-world-not-found} unreachable and reported a removed or
     * unloaded world as "you have not set a home".
     */
    public record HomeRecord(String world, double x, double y, double z, float yaw, float pitch) {

        /** Resolve against the loaded worlds. Must be called on the main thread. */
        public Location toLocation() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x, y, z, yaw, pitch);
        }
    }

    public CompletableFuture<HomeRecord> getHome(UUID uuid) {
        return supplyDb(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT world, x, y, z, yaw, pitch FROM player_homes WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                ResultSet rs = ps.executeQuery();
                if (rs.next()) {
                    return new HomeRecord(
                            rs.getString("world"),
                            rs.getDouble("x"),
                            rs.getDouble("y"),
                            rs.getDouble("z"),
                            rs.getFloat("yaw"),
                            rs.getFloat("pitch"));
                }
            } catch (SQLException e) {
                plugin.getLogger().warning("Failed to get home: " + e.getMessage());
            }
            return null;
        });
    }

    public CompletableFuture<Boolean> hasHome(UUID uuid) {
        return supplyDb(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT 1 FROM player_homes WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                return ps.executeQuery().next();
            } catch (SQLException e) {
                plugin.getLogger().warning("Failed to check home: " + e.getMessage());
                return false;
            }
        });
    }

    public CompletableFuture<Void> setHome(UUID uuid, Location loc) {
        return runDb(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT OR REPLACE INTO player_homes (uuid, world, x, y, z, yaw, pitch)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                """)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, loc.getWorld().getName());
                ps.setDouble(3, loc.getX());
                ps.setDouble(4, loc.getY());
                ps.setDouble(5, loc.getZ());
                ps.setFloat(6, loc.getYaw());
                ps.setFloat(7, loc.getPitch());
                ps.executeUpdate();
            } catch (SQLException e) {
                plugin.getLogger().warning("Failed to set home: " + e.getMessage());
            }
        });
    }

    public CompletableFuture<Void> deleteHome(UUID uuid) {
        return runDb(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "DELETE FROM player_homes WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                ps.executeUpdate();
            } catch (SQLException e) {
                plugin.getLogger().warning("Failed to delete home: " + e.getMessage());
            }
        });
    }

    // ==================== Home Set Count ====================

    public CompletableFuture<Integer> getHomeSetCount(UUID uuid) {
        return supplyDb(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT count FROM player_home_set_count WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                ResultSet rs = ps.executeQuery();
                if (rs.next()) {
                    return rs.getInt("count");
                }
            } catch (SQLException e) {
                plugin.getLogger().warning("Failed to get home set count: " + e.getMessage());
            }
            return 0;
        });
    }

    public CompletableFuture<Void> incrementHomeSetCount(UUID uuid) {
        return runDb(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO player_home_set_count (uuid, count) VALUES (?, 1)
                    ON CONFLICT(uuid) DO UPDATE SET count = count + 1
                """)) {
                ps.setString(1, uuid.toString());
                ps.executeUpdate();
            } catch (SQLException e) {
                plugin.getLogger().warning("Failed to increment home set count: " + e.getMessage());
            }
        });
    }
}

