package com.yekdb.launcher.admin;

import java.util.Locale;

record ColumnInfo(String name, String type) {
    boolean matches(String normalizedTerm) {
        return name.toLowerCase(Locale.ROOT).contains(normalizedTerm);
    }
}
