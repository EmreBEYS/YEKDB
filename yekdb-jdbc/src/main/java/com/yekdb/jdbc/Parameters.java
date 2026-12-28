package com.yekdb.jdbc;

import java.sql.*;
import java.math.BigDecimal;
import java.util.*;

final class Parameters {
    private final List<String> parts = new ArrayList<>();
    private final String[] values;

    Parameters(String sql) throws SQLException {
        boolean quoted = false;
        int start = 0;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (c == 39) quoted = !quoted;
            if (!quoted && c == '?') {
                parts.add(sql.substring(start, i));
                start = i + 1;
            }
        }
        if (quoted) throw new SQLException("Unclosed string");
        parts.add(sql.substring(start));
        values = new String[parts.size() - 1];
    }

    void clear() { Arrays.fill(values, null); }

    void bind(int index, Object value) throws SQLException {
        if (index < 1 || index > values.length) throw new SQLException("Invalid parameter", "07009");
        values[index - 1] = switch (value) {
            case null -> "NULL";
            case Boolean b -> b.toString();
            case Number n -> {
                try { yield new BigDecimal(n.toString()).toPlainString(); }
                catch (NumberFormatException e) { throw new SQLException("Invalid number", e); }
            }
            case String s -> "'" + s.replace("'", "''") + "'";
            default -> throw new SQLFeatureNotSupportedException(value.getClass().getName());
        };
    }

    String render() throws SQLException {
        var sql = new StringBuilder(parts.getFirst());
        for (int i = 0; i < values.length; i++) {
            if (values[i] == null) throw new SQLException("Missing parameter " + (i + 1), "07001");
            sql.append(values[i]).append(parts.get(i + 1));
        }
        return sql.toString();
    }
}
