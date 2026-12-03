package com.yekdb.storage.buffer;

/** Raised when every frame is pinned and no eviction victim exists. */
public final class BufferPoolExhaustedException
        extends IllegalStateException {

    public BufferPoolExhaustedException(int capacity) {
        super("Buffer pool is full and all " + capacity
                + " frames are pinned.");
    }
}
