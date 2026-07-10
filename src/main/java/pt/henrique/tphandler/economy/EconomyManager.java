package pt.henrique.tphandler.economy;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import pt.henrique.tphandler.TPHandler;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Central economy manager with dual provider support (MultiBank primary, Vault fallback).
 * All internal amounts use cents (long). Public methods accept double for backward compatibility
 * and convert using EconomyProvider.toCents().
 */
public class EconomyManager {

    private final TPHandler plugin;
    private EconomyProvider activeProvider;

    public EconomyManager(TPHandler plugin) {
        this.plugin = plugin;
        setupEconomy();
    }

    private void setupEconomy() {
        String mode = plugin.getConfig().getString("economy.mode", "AUTO").toUpperCase();
        List<String> priority = plugin.getConfig().getStringList("economy.priority");
        if (priority.isEmpty()) {
            priority = List.of("MULTIBANK", "VAULT");
        }

        plugin.getLogger().info("[Economy] Mode: " + mode + " | Priority: " + priority);

        if (mode.equals("AUTO")) {
            for (String providerName : priority) {
                EconomyProvider provider = createProvider(providerName.toUpperCase());
                if (provider != null && provider.isAvailable()) {
                    activeProvider = provider;
                    plugin.getLogger().info("[Economy] Selected provider: " + provider.name());
                    logSkippedProviders(priority, providerName);
                    return;
                } else {
                    plugin.getLogger().info("[Economy] Provider " + providerName + " not available, trying next...");
                }
            }
        } else {
            // Direct mode selection
            EconomyProvider provider = createProvider(mode);
            if (provider != null && provider.isAvailable()) {
                activeProvider = provider;
                plugin.getLogger().info("[Economy] Selected provider (direct): " + provider.name());
                return;
            }
        }

        if (activeProvider == null) {
            plugin.getLogger().warning("[Economy] No economy provider found! Economy features are disabled. " +
                    "Install MultiBank or Vault + an economy plugin to enable them.");
        }
    }

    private EconomyProvider createProvider(String name) {
        return switch (name) {
            case "MULTIBANK" -> {
                if (Bukkit.getPluginManager().getPlugin("MultiBank") == null) {
                    plugin.getLogger().info("[Economy] MultiBank plugin not installed on server.");
                    yield null;
                }
                yield new MultiBankProvider(plugin.getLogger());
            }
            case "VAULT" -> {
                if (Bukkit.getPluginManager().getPlugin("Vault") == null) {
                    plugin.getLogger().info("[Economy] Vault plugin not installed on server.");
                    yield null;
                }
                yield new VaultProvider(plugin.getLogger());
            }
            default -> {
                plugin.getLogger().warning("[Economy] Unknown provider in priority list: " + name);
                yield null;
            }
        };
    }

    private void logSkippedProviders(List<String> priority, String selected) {
        for (String name : priority) {
            if (!name.equalsIgnoreCase(selected)) {
                plugin.getLogger().info("[Economy] Skipped provider: " + name +
                        " (higher-priority provider " + selected + " was available)");
            }
        }
    }

    // ==================== Public API ====================

    public boolean isEnabled() {
        return activeProvider != null && activeProvider.isAvailable();
    }

    /**
     * @return the active provider name, or "None" if disabled.
     */
    public String getProviderName() {
        return activeProvider != null ? activeProvider.name() : "None";
    }

    /**
     * @return the active provider, or null if no economy is available.
     */
    public EconomyProvider getProvider() {
        return activeProvider;
    }

    // ==================== Synchronous convenience wrappers (backward compat) ====================
    // These are kept for code that still uses the old synchronous API.
    // They block on the future, which is fine for Vault (already sync) but
    // SHOULD NOT be used for MultiBank on the main thread. New code should use async methods.

    public boolean has(Player player, double amount) {
        if (!isEnabled()) return true;
        long cents = EconomyProvider.toCents(amount);
        try {
            return activeProvider.has(player.getUniqueId(), cents).join();
        } catch (Exception e) {
            plugin.getLogger().warning("[Economy] has() failed: " + e.getMessage());
            return false;
        }
    }

    public boolean withdraw(Player player, double amount) {
        if (!isEnabled()) return true;
        if (plugin.hasBypass(player, "tphandler.bypass.cost")) return true;
        long cents = EconomyProvider.toCents(amount);
        try {
            EconomyResult result = activeProvider.withdraw(player.getUniqueId(), cents, "TPHandler charge").join();
            return result.success();
        } catch (Exception e) {
            plugin.getLogger().warning("[Economy] withdraw() failed: " + e.getMessage());
            return false;
        }
    }

    public boolean deposit(Player player, double amount) {
        if (!isEnabled()) return true;
        long cents = EconomyProvider.toCents(amount);
        try {
            EconomyResult result = activeProvider.deposit(player.getUniqueId(), cents, "TPHandler refund").join();
            return result.success();
        } catch (Exception e) {
            plugin.getLogger().warning("[Economy] deposit() failed: " + e.getMessage());
            return false;
        }
    }

    public String format(double amount) {
        if (!isEnabled()) return String.valueOf(amount);
        long cents = EconomyProvider.toCents(amount);
        return activeProvider.formatCents(cents);
    }

    // ==================== Async API (new code should use these) ====================

    /**
     * Check if a player has at least the given amount (in double/currency units).
     */
    public CompletableFuture<Boolean> hasAsync(UUID player, double amount) {
        if (!isEnabled()) return CompletableFuture.completedFuture(true);
        return activeProvider.has(player, EconomyProvider.toCents(amount));
    }

    /**
     * Withdraw an amount (in double/currency units) from a player.
     */
    public CompletableFuture<EconomyResult> withdrawAsync(UUID player, double amount, String reason) {
        if (!isEnabled()) return CompletableFuture.completedFuture(EconomyResult.ok());
        return activeProvider.withdraw(player, EconomyProvider.toCents(amount), reason);
    }

    /**
     * Deposit an amount (in double/currency units) into a player's account.
     */
    public CompletableFuture<EconomyResult> depositAsync(UUID player, double amount, String reason) {
        if (!isEnabled()) return CompletableFuture.completedFuture(EconomyResult.ok());
        return activeProvider.deposit(player, EconomyProvider.toCents(amount), reason);
    }

    /**
     * Get a player's balance in currency units (double).
     */
    public CompletableFuture<Double> balanceAsync(UUID player) {
        if (!isEnabled()) return CompletableFuture.completedFuture(0.0);
        return activeProvider.balance(player).thenApply(EconomyProvider::fromCents);
    }
}
