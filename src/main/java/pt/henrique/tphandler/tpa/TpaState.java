package pt.henrique.tphandler.tpa;

public enum TpaState {
    PENDING,          // Request sent, waiting for accept/deny
    ACCEPT_COUNTDOWN, // Accepted, countdown running (target's grace period)
    WARMUP,           // Warmup, requester must not move
    TELEPORTING,      // TP executing
    CANCELLED,        // Cancelled by either player
    COMPLETED         // TP done
}

