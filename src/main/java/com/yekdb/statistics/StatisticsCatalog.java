package com.yekdb.statistics;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Database-scoped persistent planner statistics catalog. */
public final class StatisticsCatalog {
    private final StatisticsCatalogStore store;
    private final Map<String, TableStatistics> statistics;

    public StatisticsCatalog(Path databasePath) {
        store = new StatisticsCatalogStore(databasePath);
        statistics = new LinkedHashMap<>(store.load());
    }

    public synchronized void put(TableStatistics tableStatistics) {
        Objects.requireNonNull(tableStatistics, "Table statistics cannot be null.");
        statistics.put(normalize(tableStatistics.tableName()), tableStatistics);
        store.save(statistics);
    }

    public synchronized Optional<TableStatistics> find(String tableName) {
        return Optional.ofNullable(statistics.get(normalize(tableName)));
    }

    public synchronized boolean remove(String tableName) {
        if (statistics.remove(normalize(tableName)) == null) {
            return false;
        }
        store.save(statistics);
        return true;
    }

    public synchronized void checkpoint() {
        store.checkpoint();
    }

    public Path getCatalogPath() {
        return store.getCatalogPath();
    }

    public Path getWalPath() {
        return store.getWalPath();
    }

    private String normalize(String tableName) {
        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException("Table name cannot be null or blank.");
        }
        return tableName.trim().toLowerCase(Locale.ROOT);
    }
}
