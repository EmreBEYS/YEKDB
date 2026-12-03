package com.yekdb.storage.buffer;

/** Fixed-capacity buffer-pool configuration. */
public record BufferPoolConfig(int capacity) {

    public static final String CAPACITY_PROPERTY =
            "yekdb.buffer-pool.capacity";

    public static final int DEFAULT_CAPACITY = 64;

    public BufferPoolConfig {
        if (capacity <= 0) {
            throw new IllegalArgumentException(
                    "Buffer-pool capacity must be positive."
            );
        }
    }

    public static BufferPoolConfig fromSystemProperties() {
        String configured = System.getProperty(CAPACITY_PROPERTY);
        if (configured == null || configured.isBlank()) {
            return new BufferPoolConfig(DEFAULT_CAPACITY);
        }
        try {
            return new BufferPoolConfig(Integer.parseInt(configured));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "Invalid buffer-pool capacity: " + configured,
                    exception
            );
        }
    }
}
