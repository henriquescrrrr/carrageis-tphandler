package pt.henrique.tphandler.economy;

import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * MultiBank economy provider using reflection to avoid compile-time dependency.
 * MultiBank API uses cents (long) and CompletableFuture natively.
 *
 * <p>API class: {@code pt.henrique.multibank.api.MultiBankApi}
 * <p>Account class: {@code pt.henrique.multibank.model.Account}
 * <p>TransactionResult: has {@code isSuccess()} and {@code status()} methods.
 *
 * <p>Withdraw and deposit are called on the API using the account ID.
 * Balance checks use {@code account.getBalanceCents()}.
 */
public class MultiBankProvider implements EconomyProvider {

    private static final UUID SERVER_ACTOR = new UUID(0, 0);

    private final Logger logger;
    private Object api; // MultiBankApi instance (held as Object)
    private boolean available;

    // Cached reflection — MultiBankApi methods
    private Method getPrimaryAccountMethod;  // CompletableFuture<Account> getPrimaryAccount(UUID)
    private Method withdrawMethod;           // CompletableFuture<TransactionResult> withdraw(String accountId, long cents, String reason, UUID actor)
    private Method depositMethod;            // CompletableFuture<TransactionResult> deposit(String accountId, long cents, String reason, UUID actor)

    // Cached reflection — Account methods
    private Method getBalanceCentsMethod;    // long getBalanceCents()
    private Method getAccountIdMethod;       // String getAccountId()

    // Cached reflection — TransactionResult methods
    private Method isSuccessMethod;          // boolean isSuccess()
    private Method statusMethod;             // Object status() (enum or string)

    public MultiBankProvider(Logger logger) {
        this.logger = logger;
        this.available = false;
        hook();
    }

    @SuppressWarnings("unchecked")
    private void hook() {
        try {
            // Load MultiBankApi class via reflection
            Class<?> apiClass = Class.forName("pt.henrique.multibank.api.MultiBankApi");

            RegisteredServiceProvider<?> reg = Bukkit.getServicesManager().getRegistration(apiClass);
            if (reg == null || reg.getProvider() == null) {
                logger.info("[Economy] MultiBank API not found in ServicesManager.");
                return;
            }
            api = reg.getProvider();

            // Cache MultiBankApi methods
            getPrimaryAccountMethod = apiClass.getMethod("getPrimaryAccount", UUID.class);
            withdrawMethod = apiClass.getMethod("withdraw", String.class, long.class, String.class, UUID.class);
            depositMethod = apiClass.getMethod("deposit", String.class, long.class, String.class, UUID.class);

            // Cache Account methods (pt.henrique.multibank.model.Account)
            Class<?> accountClass = Class.forName("pt.henrique.multibank.model.Account");
            getBalanceCentsMethod = accountClass.getMethod("getBalanceCents");
            getAccountIdMethod = accountClass.getMethod("getAccountId");

            // Cache TransactionResult methods — find the return type from withdraw
            // We discover the result class dynamically from the method's generic return type at runtime
            // For now, just look up by known class name
            Class<?> resultClass = Class.forName("pt.henrique.multibank.economy.TransactionResult");
            isSuccessMethod = resultClass.getMethod("isSuccess");
            statusMethod = resultClass.getMethod("status");

            available = true;
            logger.info("[Economy] MultiBank provider loaded successfully (reflection).");
        } catch (ClassNotFoundException e) {
            logger.info("[Economy] MultiBank classes not found on classpath: " + e.getMessage());
        } catch (NoSuchMethodException e) {
            logger.warning("[Economy] MultiBank API method not found (incompatible version?): " + e.getMessage());
        } catch (Exception e) {
            logger.warning("[Economy] Failed to hook into MultiBank API: " + e.getMessage());
        }
    }

    @Override
    public String name() {
        return "MultiBank";
    }

    @Override
    public boolean isAvailable() {
        return available && api != null;
    }

