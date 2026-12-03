package me.noramibu.itemeditor.storage;

public final class StorageRecoveryPendingException extends IllegalStateException {

    private final String transactionId;
    private final Runnable settlement;

    StorageRecoveryPendingException(String transactionId, Runnable settlement, Throwable cause) {
        super("Storage save is waiting for journal recovery. Keep its source items unchanged and retry recovery.", cause);
        this.transactionId = transactionId;
        this.settlement = settlement;
    }

    public String transactionId() {
        return this.transactionId;
    }

    public void retrySettlement() {
        this.settlement.run();
    }
}
