package pt.henrique.tphandler.economy;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Unified economy abstraction. All amounts are in cents (long).
 * E.g. 250.00 currency = 25000 cents.
 */
public interface EconomyProvider {

    /**
     * @return The display name of this provider (e.g. "MultiBank", "Vault").
     */
    String name();

    /**
     * @return true if this provider is available and operational.
     */
    boolean isAvailable();

    /**
     * Check if a player has at least {@code cents} in their account.
     */
    CompletableFuture<Boolean> has(UUID player, long cents);

    /**
     * Withdraw {@code cents} from a player's account.
     * @return a Result indicating success or failure.
     */
    CompletableFuture<EconomyResult> withdraw(UUID player, long cents, String reason);

    /**
     * Deposit {@code cents} into a player's account.
     * @return a Result indicating success or failure.
     */
    CompletableFuture<EconomyResult> deposit(UUID player, long cents, String reason);

    /**
     * Get the player's current balance in cents.
     */
    CompletableFuture<Long> balance(UUID player);

    /**
     * Format a cent amount into a display string (e.g. 25000 -> "$250.00").
     */
    String formatCents(long cents);

    // ==================== Utility ====================

    /**
     * Convert a double amount (e.g. 250.0) to cents (25000L) with HALF_UP rounding.
     */
    static long toCents(double amount) {
        return Math.round(amount * 100.0);
    }

    /**
     * Convert cents (25000L) to double (250.00).
     */
    static double fromCents(long cents) {
        return cents / 100.0;
    }
}

