package com.yekdb.storage.table;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.LinkedHashMap;

/**
 * V1 textual JSON, rectangular PostgreSQL-style ARRAY and HSTORE validator.
 *
 * Values remain UTF-8 strings in the existing row format. The schema still
 * enforces structure and ARRAY element type constraints on INSERT/UPDATE.
 */
public final class SqlStructuredValueValidator {

    private SqlStructuredValueValidator() {
        // Utility class.
    }

    public static boolean isValid(Column column, String value) {
        if (value == null) {
            return true;
        }
        if (column == null) {
            return false;
        }

        return switch (column.getDataType()) {
            case JSON -> isValidJson(value);
            case ARRAY -> isValidArray(value, column.getArrayElementType());
            case HSTORE -> isValidHstore(value);
            default -> true;
        };
    }

    public static boolean isValidJson(String value) {
        if (value == null) {
            return true;
        }

        try {
            JsonCursor cursor = new JsonCursor(value);
            cursor.skipWhitespace();
            cursor.readValue();
            cursor.skipWhitespace();
            return cursor.atEnd();
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    public static boolean isValidArray(
            String value,
            ColumnTypeDefinition elementType
    ) {
        if (value == null) {
            return true;
        }
        if (elementType == null) {
            return false;
        }

        List<ArrayElement> elements;
        try {
            if (elementType.isArray()) {
                for (String row : matrixRows(value))
                    if (!isValidArray(row, elementType.arrayElementType())) return false;
                return true;
            }
            elements = parseArray(value);
        } catch (IllegalArgumentException exception) {
            return false;
        }

        for (ArrayElement element : elements) {
            if (element.sqlNull()) {
                continue;
            }
            if (!isValidArrayElement(element.value(), elementType)) {
                return false;
            }
        }

        return true;
    }

    private static boolean isValidArrayElement(
            String value,
            ColumnTypeDefinition elementType
    ) {
        try {
            return switch (elementType.dataType()) {
                case INT -> {
                    Integer.parseInt(value);
                    yield true;
                }
                case LONG -> {
                    Long.parseLong(value);
                    yield true;
                }
                case DOUBLE -> {
                    double parsed = Double.parseDouble(value);
                    yield Double.isFinite(parsed);
                }
                case NUMERIC -> {
                    BigDecimal parsed = new BigDecimal(value);
                    yield Column.acceptsNumericDefinition(
                            parsed,
                            elementType.precision(),
                            elementType.scale()
                    );
                }
                case BOOLEAN ->
                        "true".equalsIgnoreCase(value)
                                || "false".equalsIgnoreCase(value);
                case CHAR, VARCHAR ->
                        value.length() <= elementType.length();
                case STRING, TEXT -> true;
                case UUID, DATE, TIME, TIMESTAMP, INTERVAL ->
                        SqlTemporalValueValidator.isValid(elementType.dataType(), value);
                case ARRAY, JSON, HSTORE, UDT -> false;
            };
        } catch (RuntimeException exception) {
            return false;
        }
    }

    /**
     * Validates a PostgreSQL-style HSTORE textual value.
     *
     * Supported V1 examples:
     *
     * "brand"=>"ASUS", "model"=>"TUF"
     * brand=>ASUS, active=>true
     * note=>NULL
     *
     * HSTORE values are kept as UTF-8 strings in the existing row format.
     * Duplicate keys are rejected in V1 to keep deterministic semantics.
     */
    public static boolean isValidHstore(String value) {
        if (value == null) {
            return true;
        }

        String candidate = value.trim();
        if (candidate.isEmpty()) {
            return false;
        }

        try {
            List<HstorePair> pairs = parseHstore(candidate);
            if (pairs.isEmpty()) {
                return false;
            }

            Set<String> keys = new HashSet<>();
            for (HstorePair pair : pairs) {
                if (pair.key() == null || pair.key().isBlank()) {
                    return false;
                }
                if (!keys.add(pair.key())) {
                    return false;
                }
            }
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static List<HstorePair> parseHstore(String text) {
        List<HstorePair> result = new ArrayList<>();
        int index = 0;

        while (index < text.length()) {
            ParsedToken key = readHstoreToken(text, index, false);
            index = skipWhitespace(text, key.nextIndex());

            if (index + 1 >= text.length()
                    || text.charAt(index) != '='
                    || text.charAt(index + 1) != '>') {
                throw new IllegalArgumentException("HSTORE pair requires =>.");
            }
            index += 2;
            index = skipWhitespace(text, index);

            ParsedToken value = readHstoreToken(text, index, true);
            index = skipWhitespace(text, value.nextIndex());

            result.add(new HstorePair(key.value(), value.value(), value.sqlNull()));

            if (index == text.length()) {
                break;
            }

            if (text.charAt(index) != ',') {
                throw new IllegalArgumentException("HSTORE pairs must be comma-separated.");
            }
            index++;
            index = skipWhitespace(text, index);
            if (index >= text.length()) {
                throw new IllegalArgumentException("Trailing comma in HSTORE value.");
            }
        }

        return result;
    }

    private static ParsedToken readHstoreToken(
            String text,
            int start,
            boolean allowNull
    ) {
        int index = skipWhitespace(text, start);
        if (index >= text.length()) {
            throw new IllegalArgumentException("Missing HSTORE token.");
        }

        if (text.charAt(index) == '"') {
            StringBuilder value = new StringBuilder();
            index++;
            boolean escaped = false;

            while (index < text.length()) {
                char c = text.charAt(index++);
                if (escaped) {
                    value.append(c);
                    escaped = false;
                    continue;
                }
                if (c == '\\') {
                    escaped = true;
                    continue;
                }
                if (c == '"') {
                    return new ParsedToken(value.toString(), false, index);
                }
                value.append(c);
            }

            throw new IllegalArgumentException("Unterminated HSTORE quoted token.");
        }

        int tokenStart = index;
        while (index < text.length()) {
            char c = text.charAt(index);
            if (c == ',' || (c == '=' && index + 1 < text.length() && text.charAt(index + 1) == '>')) {
                break;
            }
            index++;
        }

        String raw = text.substring(tokenStart, index).trim();
        if (raw.isEmpty()) {
            throw new IllegalArgumentException("Empty HSTORE token.");
        }

        boolean sqlNull = allowNull && "NULL".equalsIgnoreCase(raw);
        return new ParsedToken(sqlNull ? null : raw, sqlNull, index);
    }

    private static int skipWhitespace(String text, int index) {
        while (index < text.length() && Character.isWhitespace(text.charAt(index))) {
            index++;
        }
        return index;
    }

    private record ParsedToken(String value, boolean sqlNull, int nextIndex) {
    }

    private record HstorePair(String key, String value, boolean sqlNull) {
    }

    private static List<String> matrixRows(String raw) {
        String value = raw.trim();
        if (!value.startsWith("{") || !value.endsWith("}")) throw new IllegalArgumentException("Invalid matrix");
        List<String> rows = new ArrayList<>();
        int width = -1, end = value.length() - 1;
        for (int i = skipWhitespace(value, 1); i < end;) {
            if (value.charAt(i) != '{') throw new IllegalArgumentException("Expected ARRAY row");
            int start = i++;
            boolean quoted = false;
            for (; i < end; i++) {
                char c = value.charAt(i);
                if (quoted && c == '\\') i++;
                else if (c == '"') quoted = !quoted;
                else if (!quoted && c == '}') break;
            }
            if (i >= end) throw new IllegalArgumentException("Unclosed ARRAY row");
            String row = value.substring(start, ++i);
            int size = parseArray(row).size();
            if (width >= 0 && width != size) throw new IllegalArgumentException("Ragged ARRAY");
            width = size;
            rows.add(row);
            i = skipWhitespace(value, i);
            if (i == end) break;
            if (value.charAt(i++) != ',' || (i = skipWhitespace(value, i)) >= end)
                throw new IllegalArgumentException("Expected another ARRAY row");
        }
        return rows;
    }

    private static List<ArrayElement> members(String raw) {
        if (!raw.trim().matches("(?s)\\{\\s*\\{.*")) return parseArray(raw);
        List<ArrayElement> all = new ArrayList<>();
        for (String row : matrixRows(raw)) all.addAll(parseArray(row));
        return all;
    }

    public static boolean arrayMatch(String left, String right, boolean overlap) {
        var values = new HashSet<>(members(left));
        values.removeIf(ArrayElement::sqlNull);
        var requested = members(right);
        return overlap ? requested.stream().anyMatch(values::contains) : values.containsAll(requested);
    }

    private static List<ArrayElement> parseArray(String rawValue) {
        String value = rawValue.trim();
        if (value.length() < 2 || value.charAt(0) != '{' || value.charAt(value.length() - 1) != '}') {
            throw new IllegalArgumentException("ARRAY value must use {..} syntax.");
        }

        String body = value.substring(1, value.length() - 1);
        List<ArrayElement> result = new ArrayList<>();

        if (body.isBlank()) {
            return result;
        }

        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        boolean escaped = false;
        boolean elementWasQuoted = false;

        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);

            if (escaped) {
                current.append(c);
                escaped = false;
                continue;
            }

            if (quoted && c == '\\') {
                escaped = true;
                continue;
            }

            if (c == '"') {
                quoted = !quoted;
                elementWasQuoted = true;
                continue;
            }

            if (!quoted && (c == '{' || c == '}')) throw new IllegalArgumentException("Unexpected ARRAY dimension");
            if (c == ',' && !quoted) {
                result.add(toArrayElement(current.toString(), elementWasQuoted));
                current.setLength(0);
                elementWasQuoted = false;
                continue;
            }

            current.append(c);
        }

        if (quoted || escaped) {
            throw new IllegalArgumentException("Unterminated ARRAY quoted element.");
        }

        result.add(toArrayElement(current.toString(), elementWasQuoted));
        return result;
    }

    private static ArrayElement toArrayElement(String raw, boolean quoted) {
        String value = quoted ? raw : raw.trim();
        if (!quoted && value.isEmpty()) {
            throw new IllegalArgumentException("ARRAY element cannot be empty.");
        }

        boolean sqlNull = !quoted && "NULL".equalsIgnoreCase(value);
        return new ArrayElement(value, sqlNull);
    }

    private record ArrayElement(String value, boolean sqlNull) {
    }

    private record Json(Object value, String raw) {
        boolean contains(Json other) {
            if (value instanceof Map<?,?> map && other.value instanceof Map<?,?> subset)
                return subset.entrySet().stream().allMatch(entry -> map.get(entry.getKey()) instanceof Json item
                        && item.contains((Json) entry.getValue()));
            if (value instanceof List<?> list && other.value instanceof List<?> subset)
                return subset.stream().allMatch(wanted -> list.stream().anyMatch(item -> ((Json) item).contains((Json) wanted)));
            return java.util.Objects.equals(value, other.value);
        }
    }

    private static Json json(String text) {
        JsonCursor cursor = new JsonCursor(text);
        Json result = cursor.readValue();
        cursor.skipWhitespace();
        if (!cursor.atEnd()) cursor.fail();
        return result;
    }

    public static String jsonField(String text, Object key, boolean asText) {
        Object root = json(text).value;
        Json field = null;
        if (root instanceof Map<?,?> map) field = (Json) map.get(key);
        if (root instanceof List<?> list && key instanceof Integer i && i >= 0 && i < list.size())
            field = (Json) list.get(i);
        if (field == null || asText && field.value == null) return null;
        return asText && field.value instanceof String str ? str : field.raw;
    }

    public static boolean jsonContains(String left, String right) {
        return json(left).contains(json(right));
    }

    private static final class JsonCursor {
        private final String text;
        private int index;

        private JsonCursor(String text) {
            this.text = text == null ? "" : text;
        }

        private boolean atEnd() {
            return index == text.length();
        }

        private void skipWhitespace() {
            while (index < text.length() && Character.isWhitespace(text.charAt(index))) {
                index++;
            }
        }

        private int depth;

        private Json readValue() {
            skipWhitespace();
            if (index >= text.length() || ++depth > 128) fail();
            int start = index;
            Object value = switch (text.charAt(index)) {
                case '{' -> readObject();
                case '[' -> readArray();
                case '"' -> readString();
                case 't' -> { readLiteral("true"); yield true; }
                case 'f' -> { readLiteral("false"); yield false; }
                case 'n' -> { readLiteral("null"); yield null; }
                default -> { readNumber(); yield new BigDecimal(text.substring(start, index)).stripTrailingZeros(); }
            };
            depth--;
            return new Json(value, text.substring(start, index));
        }

        private Map<String, Json> readObject() {
            Map<String, Json> fields = new LinkedHashMap<>();
            expect('{');
            skipWhitespace();
            if (!peek('}')) {
                while (true) {
                    String key = readString();
                    expect(':');
                    fields.put(key, readValue());
                    skipWhitespace();
                    if (peek('}')) break;
                    expect(',');
                }
            }
            index++;
            return fields;
        }

        private List<Json> readArray() {
            List<Json> elements = new ArrayList<>();
            expect('[');
            skipWhitespace();
            if (!peek(']')) {
                while (true) {
                    elements.add(readValue());
                    skipWhitespace();
                    if (peek(']')) break;
                    expect(',');
                }
            }
            index++;
            return elements;
        }

        private String readString() {
            expect('"');
            StringBuilder result = new StringBuilder();
            while (index < text.length()) {
                char c = text.charAt(index++);
                if (c == '"') return result.toString();
                if (c < 32) fail();
                if (c == '\\') {
                    if (atEnd()) fail();
                    char escape = text.charAt(index++);
                    if (escape == 'u') {
                        int code = 0;
                        for (int i = 0; i < 4; i++) {
                            if (atEnd()) fail();
                            int digit = Character.digit(text.charAt(index++), 16);
                            if (digit < 0) fail();
                            code = code * 16 + digit;
                        }
                        c = (char) code;
                    } else {
                        int pos = "\"\\/bfnrt".indexOf(escape);
                        if (pos < 0) fail();
                        c = "\"\\/\b\f\n\r\t".charAt(pos);
                    }
                }
                result.append(c);
            }
            throw new IllegalArgumentException("Unterminated JSON string");
        }

        private void readLiteral(String literal) {
            if (!text.startsWith(literal, index)) {
                fail();
            }
            index += literal.length();
        }

        private void readNumber() {
            int start = index;
            if (peek('-')) {
                index++;
            }

            if (peek('0')) {
                index++;
            } else {
                readDigits(true);
            }

            if (peek('.')) {
                index++;
                readDigits(true);
            }

            if (peek('e') || peek('E')) {
                index++;
                if (peek('+') || peek('-')) {
                    index++;
                }
                readDigits(true);
            }

            if (start == index) {
                fail();
            }
        }

        private void readDigits(boolean requireOne) {
            int start = index;
            while (index < text.length() && Character.isDigit(text.charAt(index))) {
                index++;
            }
            if (requireOne && start == index) {
                fail();
            }
        }

        private boolean peek(char c) {
            return index < text.length() && text.charAt(index) == c;
        }

        private void expect(char c) {
            skipWhitespace();
            if (!peek(c)) {
                fail();
            }
            index++;
        }

        private void fail() {
            throw new IllegalArgumentException("Invalid JSON value.");
        }
    }
}
