package com.yekdb.transaction;

/** A snapshot writer must abort and retry with a new transaction. */
public final class MvccWriteConflictException extends IllegalStateException {
    public MvccWriteConflictException(String message) { super(message); }
}
