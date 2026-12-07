package com.yekdb.query.command;

/** Displays persisted statistics for one table. */
public final class ShowStatisticsCommand implements Command {
    private final String tableName;

    public ShowStatisticsCommand(String tableName) {
        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException("Table name cannot be null or blank.");
        }
        this.tableName = tableName.trim();
    }

    public String getTableName() {
        return tableName;
    }
}
