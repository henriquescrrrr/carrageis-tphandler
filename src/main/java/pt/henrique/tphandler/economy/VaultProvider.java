package pt.henrique.tphandler.economy;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Vault economy provider using reflection to avoid loading Vault classes
 * when Vault is not installed. Wraps synchronous Vault calls into CompletableFuture.
 * Converts between double (Vault) and cents (long) using HALF_UP rounding.
 */
public class VaultProvider implements EconomyProvider {

    private final Logger logger;
    private Object economy; // net.milkbowl.vault.economy.Economy instance (held as Object)
    private String economyName;
    private boolean available;

    // Cached reflection methods from Economy
    private Method hasMethod;          // boolean has(OfflinePlayer, double)
    private Method withdrawMethod;     // EconomyResponse withdrawPlayer(OfflinePlayer, double)
    private Method depositMethod;      // EconomyResponse depositPlayer(OfflinePlayer, double)
    private Method getBalanceMethod;   // double getBalance(OfflinePlayer)
    private Method formatMethod;       // String format(double)
    private Method getNameMethod;      // String getName()

    // Cached reflection from EconomyResponse
    private Method transactionSuccessMethod; // boolean transactionSuccess()
    private Field errorMessageField;         // String errorMessage

    public VaultProvider(Logger logger) {
        this.logger = logger;
        this.available = false;
        hook();
    }

    @SuppressWarnings("unchecked")
    private void hook() {
        try {
            // Load Vault Economy class via reflection — this is the key:
            // if Vault is not on the classpath, Class.forName throws ClassNotFoundException
            // instead of crashing the whole plugin with NoClassDefFoundError.
            Class<?> economyClass = Class.forName("net.milkbowl.vault.economy.Economy");

            RegisteredServiceProvider<?> rsp = Bukkit.getServicesManager().getRegistration(economyClass);
            if (rsp == null) {
                logger.info("[Economy] Vault economy provider not found in ServicesManager.");
                return;
            }
            economy = rsp.getProvider();

            // Cache Economy methods
            getNameMethod = economyClass.getMethod("getName");
            hasMethod = economyClass.getMethod("has", OfflinePlayer.class, double.class);
            withdrawMethod = economyClass.getMethod("withdrawPlayer", OfflinePlayer.class, double.class);
            depositMethod = economyClass.getMethod("depositPlayer", OfflinePlayer.class, double.class);
            getBalanceMethod = economyClass.getMethod("getBalance", OfflinePlayer.class);
            formatMethod = economyClass.getMethod("format", double.class);

            // Cache EconomyResponse methods/fields
            Class<?> responseClass = Class.forName("net.milkbowl.vault.economy.EconomyResponse");
            transactionSuccessMethod = responseClass.getMethod("transactionSuccess");
            errorMessageField = responseClass.getField("errorMessage");

            economyName = (String) getNameMethod.invoke(economy);
            available = true;
            logger.info("[Economy] Vault provider loaded: " + economyName);
        } catch (ClassNotFoundException e) {
            logger.info("[Economy] Vault classes not found on classpath.");
        } catch (Exception e) {
            logger.warning("[Economy] Failed to hook into Vault: " + e.getMessage());
        }
    }

    @Override
    public String name() {
        return "Vault" + (economyName != null ? " (" + economyName + ")" : "");
    }

    @Override
    public boolean isAvailable() {
        return available && economy != null;
    }

    @Override
    public CompletableFuture<Boolean> has(UUID player, long cents) {
        if (!available) return CompletableFuture.completedFuture(false);
        double amount = EconomyProvider.fromCents(cents);
        OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(player);
        try {
            boolean result = (boolean) hasMethod.invoke(economy, offlinePlayer, amount);
            return CompletableFuture.completedFuture(result);
        } catch (Exception e) {
            logger.warning("[Economy] Vault has() failed: " + e.getMessage());
            return CompletableFuture.completedFuture(false);
        }
    }

    @Override
    public CompletableFuture<EconomyResult> withdraw(UUID player, long cents, String reason) {
        if (!available) return CompletableFuture.completedFuture(EconomyResult.fail("Vault not available"));
        double amount = EconomyProvider.fromCents(cents);
        OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(player);
        try {
            Object resp = withdrawMethod.invoke(economy, offlinePlayer, amount);
            boolean success = (boolean) transactionSuccessMethod.invoke(resp);
            if (success) {
                return CompletableFuture.completedFuture(EconomyResult.ok());
            }
            String errMsg = (String) errorMessageField.get(resp);
            return CompletableFuture.completedFuture(EconomyResult.fail(errMsg));
        } catch (Exception e) {
            logger.warning("[Economy] Vault withdraw() failed: " + e.getMessage());
            return CompletableFuture.completedFuture(EconomyResult.fail(e.getMessage()));
        }
    }

    @Override
    public CompletableFuture<EconomyResult> deposit(UUID player, long cents, String reason) {
        if (!available) return CompletableFuture.completedFuture(EconomyResult.fail("Vault not available"));
        double amount = EconomyProvider.fromCents(cents);
        OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(player);
        try {
            Object resp = depositMethod.invoke(economy, offlinePlayer, amount);
            boolean success = (boolean) transactionSuccessMethod.invoke(resp);
            if (success) {
                return CompletableFuture.completedFuture(EconomyResult.ok());
            }
            String errMsg = (String) errorMessageField.get(resp);
            return CompletableFuture.completedFuture(EconomyResult.fail(errMsg));
        } catch (Exception e) {
            logger.warning("[Economy] Vault deposit() failed: " + e.getMessage());
            return CompletableFuture.completedFuture(EconomyResult.fail(e.getMessage()));
        }
    }

    @Override
    public CompletableFuture<Long> balance(UUID player) {
        if (!available) return CompletableFuture.completedFuture(0L);
        OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(player);
        try {
            double bal = (double) getBalanceMethod.invoke(economy, offlinePlayer);
            return CompletableFuture.completedFuture(EconomyProvider.toCents(bal));
        } catch (Exception e) {
            logger.warning("[Economy] Vault balance() failed: " + e.getMessage());
            return CompletableFuture.completedFuture(0L);
        }
    }

    @Override
    public String formatCents(long cents) {
        if (economy != null && formatMethod != null) {
            try {
                return (String) formatMethod.invoke(economy, EconomyProvider.fromCents(cents));
            } catch (Exception e) {
                // fall through to default
            }
        }
        return String.format("%.2f", EconomyProvider.fromCents(cents));
    }
}
