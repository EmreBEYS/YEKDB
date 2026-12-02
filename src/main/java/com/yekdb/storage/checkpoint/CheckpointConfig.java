package com.yekdb.storage.checkpoint;

/** Checkpoint davranisini yapilandirir. */
public record CheckpointConfig(long automaticWalRecordInterval) {

    public static final String AUTO_RECORDS_PROPERTY =
            "yekdb.checkpoint.auto-records";

    public CheckpointConfig {
        if (automaticWalRecordInterval < 0) {
            throw new IllegalArgumentException(
                    "Automatic checkpoint interval cannot be negative."
            );
        }
    }

    public static CheckpointConfig disabled() {
        return new CheckpointConfig(0);
    }

    public static CheckpointConfig fromSystemProperties() {
        String configured = System.getProperty(
                AUTO_RECORDS_PROPERTY,
                "0"
        );
        try {
            return new CheckpointConfig(Long.parseLong(configured));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    AUTO_RECORDS_PROPERTY
                            + " must be a non-negative integer.",
                    exception
            );
        }
    }

    public boolean automaticCheckpointEnabled() {
        return automaticWalRecordInterval > 0;
    }
}