    @Override
    @SuppressWarnings("unchecked")
    public CompletableFuture<Boolean> has(UUID player, long cents) {
        if (!available) return CompletableFuture.completedFuture(false);
        try {
            CompletableFuture<Object> accountFuture =
                    (CompletableFuture<Object>) getPrimaryAccountMethod.invoke(api, player);
            return accountFuture
                    .thenApply(account -> {
                        if (account == null) return false;
                        try {
                            long balance = (long) getBalanceCentsMethod.invoke(account);
                            return balance >= cents;
                        } catch (Exception e) {
                            logger.warning("[Economy] MultiBank getBalanceCents() failed: " + e.getMessage());
                            return false;
                        }
                    })
                    .exceptionally(e -> {
                        logger.warning("[Economy] MultiBank has() failed: " + e.getMessage());
                        return false;
                    });
        } catch (Exception e) {
            logger.warning("[Economy] MultiBank has() invoke failed: " + e.getMessage());
            return CompletableFuture.completedFuture(false);
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public CompletableFuture<EconomyResult> withdraw(UUID player, long cents, String reason) {
        if (!available) return CompletableFuture.completedFuture(EconomyResult.fail("MultiBank not available"));
        try {
            CompletableFuture<Object> accountFuture =
                    (CompletableFuture<Object>) getPrimaryAccountMethod.invoke(api, player);
            return accountFuture
                    .thenCompose(account -> {
                        if (account == null) {
                            return CompletableFuture.completedFuture(EconomyResult.fail("No primary account"));
                        }
                        try {
                            String accountId = (String) getAccountIdMethod.invoke(account);
                            CompletableFuture<Object> resultFuture =
                                    (CompletableFuture<Object>) withdrawMethod.invoke(api, accountId, cents, reason, SERVER_ACTOR);
                            return resultFuture.thenApply(this::parseTransactionResult);
                        } catch (Exception e) {
                            logger.warning("[Economy] MultiBank withdraw invoke failed: " + e.getMessage());
                            return CompletableFuture.completedFuture(EconomyResult.fail(e.getMessage()));
                        }
                    })
                    .exceptionally(e -> {
                        logger.warning("[Economy] MultiBank withdraw() failed: " + e.getMessage());
                        return EconomyResult.fail(e.getMessage());
                    });
        } catch (Exception e) {
            logger.warning("[Economy] MultiBank withdraw() invoke failed: " + e.getMessage());
            return CompletableFuture.completedFuture(EconomyResult.fail(e.getMessage()));
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public CompletableFuture<EconomyResult> deposit(UUID player, long cents, String reason) {
        if (!available) return CompletableFuture.completedFuture(EconomyResult.fail("MultiBank not available"));
        try {
            CompletableFuture<Object> accountFuture =
                    (CompletableFuture<Object>) getPrimaryAccountMethod.invoke(api, player);
            return accountFuture
                    .thenCompose(account -> {
                        if (account == null) {
                            return CompletableFuture.completedFuture(EconomyResult.fail("No primary account"));
                        }
                        try {
                            String accountId = (String) getAccountIdMethod.invoke(account);
                            CompletableFuture<Object> resultFuture =
                                    (CompletableFuture<Object>) depositMethod.invoke(api, accountId, cents, reason, SERVER_ACTOR);
                            return resultFuture.thenApply(this::parseTransactionResult);
                        } catch (Exception e) {
                            logger.warning("[Economy] MultiBank deposit invoke failed: " + e.getMessage());
                            return CompletableFuture.completedFuture(EconomyResult.fail(e.getMessage()));
                        }
                    })
                    .exceptionally(e -> {
                        logger.warning("[Economy] MultiBank deposit() failed: " + e.getMessage());
                        return EconomyResult.fail(e.getMessage());
                    });
        } catch (Exception e) {
            logger.warning("[Economy] MultiBank deposit() invoke failed: " + e.getMessage());
            return CompletableFuture.completedFuture(EconomyResult.fail(e.getMessage()));
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public CompletableFuture<Long> balance(UUID player) {
        if (!available) return CompletableFuture.completedFuture(0L);
        try {
            CompletableFuture<Object> accountFuture =
                    (CompletableFuture<Object>) getPrimaryAccountMethod.invoke(api, player);
            return accountFuture
                    .thenApply(account -> {
                        if (account == null) return 0L;
                        try {
                            return (long) getBalanceCentsMethod.invoke(account);
                        } catch (Exception e) {
                            logger.warning("[Economy] MultiBank getBalanceCents() failed: " + e.getMessage());
                            return 0L;
                        }
                    })
                    .exceptionally(e -> {
                        logger.warning("[Economy] MultiBank balance() failed: " + e.getMessage());
                        return 0L;
                    });
        } catch (Exception e) {
            logger.warning("[Economy] MultiBank balance() invoke failed: " + e.getMessage());
            return CompletableFuture.completedFuture(0L);
        }
    }

    @Override
    public String formatCents(long cents) {
        double amount = EconomyProvider.fromCents(cents);
        return String.format("%.2f\u20AC", amount);
    }

    /**
     * Parse a MultiBank TransactionResult object into our EconomyResult via reflection.
     */
    private EconomyResult parseTransactionResult(Object result) {
        try {
            boolean success = (boolean) isSuccessMethod.invoke(result);
            if (success) {
                return EconomyResult.ok();
            }
            Object status = statusMethod.invoke(result);
            return EconomyResult.fail("Transaction failed: " + status);
        } catch (Exception e) {
            logger.warning("[Economy] MultiBank parseTransactionResult failed: " + e.getMessage());
            return EconomyResult.fail(e.getMessage());
        }
    }
}
