package pt.henrique.tphandler.tpa;

import java.util.UUID;

public class TpaRequest {

    private final UUID senderUuid;
    private final UUID targetUuid;
    private final long createdAt;
    private final long expiresAt;
    private boolean chargedOnRequest;

    public TpaRequest(UUID senderUuid, UUID targetUuid, long timeoutMillis) {
        this.senderUuid = senderUuid;
        this.targetUuid = targetUuid;
        this.createdAt = System.currentTimeMillis();
        this.expiresAt = createdAt + timeoutMillis;
        this.chargedOnRequest = false;
    }

    public UUID getSenderUuid() {
        return senderUuid;
    }

    public UUID getTargetUuid() {
        return targetUuid;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public long getExpiresAt() {
        return expiresAt;
    }

    public boolean isChargedOnRequest() {
        return chargedOnRequest;
    }

    public void setChargedOnRequest(boolean chargedOnRequest) {
        this.chargedOnRequest = chargedOnRequest;
    }

    public boolean isExpired() {
        return System.currentTimeMillis() > expiresAt;
    }
}

