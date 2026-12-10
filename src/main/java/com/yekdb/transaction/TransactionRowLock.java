package com.yekdb.transaction;

import com.yekdb.concurrency.LockMode;
import com.yekdb.concurrency.LockResource;

import java.util.Objects;

/**
 * Transaction kapsaminda tutulan, idempotent satir kilidi handle'i.
 */
public final class TransactionRowLock implements AutoCloseable {

    private final LockResource resource;
    private final LockMode mode;
    private final Runnable releaseAction;

    private boolean closed;

    TransactionRowLock(
            LockResource resource,
            LockMode mode,
            Runnable releaseAction
    ) {
        this.resource = Objects.requireNonNull(resource);
        this.mode = Objects.requireNonNull(mode);
        this.releaseAction = Objects.requireNonNull(releaseAction);
    }

    public LockResource getResource() {
        return resource;
    }

    public LockMode getMode() {
        return mode;
    }

    public synchronized boolean isClosed() {
        return closed;
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }

        closed = true;
        releaseAction.run();
    }
}
