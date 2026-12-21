package com.yekdb.query.executor;

import com.yekdb.procedure.ProcedureDefinition;
import com.yekdb.procedure.ProcedureParameter;
import com.yekdb.storage.record.Row;
import com.yekdb.storage.table.Column;
import com.yekdb.storage.table.ColumnTypeDefinition;
import com.yekdb.storage.table.DataType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Parses control flow once per invocation. SQL slices retain their original quoting. */
final class ProcedureProgram {
    private static final Pattern TOKEN = Pattern.compile(
            "'(?:''|[^'])*+'|\"(?:\"\"|[^\"])*+\"|[\\p{L}_][\\p{L}\\d_]*|\\d+|<=|>=|<>|!=|\\S");
    private static final int MAX_DEPTH = 64;

    private interface Step { void run(Frame frame); }
    private interface Expr { Object eval(Frame frame); }
    private record Token(String text, int offset) {}

    private final ProcedureDefinition definition;
    private final List<Token> tokens = new ArrayList<>();
    private final List<String> sql = new ArrayList<>();
    private final Map<String, ProcedureParameter> variables = new HashMap<>();
    private int cursor;
    private final Step program;

    static ProcedureProgram parse(ProcedureDefinition definition) {
        try {
            return new ProcedureProgram(definition);
        } catch (IllegalArgumentException failure) {
            throw new QueryExecutionException("Invalid declaration or literal in "
                    + definition.getProcedureName() + ": " + failure.getMessage(), failure);
        }
    }

    private ProcedureProgram(ProcedureDefinition definition) {
        this.definition = definition;
        for (var parameter : definition.getParameters()) {
            variables.put(key(parameter.getName()), parameter);
        }
        var matcher = TOKEN.matcher(definition.getBody());
        while (matcher.find()) {
            String text = matcher.group();
            if (text.equals("'") || text.equals("\"")) throw error("Unclosed string");
            tokens.add(new Token(text, matcher.start()));
        }
        program = block(0);
        if (!atEnd()) throw error("Unexpected " + peek());
    }

    List<String> sqlStatements() { return List.copyOf(sql); }

    private static String key(String name) { return name.toLowerCase(Locale.ROOT); }
    private boolean atEnd() { return cursor == tokens.size(); }
    private String peek() { return atEnd() ? "" : tokens.get(cursor).text(); }
    private int offset() { return atEnd() ? definition.getBody().length() : tokens.get(cursor).offset(); }
    private String take() {
        if (atEnd()) throw error("Unexpected end of procedure");
        return tokens.get(cursor++).text();
    }
    private boolean accept(String token) {
        if (!peek().equalsIgnoreCase(token)) return false;
        cursor++;
        return true;
    }
    private void require(String token) {
        if (!accept(token)) throw error("Expected " + token);
    }
    private QueryExecutionException error(String text) {
        return new QueryExecutionException(definition.getProcedureName() + " at " + offset() + ": " + text);
    }

    private Step block(int depth) {
        if (depth > MAX_DEPTH) throw error("Nesting limit exceeded");
        List<Step> steps = new ArrayList<>();
        while (!atEnd() && !List.of("ELSE", "END", "CATCH").contains(peek().toUpperCase(Locale.ROOT))) {
            if (accept(";")) continue;
            steps.add(statement(depth));
            if (!atEnd()) require(";");
        }
        if (depth == 0 && steps.isEmpty()) throw error("Empty procedure");
        return frame -> {
            for (Step step : steps) {
                if (frame.returned) break;
                step.run(frame);
            }
        };
    }

