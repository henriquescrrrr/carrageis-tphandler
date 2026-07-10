package pt.henrique.tphandler.deathchest;

import org.bukkit.Location;

import java.util.UUID;

/**
 * Represents a pending death chest teleport offer for a player.
 */
public class DeathChestOffer {

    private final UUID playerUuid;
    private final Location chestLocation;
    private final long createdAt;
    private final long expiresAt;
    private final long availableAt;
    private boolean used;

    public DeathChestOffer(UUID playerUuid, Location chestLocation, long postDeathWaitMs, long expiryMs) {
        this.playerUuid = playerUuid;
        this.chestLocation = chestLocation;
        this.createdAt = System.currentTimeMillis();
        this.availableAt = createdAt + postDeathWaitMs;
        this.expiresAt = createdAt + expiryMs;
        this.used = false;
    }

    public UUID getPlayerUuid() {
        return playerUuid;
    }

    public Location getChestLocation() {
        return chestLocation;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public long getExpiresAt() {
        return expiresAt;
    }

    public long getAvailableAt() {
        return availableAt;
    }

    public boolean isUsed() {
        return used;
    }

    public void setUsed(boolean used) {
        this.used = used;
    }

    public boolean isExpired() {
        return System.currentTimeMillis() > expiresAt;
    }

    public boolean isAvailable() {
        return System.currentTimeMillis() >= availableAt && !isExpired() && !used;
    }

    /**
     * @return seconds remaining until the offer becomes available (post-death wait).
     */
    public int getRemainingWaitSeconds() {
        long remaining = availableAt - System.currentTimeMillis();
        return remaining > 0 ? (int) Math.ceil(remaining / 1000.0) : 0;
    }

    /**
     * @return seconds remaining until the offer expires.
     */
    public int getRemainingExpirySeconds() {
        long remaining = expiresAt - System.currentTimeMillis();
        return remaining > 0 ? (int) Math.ceil(remaining / 1000.0) : 0;
    }
}

