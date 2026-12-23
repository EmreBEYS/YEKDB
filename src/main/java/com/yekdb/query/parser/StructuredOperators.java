package com.yekdb.query.parser;

import java.util.*;
import static com.yekdb.query.parser.SqlTokenType.*;

/** Lower infix operations into the existing scalar expression tree before clause parsing. */
final class StructuredOperators {
    private StructuredOperators() {}

    static List<SqlToken> lower(List<SqlToken> tokens) {
        List<SqlToken> out = new ArrayList<>();
        boolean predicate = false;
        for (int i = 0; i < tokens.size(); i++) {
            SqlToken token = tokens.get(i);
            if (token.is(WHERE) || token.is(HAVING)) predicate = true;
            if (!token.is(STRUCTURED_OPERATOR)) {
                out.add(token);
                continue;
            }
            String function = switch (token.getValue()) {
                case "->" -> "JSON_GET";
                case "->>" -> "JSON_TEXT";
                case "?" -> "JSON_HAS";
                case "@>" -> "CONTAINS_VALUE";
                case "<@" -> "CONTAINED_BY";
                case "&&" -> "ARRAY_OVERLAP";
                default -> throw new ParserException("Invalid structured operator");
            };
            int start = operandStart(out);
            SqlToken arg = tokens.get(++i);
            if (!arg.is(STRING_LITERAL) && !arg.is(NUMBER_LITERAL) && !arg.is(IDENTIFIER))
                throw new ParserException("Expected field, index or structured value");
            out.add(start, new SqlToken(LEFT_PARENTHESIS, "("));
            out.add(start, new SqlToken(IDENTIFIER, function));
            out.add(new SqlToken(COMMA, ","));
            out.add(arg);
            out.add(new SqlToken(RIGHT_PARENTHESIS, ")"));
            if (predicate && !token.getValue().startsWith("->")
                    && !tokens.get(i + 1).is(EQUALS) && !tokens.get(i + 1).is(NOT_EQUALS)) {
                out.add(new SqlToken(EQUALS, "="));
                out.add(new SqlToken(BOOLEAN_LITERAL, "true"));
            }
        }
        return out;
    }

    private static int operandStart(List<SqlToken> out) {
        int i = out.size() - 1;
        if (i >= 0 && out.get(i).is(RIGHT_PARENTHESIS)) {
            int depth = 1;
            while (--i >= 0) {
                if (out.get(i).is(RIGHT_PARENTHESIS)) depth++;
                if (out.get(i).is(LEFT_PARENTHESIS) && --depth == 0) { i--; break; }
            }
        }
        if (i < 0 || !(out.get(i).is(IDENTIFIER) || out.get(i).is(STRING_LITERAL)))
            throw new ParserException("Missing structured operand");
        return i >= 2 && out.get(i - 1).is(DOT) ? i - 2 : i;
    }
}
