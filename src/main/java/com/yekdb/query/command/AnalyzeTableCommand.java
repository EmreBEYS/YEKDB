package com.yekdb.query.command;

import java.util.Objects;

/** Collects and persists planner statistics for one table. */
public final class AnalyzeTableCommand implements Command {
    private final String tableName;

    public AnalyzeTableCommand(String tableName) {
        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException("Table name cannot be null or blank.");
        }
        this.tableName = tableName.trim();
    }

    public String getTableName() {
        return tableName;
    }

    @Override
    public boolean equals(Object value) {
        return value instanceof AnalyzeTableCommand other
                && tableName.equals(other.tableName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(tableName);
    }
}
