package com.yekdb.statistics;

public final class StatisticsPersistenceException extends RuntimeException {
    public StatisticsPersistenceException(String message) {
        super(message);
    }

    public StatisticsPersistenceException(String message, Throwable cause) {
        super(message, cause);
    }
}
