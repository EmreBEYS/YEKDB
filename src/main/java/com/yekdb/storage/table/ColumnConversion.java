package com.yekdb.storage.table;

import java.math.BigDecimal;

final class ColumnConversion {
    private ColumnConversion() {}

    static Object literal(Column column, String sql) {
        if (sql == null || sql.equalsIgnoreCase("NULL")) return null;
        if (sql.matches("(?s)'(?:[^']|'')*'"))
            return convert(column, sql.substring(1, sql.length() - 1).replace("''", "'"));
        if (!sql.matches("(?i)true|false|[+-]?[0-9]+(?:[.][0-9]+)?"))
            throw new IllegalArgumentException("DEFAULT requires a literal");
        return convert(column, sql);
    }

    static Object convert(Column column, Object input) {
        if (input == null) return null;
        String text = input.toString();
        Object result = switch (column.getDataType()) {
            case INT -> new BigDecimal(text).intValueExact();
            case LONG -> new BigDecimal(text).longValueExact();
            case DOUBLE, NUMERIC -> {
                BigDecimal decimal = new BigDecimal(text);
                double number = decimal.doubleValue();
                if (!Double.isFinite(number) || BigDecimal.valueOf(number).compareTo(decimal) != 0)
                    throw new IllegalArgumentException("Lossy numeric conversion for " + column.getName());
                yield number;
            }
            case BOOLEAN -> {
                if (!text.equalsIgnoreCase("true") && !text.equalsIgnoreCase("false"))
                    throw new IllegalArgumentException("Expected true or false");
                yield Boolean.valueOf(text);
            }
            default -> text;
        };
        ColumnValueValidator.validate(column, result);
        return result;
    }
}
