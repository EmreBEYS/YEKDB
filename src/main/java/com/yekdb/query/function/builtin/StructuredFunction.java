package com.yekdb.query.function.builtin;

import com.yekdb.query.function.*;
import com.yekdb.storage.table.SqlStructuredValueValidator;
import java.util.List;

public enum StructuredFunction implements SqlFunction {
    JSON_GET, JSON_TEXT, JSON_HAS, CONTAINS_VALUE, CONTAINED_BY, ARRAY_OVERLAP;

    public String getName() { return name(); }
    public FunctionType getType() { return FunctionType.SCALAR; }
    public int getMinimumArgumentCount() { return 2; }
    public int getMaximumArgumentCount() { return 2; }

    public Object execute(List<FunctionParameter> args) {
        validateArgumentCount(args);
        if (args.get(0).isNull() || args.get(1).isNull()) return null;
        String left = args.get(0).asString();
        Object key = args.get(1).getValue();
        return switch (this) {
            case JSON_GET, JSON_TEXT -> SqlStructuredValueValidator.jsonField(left, key, this == JSON_TEXT);
            case JSON_HAS -> SqlStructuredValueValidator.jsonField(left, key, false) != null;
            case ARRAY_OVERLAP -> SqlStructuredValueValidator.arrayMatch(left, args.get(1).asString(), true);
            case CONTAINS_VALUE -> contains(left, args.get(1).asString());
            case CONTAINED_BY -> contains(args.get(1).asString(), left);
        };
    }

    private boolean contains(String left, String right) {
        if (SqlStructuredValueValidator.isValidJson(left) && SqlStructuredValueValidator.isValidJson(right))
            return SqlStructuredValueValidator.jsonContains(left, right);
        return SqlStructuredValueValidator.arrayMatch(left, right, false);
    }
}
