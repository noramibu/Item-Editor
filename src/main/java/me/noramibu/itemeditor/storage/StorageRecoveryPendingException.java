package me.noramibu.itemeditor.storage;

public final class StorageRecoveryPendingException extends IllegalStateException {

    private final Runnable settlement;

    StorageRecoveryPendingException(Runnable settlement, Throwable cause) {
        super("Storage save is waiting for journal recovery. Keep its source items unchanged and retry recovery.", cause);
        this.settlement = settlement;
    }

    public void retrySettlement() {
        this.settlement.run();
    }
}
