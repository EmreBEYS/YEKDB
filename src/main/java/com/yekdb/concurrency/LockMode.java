package com.yekdb.concurrency;

/**
 * Bir concurrency kaynagi uzerinde alinabilen temel kilit modlari.
 */
public enum LockMode {

    INTENTION_SHARED,
    INTENTION_EXCLUSIVE,
    SHARED,
    SHARED_INTENTION_EXCLUSIVE,
    EXCLUSIVE;

    public boolean isCompatibleWith(
            LockMode other
    ) {

        if (other == null) {
            return false;
        }

        return switch (this) {
            case INTENTION_SHARED -> other != EXCLUSIVE;
            case INTENTION_EXCLUSIVE ->
                    other == INTENTION_SHARED
                            || other == INTENTION_EXCLUSIVE;
            case SHARED ->
                    other == INTENTION_SHARED
                            || other == SHARED;
            case SHARED_INTENTION_EXCLUSIVE ->
                    other == INTENTION_SHARED;
            case EXCLUSIVE -> false;
        };
    }

    public boolean covers(LockMode requestedMode) {

        if (requestedMode == null) {
            return false;
        }

        if (this == EXCLUSIVE || this == requestedMode) {
            return true;
        }

        return this == SHARED_INTENTION_EXCLUSIVE
                && (requestedMode == SHARED
                || requestedMode == INTENTION_SHARED
                || requestedMode == INTENTION_EXCLUSIVE);
    }
}