    private Step statement(int depth) {
        if (accept("IF")) {
            Expr condition = expression(0, 0);
            require("THEN");
            Step yes = block(depth + 1);
            Step no = accept("ELSE") ? block(depth + 1) : frame -> {};
            require("END");
            require("IF");
            return f -> (truth(condition.eval(f)) ? yes : no).run(f);
        }
        if (accept("WHILE")) {
            Expr condition = expression(0, 0);
            require("DO");
            Step body = block(depth + 1);
            require("END");
            require("WHILE");
            return f -> {
                while (!f.returned && truth(condition.eval(f))) {
                    if (--f.remaining < 0) throw new LoopLimit();
                    body.run(f);
                }
            };
        }
        if (accept("TRY")) {
            Step attempt = block(depth + 1);
            require("CATCH");
            Step handler = block(depth + 1);
            require("END");
            require("TRY");
            return f -> {
                try {
                    attempt.run(f);
                } catch (QueryExecutionException failure) {
                    handler.run(f);
                }
            };
        }
        if (accept("SIGNAL")) {
            Expr message = expression(0, 0);
            return f -> { throw new QueryExecutionException(String.valueOf(message.eval(f))); };
        }
        if (accept("RETURN")) {
            var output = variables.get("return_value");
            if (output != null && output.getMode() == ProcedureParameter.Mode.OUT)
                throw error("OUT return_value conflicts with RETURN");
            Expr result = expression(0, 0);
            return f -> {
                f.result = result.eval(f);
                f.returned = true;
            };
        }
        if (accept("DECLARE")) {
            if (depth != 0) throw error("DECLARE requires procedure scope");
            String name = key(take());
            String type = take();
            if (accept("(")) {
                type += "(" + take();
                if (accept(",")) type += "," + take();
                require(")");
                type += ")";
            }
            var local = new ProcedureParameter(name, ColumnTypeDefinition.parse(type));
            Expr initial = accept("DEFAULT") || accept("=") ? expression(0, 0) : f -> null;
            if (variables.putIfAbsent(name, local) != null) throw error("Duplicate variable " + name);
            return f -> f.assign(local, initial.eval(f));
        }
        if (accept("SET")) {
            String name = variable();
            var target = variables.get(name);
            if (definition.getParameters().contains(target) && target.getMode() == ProcedureParameter.Mode.IN)
                throw error("Cannot assign IN parameter " + name);
            require("=");
            Expr value = expression(0, 0);
            return f -> f.assign(target, value.eval(f));
        }
        int start = offset();
        while (!atEnd() && !peek().equals(";")) {
            if (accept(":")) {
                if (tokens.get(cursor - 1).offset() + 1 != offset()) throw error("Expected :name");
                variable();
            } else {
                take();
            }
        }
        String statement = definition.getBody().substring(start, offset()).trim();
        sql.add(statement);
        return f -> f.execute(statement);
    }

    private String variable() {
        String name = key(take());
        if (!variables.containsKey(name)) throw error("Unknown variable " + name);
        return name;
    }

    private Expr expression(int minimum, int depth) {
        if (depth > MAX_DEPTH) throw error("Expression nesting limit exceeded");
        Expr left;
        if (accept("(")) {
            left = expression(0, depth + 1);
            require(")");
        } else if (accept("-")) {
            Expr value = expression(5, depth + 1);
            left = f -> binary("-", 0, value.eval(f));
        } else if (peek().startsWith("'")) {
            String literal = take();
            left = f -> literal.substring(1, literal.length() - 1).replace("''", "'");
        } else if (peek().matches("\\d+")) {
            int number = Integer.parseInt(take());
            left = f -> number;
        } else if (accept("TRUE")) left = f -> true;
        else if (accept("FALSE")) left = f -> false;
        else if (accept("NULL")) left = f -> null;
        else {
            accept(":");
            String name = variable();
            left = f -> f.values.get(name);
        }
        int count = 0;
        while (true) {
            String op = peek().toUpperCase(Locale.ROOT);
            int precedence = switch (op) {
                case "OR" -> 0;
                case "AND" -> 1;
                case "=", "<>", "!=", ">", "<", ">=", "<=" -> 2;
                case "+", "-" -> 3;
                case "*", "/", "%" -> 4;
                default -> -1;
            };
            if (precedence < minimum) return left;
            if (++count > MAX_DEPTH) throw error("Expression too long");
            take();
            Expr first = left;
            Expr second = expression(precedence + 1, depth + 1);
            left = f -> switch (op) {
                case "AND" -> truth(first.eval(f)) && truth(second.eval(f));
                case "OR" -> truth(first.eval(f)) || truth(second.eval(f));
                default -> binary(op, first.eval(f), second.eval(f));
            };
        }
    }

