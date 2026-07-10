package pt.henrique.tphandler.tpa;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Location;
import org.bukkit.scheduler.BukkitTask;

import java.util.UUID;

/**
 * Represents an active TPA session after acceptance.
 * Tracks state, BossBars, scheduled tasks, economy charge, and movement.
 */
public class TpaSession {

    private final UUID requester;
    private final UUID target;
    private TpaState state;

    // BossBars
    private BossBar requesterBossBar;
    private BossBar targetBossBar;

    // Scheduled tasks
    private BukkitTask countdownTask;   // accept countdown delayed task
    private BukkitTask warmupTask;      // warmup delayed task
    private BukkitTask bossBarTask;     // BossBar update repeating task

    // Warmup movement tracking
    private Location startLocation;

    // Economy
    private boolean charged;
    private double chargedAmount; // in currency units (e.g. 400.0)

    // Timing (millis) for BossBar progress calculation
    private long countdownStartTime;
    private long warmupStartTime;

    public TpaSession(UUID requester, UUID target) {
        this.requester = requester;
        this.target = target;
        this.state = TpaState.PENDING;
    }

    // ==================== State ====================

    public UUID getRequester() { return requester; }
    public UUID getTarget() { return target; }
    public TpaState getState() { return state; }
    public void setState(TpaState state) { this.state = state; }

    // ==================== BossBars ====================

    public BossBar getRequesterBossBar() { return requesterBossBar; }
    public void setRequesterBossBar(BossBar bar) { this.requesterBossBar = bar; }
    public BossBar getTargetBossBar() { return targetBossBar; }
    public void setTargetBossBar(BossBar bar) { this.targetBossBar = bar; }

    // ==================== Tasks ====================

    public BukkitTask getCountdownTask() { return countdownTask; }
    public void setCountdownTask(BukkitTask task) { this.countdownTask = task; }
    public BukkitTask getWarmupTask() { return warmupTask; }
    public void setWarmupTask(BukkitTask task) { this.warmupTask = task; }
    public BukkitTask getBossBarTask() { return bossBarTask; }
    public void setBossBarTask(BukkitTask task) { this.bossBarTask = task; }

    // ==================== Movement ====================

    public Location getStartLocation() { return startLocation; }
    public void setStartLocation(Location loc) { this.startLocation = loc; }

    // ==================== Economy ====================

    public void markCharged(double amount) {
        this.charged = true;
        this.chargedAmount = amount;
    }

    public boolean wasCharged() { return charged; }
    public double getChargedAmount() { return chargedAmount; }

    // ==================== Timing ====================

    public long getCountdownStartTime() { return countdownStartTime; }
    public void setCountdownStartTime(long time) { this.countdownStartTime = time; }
    public long getWarmupStartTime() { return warmupStartTime; }
    public void setWarmupStartTime(long time) { this.warmupStartTime = time; }
}

