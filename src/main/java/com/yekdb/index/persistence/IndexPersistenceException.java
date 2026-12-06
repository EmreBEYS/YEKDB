package com.yekdb.index.persistence;

/**
 * Kalici indeks dosyasi veya indeks WAL'i okunamadiginda firlatilir.
 */
public final class IndexPersistenceException extends RuntimeException {

    public IndexPersistenceException(String message) {
        super(message);
    }

    public IndexPersistenceException(String message, Throwable cause) {
        super(message, cause);
    }
}
