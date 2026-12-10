package com.yekdb.concurrency;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;

/**
 * Concurrency kilitlerinin case-insensitive ve kararlı kaynak kimligi.
 */
public record LockResource(
        String databaseIdentity,
        LockResourceType resourceType,
        String resourceName
) {

    private static final String ROW_SEPARATOR = "::row::";

    public LockResource {

        databaseIdentity = normalize(
                databaseIdentity,
                "DatabaseIdentity"
        );

        resourceType = Objects.requireNonNull(
                resourceType,
                "ResourceType cannot be null."
        );

        resourceName = normalize(
                resourceName,
                "ResourceName"
        );
    }

    public static LockResource table(
            Path databasePath,
            String tableName
    ) {

        Objects.requireNonNull(
                databasePath,
                "DatabasePath cannot be null."
        );

        return new LockResource(
                databasePath.toAbsolutePath()
                        .normalize()
                        .toString(),
                LockResourceType.TABLE,
                tableName
        );
    }

    public static LockResource row(
            Path databasePath,
            String tableName,
            long rowId
    ) {

        if (rowId < 0) {
            throw new IllegalArgumentException(
                    "RowId cannot be negative."
            );
        }

        return row(
                databasePath,
                tableName,
                Long.toString(rowId)
        );
    }

    public static LockResource row(
            Path databasePath,
            String tableName,
            String stableRowIdentity
    ) {

        Objects.requireNonNull(
                databasePath,
                "DatabasePath cannot be null."
        );

        String normalizedTableName = normalize(
                tableName,
                "TableName"
        );

        String normalizedRowIdentity = normalize(
                stableRowIdentity,
                "StableRowIdentity"
        );

        return new LockResource(
                databasePath.toAbsolutePath()
                        .normalize()
                        .toString(),
                LockResourceType.ROW,
                normalizedTableName
                        + ROW_SEPARATOR
                        + normalizedRowIdentity
        );
    }

    public String tableName() {

        if (resourceType == LockResourceType.TABLE) {
            return resourceName;
        }

        if (resourceType != LockResourceType.ROW) {
            throw new IllegalStateException(
                    "Resource does not identify a table or row."
            );
        }

        return resourceName.substring(
                0,
                resourceName.indexOf(ROW_SEPARATOR)
        );
    }

    public String rowIdentity() {

        if (resourceType != LockResourceType.ROW) {
            throw new IllegalStateException(
                    "Resource is not a row."
            );
        }

        return resourceName.substring(
                resourceName.indexOf(ROW_SEPARATOR)
                        + ROW_SEPARATOR.length()
        );
    }

    private static String normalize(
            String value,
            String fieldName
    ) {

        Objects.requireNonNull(
                value,
                fieldName + " cannot be null."
        );

        if (value.isBlank()) {
            throw new IllegalArgumentException(
                    fieldName + " cannot be blank."
            );
        }

        return value.trim()
                .toLowerCase(Locale.ROOT);
    }
}
