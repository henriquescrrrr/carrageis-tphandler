package pt.henrique.tphandler.economy;

/**
 * Result of an economy transaction.
 */
public record EconomyResult(boolean success, String message) {

    public static EconomyResult ok() {
        return new EconomyResult(true, null);
    }

    public static EconomyResult ok(String message) {
        return new EconomyResult(true, message);
    }

    public static EconomyResult fail(String message) {
        return new EconomyResult(false, message);
    }
}
