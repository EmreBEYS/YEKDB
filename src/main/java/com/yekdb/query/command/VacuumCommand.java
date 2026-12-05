package com.yekdb.query.command;

import java.util.Objects;

/** Safe, table-scoped VACUUM command. */
public final class VacuumCommand implements Command {
    private final String tableName;

    public VacuumCommand(String tableName) {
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
        return value instanceof VacuumCommand other
                && tableName.equals(other.tableName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(tableName);
    }

    @Override
    public String toString() {
        return "VacuumCommand{tableName='" + tableName + "'}";
    }
}
