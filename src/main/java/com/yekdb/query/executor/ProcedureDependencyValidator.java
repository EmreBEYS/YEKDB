package com.yekdb.query.executor;

import com.yekdb.database.Database;
import com.yekdb.procedure.ProcedureDefinition;
import com.yekdb.procedure.ProcedureParameter;
import com.yekdb.query.command.CallProcedureCommand;
import com.yekdb.query.command.Command;
import com.yekdb.query.command.DeleteCommand;
import com.yekdb.query.command.InsertCommand;
import com.yekdb.query.command.SelectCommand;
import com.yekdb.query.command.UpdateCommand;
import com.yekdb.query.mapper.StatementCommandMapper;
import com.yekdb.query.parser.SqlParser;
import com.yekdb.storage.table.TableManager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Procedure gövdelerinin şema ve procedure bağımlılıklarını doğrular. */
final class ProcedureDependencyValidator {

    private final ManagementCommandParser parser = new ManagementCommandParser();

    void validateCatalog(Database database, TableManager tableManager) {
        for (ProcedureDefinition definition
                : database.getProcedureCatalog().listProcedures()) {
            validate(definition, database, tableManager);
        }
    }

    void validate(
            ProcedureDefinition definition,
            Database database,
            TableManager tableManager
    ) {
        Set<String> parameterNames = new HashSet<>();
        for (ProcedureParameter parameter : definition.getParameters()) {
            String normalized = parameter.getName().toLowerCase(Locale.ROOT);
            if (!parameterNames.add(normalized)) {
                throw new QueryExecutionException(
                        "Duplicate procedure parameter: " + parameter.getName());
            }
        }

        for (String statement : splitStatements(definition.getBody())) {
            Command command;
            try {
                command = parseCommand(replaceParameters(statement));
            } catch (RuntimeException exception) {
                throw new QueryExecutionException(
                        "Invalid procedure body in " + definition.getProcedureName()
                                + ": " + statement,
                        exception);
            }

            String tableName = referencedTable(command);
            if (tableName != null
                    && tableManager.listTableNames().stream()
                    .noneMatch(name -> name.equalsIgnoreCase(tableName))
                    && !database.getViewCatalog().containsView(tableName)) {
                throw new QueryExecutionException(
                        "Procedure " + definition.getProcedureName()
                                + " references missing table or view: " + tableName);
            }

            if (tableName != null && !database.getViewCatalog().containsView(tableName)) {
                var columns = command instanceof InsertCommand insert
                        ? insert.getColumns()
                        : command instanceof UpdateCommand update
                        ? update.getUpdatedValues().keySet() : List.<String>of();
                for (String column : columns) {
                    if (!tableManager.getTable(tableName).hasColumn(column)) {
                        throw new QueryExecutionException("Procedure " + definition.getProcedureName()
                                + " references missing column: " + tableName + "." + column);
                    }
                }
            }

            if (command instanceof CallProcedureCommand call
                    && !call.getProcedureName().equalsIgnoreCase(
                    definition.getProcedureName())
                    && !database.getProcedureCatalog().containsProcedure(
                    call.getProcedureName())) {
                throw new QueryExecutionException(
                        "Procedure " + definition.getProcedureName()
                                + " references missing procedure: "
                                + call.getProcedureName());
            }
        }
    }

    private Command parseCommand(String statement) {
        String firstKeyword = statement.trim()
                .split("\\s+", 2)[0]
                .toUpperCase(Locale.ROOT);
        if (firstKeyword.equals("INSERT")
                || firstKeyword.equals("SELECT")
                || firstKeyword.equals("UPDATE")
                || firstKeyword.equals("DELETE")) {
            return StatementCommandMapper.map(new SqlParser().parse(statement));
        }
        return parser.parse(statement);
    }

    private String referencedTable(Command command) {
        if (command instanceof SelectCommand value) return value.getTableName();
        if (command instanceof InsertCommand value) return value.getTableName();
        if (command instanceof UpdateCommand value) return value.getTableName();
        if (command instanceof DeleteCommand value) return value.getTableName();
        return null;
    }

    private List<String> splitStatements(String body) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean singleQuoted = false;
        boolean doubleQuoted = false;

        for (int index = 0; index < body.length(); index++) {
            char character = body.charAt(index);
            if (character == '\'' && !doubleQuoted) singleQuoted = !singleQuoted;
            if (character == '"' && !singleQuoted) doubleQuoted = !doubleQuoted;

            if (character == ';' && !singleQuoted && !doubleQuoted) {
                addStatement(statements, current);
                current.setLength(0);
            } else {
                current.append(character);
            }
        }
        addStatement(statements, current);
        return statements;
    }

    private void addStatement(List<String> statements, StringBuilder current) {
        String statement = current.toString().trim();
        if (!statement.isBlank()) statements.add(statement);
    }

    private String replaceParameters(String statement) {
        StringBuilder result = new StringBuilder();
        boolean singleQuoted = false;
        boolean doubleQuoted = false;

        for (int index = 0; index < statement.length();) {
            char character = statement.charAt(index);
            if (character == '\'' && !doubleQuoted) singleQuoted = !singleQuoted;
            if (character == '"' && !singleQuoted) doubleQuoted = !doubleQuoted;

            if (!singleQuoted && !doubleQuoted && character == ':'
                    && index + 1 < statement.length()
                    && isIdentifierStart(statement.charAt(index + 1))) {
                int end = index + 2;
                while (end < statement.length()
                        && isIdentifierPart(statement.charAt(end))) end++;
                result.append("NULL");
                index = end;
            } else {
                result.append(character);
                index++;
            }
        }
        return result.toString();
    }

    private boolean isIdentifierStart(char value) {
        return Character.isLetter(value) || value == '_';
    }

    private boolean isIdentifierPart(char value) {
        return Character.isLetterOrDigit(value) || value == '_';
    }
}