    private static boolean truth(Object value) {
        if (value instanceof Boolean flag) return flag;
        throw new QueryExecutionException("Expected BOOLEAN condition");
    }

    private static int integer(Object value) {
        if (value instanceof Integer number) return number;
        throw new QueryExecutionException("Expected INT operand");
    }

    private static Object binary(String op, Object left, Object right) {
        if (op.equals("=")) return Objects.equals(left, right);
        if (op.equals("<>") || op.equals("!=")) return !Objects.equals(left, right);
        int a = integer(left);
        int b = integer(right);
        try {
            return switch (op) {
                case "<" -> a < b;
                case ">" -> a > b;
                case "<=" -> a <= b;
                case ">=" -> a >= b;
                case "+" -> Math.addExact(a, b);
                case "-" -> Math.subtractExact(a, b);
                case "*" -> Math.multiplyExact(a, b);
                case "/" -> Math.divideExact(a, b);
                case "%" -> a % b;
                default -> throw new QueryExecutionException("Unknown operator " + op);
            };
        } catch (ArithmeticException failure) {
            throw new QueryExecutionException("INT arithmetic error", failure);
        }
    }

    private static final class LoopLimit extends RuntimeException {
        LoopLimit() { super("Procedure loop limit exceeded"); }
    }

    private static final class Frame {
        final Map<String, Object> values;
        final Function<String, ExecuteResult> executor;
        int remaining = 100_000;
        boolean returned;
        Object result;
        ExecuteResult last;
        int affected;

        Frame(Map<String, Object> values, Function<String, ExecuteResult> executor) {
            this.values = values;
            this.executor = executor;
        }

        void assign(ProcedureParameter target, Object value) {
            try {
                target.validateValue(value);
                values.put(key(target.getName()), value);
            } catch (IllegalArgumentException failure) {
                throw new QueryExecutionException("Invalid assignment to " + target.getName(), failure);
            }
        }

        void execute(String statement) {
            try {
                last = executor.apply(statement);
                if (!last.isSuccess()) throw new QueryExecutionException(last.getMessage());
                affected += last.getAffectedRows();
            } catch (RuntimeException failure) {
                throw new QueryExecutionException("Procedure SQL failed: " + failure.getMessage(), failure);
            }
        }
    }

    ExecuteResult run(Map<String, Object> values, Function<String, ExecuteResult> executor) {
        Frame frame = new Frame(values, executor);
        var outputs = definition.getParameters().stream()
                .filter(p -> p.getMode() == ProcedureParameter.Mode.OUT).toList();
        for (var output : outputs) values.put(key(output.getName()), null);
        program.run(frame);
        String message = "Procedure executed successfully: " + definition.getProcedureName();
        if (!frame.returned && outputs.isEmpty()) {
            if (frame.last != null && (frame.last.hasColumns() || frame.last.hasRows())) return frame.last;
            return ExecuteResult.success(message, frame.affected);
        }
        List<Column> columns = new ArrayList<>();
        Row row = new Row();
        if (frame.returned) {
            DataType type = switch (frame.result) {
                case Integer i -> DataType.INT;
                case Boolean b -> DataType.BOOLEAN;
                case Double d -> DataType.DOUBLE;
                case Long l -> DataType.LONG;
                case null, default -> DataType.STRING;
            };
            columns.add(new Column("return_value", type));
            row.addValue(frame.result);
        }
        for (var output : outputs) {
            columns.add(Column.fromTypeDefinition(output.getName(), output.getTypeDefinition()));
            row.addValue(values.get(key(output.getName())));
        }
        return ExecuteResult.selectSuccess(message, columns, List.of(row));
    }
}
