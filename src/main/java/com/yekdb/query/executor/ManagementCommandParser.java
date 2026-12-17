package com.yekdb.query.executor;

import com.yekdb.constraint.Constraint;
import com.yekdb.constraint.ForeignKeyConstraint;
import com.yekdb.constraint.NotNullConstraint;
import com.yekdb.constraint.PrimaryKeyConstraint;
import com.yekdb.constraint.ReferentialAction;
import com.yekdb.constraint.UniqueConstraint;
import com.yekdb.procedure.ProcedureParameter;
import com.yekdb.query.command.*;
import com.yekdb.query.parser.SqlParser;
import com.yekdb.query.statement.SelectStatement;
import com.yekdb.query.statement.Statement;
import com.yekdb.storage.table.Column;
import com.yekdb.storage.table.ColumnTypeDefinition;
import com.yekdb.storage.table.DataType;
import com.yekdb.trigger.TriggerEvent;
import com.yekdb.trigger.TriggerTiming;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * QueryExecutor'Ä±n yÃ¶netim SQL parser yolu.
 *
 * Sprint 00-24 Phase 5:
 *
 * CREATE TABLE iÃ§in aÅŸaÄŸÄ±daki constraint syntax'larÄ± desteklenir:
 *
 * id INT PRIMARY KEY
 * username STRING UNIQUE
 * email STRING NOT NULL
 * PRIMARY KEY (student_id, course_id)
 * UNIQUE (first_name, last_name)
 * FOREIGN KEY (user_id) REFERENCES users(id)
 *
 * Sprint 00-30 Phase 2:
 *
 * CREATE VIEW view_name AS SELECT ...
 *
 * Sprint 00-30 Phase 6:
 *
 * CREATE TRIGGER trigger_name BEFORE|AFTER INSERT|UPDATE|DELETE ON table_name BEGIN ... END
 * DROP TRIGGER trigger_name
 *
 * Sprint 00-30 Phase 10:
 *
 * SHOW TRIGGERS
 * SHOW TRIGGERS FROM table_name
 *
 * Sprint 00-30 Phase 11:
 *
 * SHOW VIEWS
 *
 * Sprint 00-34 Phase 2:
 *
 * CREATE [OR REPLACE] PROCEDURE procedure_name([param TYPE, ...]) BEGIN ... END
 * CREATE PROCEDURE IF NOT EXISTS procedure_name([param TYPE, ...]) BEGIN ... END
 * DROP PROCEDURE [IF EXISTS] procedure_name
 * SHOW PROCEDURES
 * SHOW PROCEDURES LIKE 'pattern'
 * SHOW PROCEDURE procedure_name
 * DESCRIBE PROCEDURE procedure_name
 * CALL procedure_name([literal, ...])
 * CALL procedure_name([param => literal, ...])
 */
final class ManagementCommandParser {

    Command parse(String sql) {
        String upperSql = sql.toUpperCase(Locale.ROOT);

        if (upperSql.equals("CHECKPOINT")) {
            return new CheckpointCommand();
        }

        if (upperSql.startsWith("VACUUM ")) {
            String tableName = extractValueAfterKeyword(sql, "VACUUM");
            if (tableName.contains(" ")) {
                throw new QueryExecutionException(
                        "VACUUM must use 'VACUUM table_name' syntax."
                );
            }
            return new VacuumCommand(tableName);
        }

        if (upperSql.startsWith("ANALYZE ")) {
            String tableName = extractValueAfterKeyword(sql, "ANALYZE");
            if (tableName.contains(" ")) {
                throw new QueryExecutionException(
                        "ANALYZE must use 'ANALYZE table_name' syntax."
                );
            }
            return new AnalyzeTableCommand(tableName);
        }

        if (upperSql.startsWith("SHOW STATISTICS ")) {
            String tableName = sql.substring("SHOW STATISTICS".length()).trim();
            if (tableName.toUpperCase(Locale.ROOT).startsWith("FROM ")) {
                tableName = tableName.substring("FROM ".length()).trim();
            }
            if (tableName.isBlank() || tableName.contains(" ")) {
                throw new QueryExecutionException(
                        "SHOW STATISTICS must use 'SHOW STATISTICS table_name' syntax."
                );
            }
            return new ShowStatisticsCommand(tableName);
        }

        if (upperSql.startsWith("CREATE DATABASE ")) {
            return new CreateDatabaseCommand(
                    extractValueAfterKeyword(sql, "CREATE DATABASE")
            );
        }

        if (upperSql.startsWith("USE DATABASE ")) {
            return new UseDatabaseCommand(
                    extractValueAfterKeyword(sql, "USE DATABASE")
            );
        }

        if (upperSql.startsWith("USE ")) {
            return new UseDatabaseCommand(
                    extractValueAfterKeyword(sql, "USE")
            );
        }

        if (upperSql.startsWith("DROP DATABASE ")) {
            return new DropDatabaseCommand(
                    extractValueAfterKeyword(sql, "DROP DATABASE")
            );
        }

        if (upperSql.startsWith("CREATE UNIQUE INDEX ")) {
            return parseCreateIndexCommand(sql, true);
        }

        if (upperSql.startsWith("CREATE INDEX ")) {
            return parseCreateIndexCommand(sql, false);
        }

        if (upperSql.startsWith("CREATE VIEW ")) {
            return parseCreateViewCommand(sql);
        }

        if (upperSql.startsWith("CREATE TRIGGER ")) {
            return parseCreateTriggerCommand(sql);
        }

        if (upperSql.startsWith("CREATE OR REPLACE PROCEDURE ")) {
            return parseCreateProcedureCommand(
                    sql,
                    "CREATE OR REPLACE PROCEDURE",
                    true,
                    false
            );
        }

        if (upperSql.startsWith("CREATE PROCEDURE IF NOT EXISTS ")) {
            return parseCreateProcedureCommand(
                    sql,
                    "CREATE PROCEDURE IF NOT EXISTS",
                    false,
                    true
            );
        }

        if (upperSql.startsWith("CREATE PROCEDURE ")) {
            return parseCreateProcedureCommand(
                    sql,
                    "CREATE PROCEDURE",
                    false,
                    false
            );
        }

        if (upperSql.equals("SHOW VIEWS")
                || upperSql.equals("SHOW VIEWS;")) {
            return new ShowViewsCommand();
        }

        if (upperSql.equals("SHOW PROCEDURES")
                || upperSql.equals("SHOW PROCEDURES;")
                || upperSql.startsWith("SHOW PROCEDURES ")) {
            return parseShowProceduresCommand(sql);
        }

        if (upperSql.startsWith("SHOW PROCEDURE ")) {
            return new ShowProcedureCommand(
                    extractValueAfterKeyword(
                            stripOptionalSemicolon(sql),
                            "SHOW PROCEDURE"
                    )
            );
        }

        if (upperSql.startsWith("DESCRIBE PROCEDURE ")) {
            return new DescribeProcedureCommand(
                    extractValueAfterKeyword(
                            stripOptionalSemicolon(sql),
                            "DESCRIBE PROCEDURE"
                    )
            );
        }

        if (upperSql.equals("SHOW TRANSACTION")
                || upperSql.equals("SHOW TRANSACTION;")) {
            return new ShowTransactionCommand();
        }

        if (upperSql.equals("SHOW SAVEPOINTS")
                || upperSql.equals("SHOW SAVEPOINTS;")) {
            return new ShowSavepointsCommand();
        }

        if (upperSql.equals("SHOW TRIGGERS")
                || upperSql.startsWith("SHOW TRIGGERS ")) {
            return parseShowTriggersCommand(sql);
        }

        if (upperSql.startsWith("DROP INDEX ")) {
            return new DropIndexCommand(
                    extractValueAfterKeyword(sql, "DROP INDEX")
            );
        }

        if (upperSql.startsWith("DROP VIEW ")) {
            return new DropViewCommand(
                    extractValueAfterKeyword(
                            stripOptionalSemicolon(sql),
                            "DROP VIEW"
                    )
            );
        }

        if (upperSql.startsWith("DROP TRIGGER ")) {
            return new DropTriggerCommand(
                    extractValueAfterKeyword(
                            stripOptionalSemicolon(sql),
                            "DROP TRIGGER"
                    )
            );
        }

        if (upperSql.startsWith("DROP PROCEDURE ")) {
            return parseDropProcedureCommand(
                    sql
            );
        }

        if (upperSql.startsWith("CALL ")) {
            return parseCallProcedureCommand(sql);
        }

        if (upperSql.startsWith("CREATE TABLE ")) {
            return parseCreateTableCommand(sql);
        }

        if (upperSql.startsWith("DROP TABLE ")) {
            return new DropTableCommand(
                    extractValueAfterKeyword(sql, "DROP TABLE")
            );
        }

        if (upperSql.startsWith("ALTER TABLE ")) {
            return parseAlterTableCommand(sql);
        }

        throw new QueryExecutionException(
                "Unsupported SQL statement: " + sql
        );
    }

    private ShowTriggersCommand parseShowTriggersCommand(String sql) {
        String normalizedSql =
                stripOptionalSemicolon(sql)
                        .trim();

        String remaining =
                normalizedSql.substring(
                        "SHOW TRIGGERS".length()
                ).trim();

        if (remaining.isEmpty()) {
            return new ShowTriggersCommand();
        }

        if (!remaining.toUpperCase(Locale.ROOT)
                .startsWith("FROM ")) {
            throw new QueryExecutionException(
                    "SHOW TRIGGERS must use 'SHOW TRIGGERS' or 'SHOW TRIGGERS FROM table_name' syntax."
            );
        }

        String tableName =
                remaining.substring(
                        "FROM".length()
                ).trim();

        if (tableName.isBlank()
                || tableName.contains(" ")) {
            throw new QueryExecutionException(
                    "SHOW TRIGGERS FROM must contain one table name."
            );
        }

        return new ShowTriggersCommand(
                tableName
        );
    }

    /**
     * CREATE TRIGGER syntax'ini ayrÄ±ÅŸtÄ±rÄ±r.
     *
     * Desteklenen biÃ§im:
     * CREATE TRIGGER trigger_name BEFORE|AFTER INSERT|UPDATE|DELETE ON table_name BEGIN ... END
     */
    private CreateTriggerCommand parseCreateTriggerCommand(String sql) {
        String remaining =
                stripOptionalSemicolon(
                        sql.substring(
                                "CREATE TRIGGER".length()
                        ).trim()
                );

        List<String> headerParts =
                splitTriggerHeaderAndBody(
                        remaining
                );

        String header =
                headerParts.get(0);

        String body =
                headerParts.get(1);

        String[] tokens =
                header.split("\\s+");

        if (tokens.length != 5) {
            throw new QueryExecutionException(
                    "CREATE TRIGGER must use 'CREATE TRIGGER name BEFORE|AFTER INSERT|UPDATE|DELETE ON table BEGIN ... END' syntax."
            );
        }

        if (!tokens[3].equalsIgnoreCase("ON")) {
            throw new QueryExecutionException(
                    "CREATE TRIGGER must contain ON before table name."
            );
        }

        return new CreateTriggerCommand(
                tokens[0],
                tokens[4],
                parseTriggerTiming(tokens[1]),
                parseTriggerEvent(tokens[2]),
                body
        );
    }

    /**
     * CREATE PROCEDURE syntax'ini ayrÄ±ÅŸtÄ±rÄ±r.
     *
     * Desteklenen biÃ§im:
     * CREATE [OR REPLACE] PROCEDURE name([param TYPE, ...]) BEGIN ... END
     */
    private CreateProcedureCommand parseCreateProcedureCommand(
            String sql,
            String keyword,
            boolean replaceExisting,
            boolean ifNotExists
    ) {
        String remaining =
                stripOptionalSemicolon(
                        sql.substring(
                                keyword.length()
                        ).trim()
                );

        List<String> headerParts =
                splitProcedureHeaderAndBody(
                        remaining
                );

        String header =
                headerParts.get(0);

        String body =
                headerParts.get(1);

        int openIndex =
                header.indexOf('(');

        int closeIndex =
                header.lastIndexOf(')');

        if (openIndex <= 0
                || closeIndex <= openIndex
                || closeIndex != header.length() - 1) {
            throw new QueryExecutionException(
                    "CREATE PROCEDURE must use 'CREATE PROCEDURE name([param TYPE, ...]) BEGIN ... END' syntax."
            );
        }

        String procedureName =
                header.substring(
                        0,
                        openIndex
                ).trim();

        String parameterSection =
                header.substring(
                        openIndex + 1,
                        closeIndex
                ).trim();

        if (procedureName.isBlank()
                || procedureName.chars()
                .anyMatch(Character::isWhitespace)) {
            throw new QueryExecutionException(
                    "CREATE PROCEDURE statement must contain one procedure name."
            );
        }

        return new CreateProcedureCommand(
                procedureName,
                parseProcedureParameters(
                        parameterSection
                ),
                body,
                replaceExisting,
                ifNotExists
        );
    }

    private ShowProceduresCommand parseShowProceduresCommand(String sql) {
        String normalizedSql =
                stripOptionalSemicolon(sql)
                        .trim();

        String remaining =
                normalizedSql.substring(
                        "SHOW PROCEDURES".length()
                ).trim();

        if (remaining.isEmpty()) {
            return new ShowProceduresCommand();
        }

        if (!remaining.toUpperCase(Locale.ROOT)
                .startsWith("LIKE ")) {
            throw new QueryExecutionException(
                    "SHOW PROCEDURES must use 'SHOW PROCEDURES' or 'SHOW PROCEDURES LIKE 'pattern'' syntax."
            );
        }

        String patternLiteral =
                remaining.substring(
                        "LIKE".length()
                ).trim();

        if (!isSingleQuotedLiteral(patternLiteral)) {
            throw new QueryExecutionException(
                    "SHOW PROCEDURES LIKE requires a quoted pattern."
            );
        }

        return new ShowProceduresCommand(
                unquoteSingleQuotedLiteral(
                        patternLiteral
                )
        );
    }

    private boolean isSingleQuotedLiteral(String value) {
        return value.length() >= 2
                && value.startsWith("'")
                && value.endsWith("'");
    }

    private String unquoteSingleQuotedLiteral(String value) {
        return value.substring(
                1,
                value.length() - 1
        ).replace("''", "'");
    }

    private List<String> splitProcedureHeaderAndBody(
            String remaining
    ) {
        int beginIndex =
                findKeywordOutsideQuotes(
                        remaining,
                        "BEGIN"
                );

        if (beginIndex < 0) {
            throw new QueryExecutionException(
                    "CREATE PROCEDURE must contain BEGIN."
            );
        }

        String header =
                remaining.substring(
                        0,
                        beginIndex
                ).trim();

        String bodyWithEnd =
                remaining.substring(
                        beginIndex + "BEGIN".length()
                ).trim();

        int endIndex =
                findLastKeywordOutsideQuotes(
                        bodyWithEnd,
                        "END"
                );

        if (endIndex < 0) {
            throw new QueryExecutionException(
                    "CREATE PROCEDURE must end with END."
            );
        }

        String body =
                bodyWithEnd.substring(
                        0,
                        endIndex
                ).trim();

        String trailing =
                bodyWithEnd.substring(
                        endIndex + "END".length()
                ).trim();

        if (!trailing.isBlank()) {
            throw new QueryExecutionException(
                    "Unexpected text after CREATE PROCEDURE END: "
                            + trailing
            );
        }

        if (header.isBlank()) {
            throw new QueryExecutionException(
                    "CREATE PROCEDURE header cannot be empty."
            );
        }

        if (body.isBlank()) {
            throw new QueryExecutionException(
                    "CREATE PROCEDURE body cannot be empty."
            );
        }

        return List.of(
                header,
                body
        );
    }

    private List<ProcedureParameter> parseProcedureParameters(
            String parameterSection
    ) {
        if (parameterSection.isBlank()) {
            return List.of();
        }

        List<ProcedureParameter> parameters =
                new ArrayList<>();

        for (String definition : splitTopLevelDefinitions(
                parameterSection
        )) {
            String[] parts =
                    definition.trim()
                            .split("\\s+", 2);

            if (parts.length != 2
                    || parts[0].isBlank()
                    || parts[1].isBlank()) {
                throw new QueryExecutionException(
                        "Invalid procedure parameter definition: "
                                + definition
                );
            }

            try {
                parameters.add(
                        new ProcedureParameter(
                                parts[0],
                                ColumnTypeDefinition.parse(
                                        parts[1].trim()
                                )
                        )
                );

            } catch (RuntimeException exception) {
                throw new QueryExecutionException(
                        "Invalid procedure parameter definition: "
                                + definition,
                        exception
                );
            }
        }

        return List.copyOf(parameters);
    }

    private CallProcedureCommand parseCallProcedureCommand(String sql) {
        String remaining =
                stripOptionalSemicolon(
                        sql.substring(
                                "CALL".length()
                        ).trim()
                );

        int openIndex =
                remaining.indexOf('(');

        int closeIndex =
                remaining.lastIndexOf(')');

        if (openIndex <= 0
                || closeIndex < openIndex
                || closeIndex != remaining.length() - 1) {
            throw new QueryExecutionException(
                    "CALL must use 'CALL procedure_name([literal, ...])' syntax."
            );
        }

        String procedureName =
                remaining.substring(
                        0,
                        openIndex
                ).trim();

        if (procedureName.isBlank()
                || procedureName.chars()
                .anyMatch(Character::isWhitespace)) {
            throw new QueryExecutionException(
                    "CALL statement must contain one procedure name."
            );
        }

        String argumentSection =
                remaining.substring(
                        openIndex + 1,
                        closeIndex
                ).trim();

        if (containsNamedCallArgument(argumentSection)) {
            return new CallProcedureCommand(
                    procedureName,
                    parseNamedCallArguments(
                            argumentSection
                    )
            );
        }

        return new CallProcedureCommand(
                procedureName,
                parseCallArguments(
                        argumentSection
                )
        );
    }

    private DropProcedureCommand parseDropProcedureCommand(String sql) {
        String remaining =
                stripOptionalSemicolon(sql)
                        .substring(
                                "DROP PROCEDURE".length()
                        )
                        .trim();

        if (remaining.isBlank()) {
            throw new QueryExecutionException(
                    "DROP PROCEDURE statement requires a name."
            );
        }

        String upperRemaining =
                remaining.toUpperCase(Locale.ROOT);

        if (upperRemaining.startsWith("IF EXISTS ")) {
            String procedureName =
                    remaining.substring(
                            "IF EXISTS".length()
                    ).trim();

            if (procedureName.isBlank()
                    || procedureName.contains(" ")) {
                throw new QueryExecutionException(
                        "DROP PROCEDURE IF EXISTS requires exactly one procedure name."
                );
            }

            return new DropProcedureCommand(
                    procedureName,
                    true
            );
        }

        return new DropProcedureCommand(
                remaining
        );
    }

    private List<Object> parseCallArguments(
            String argumentSection
    ) {
        if (argumentSection.isBlank()) {
            return List.of();
        }

        List<Object> arguments =
                new ArrayList<>();

        for (String argument : splitTopLevelSqlList(
                argumentSection
        )) {
            arguments.add(
                    parseProcedureLiteral(
                            argument
                    )
            );
        }

        return java.util.Collections.unmodifiableList(
                arguments
        );
    }

    private boolean containsNamedCallArgument(
            String argumentSection
    ) {
        if (argumentSection.isBlank()) {
            return false;
        }

        return splitTopLevelSqlList(argumentSection)
                .stream()
                .anyMatch(argument ->
                        findNamedArgumentSeparator(argument) >= 0
                );
    }

    private Map<String, Object> parseNamedCallArguments(
            String argumentSection
    ) {
        if (argumentSection.isBlank()) {
            return Map.of();
        }

        Map<String, Object> arguments =
                new java.util.LinkedHashMap<>();

        for (String argument : splitTopLevelSqlList(
                argumentSection
        )) {
            int separatorIndex =
                    findNamedArgumentSeparator(
                            argument
                    );

            if (separatorIndex < 0) {
                throw new QueryExecutionException(
                        "CALL cannot mix positional and named arguments."
                );
            }

            String parameterName =
                    argument.substring(
                            0,
                            separatorIndex
                    ).trim();

            String literal =
                    argument.substring(
                            separatorIndex + 2
                    ).trim();

            if (parameterName.isBlank()
                    || parameterName.chars()
                    .anyMatch(Character::isWhitespace)) {
                throw new QueryExecutionException(
                        "CALL named argument must contain one parameter name."
                );
            }

            String normalizedParameterName =
                    parameterName.toLowerCase(Locale.ROOT);

            if (arguments.containsKey(normalizedParameterName)) {
                throw new QueryExecutionException(
                        "Duplicate CALL named argument: "
                                + normalizedParameterName
                );
            }

            arguments.put(
                    normalizedParameterName,
                    parseProcedureLiteral(
                            literal
                    )
            );
        }

        return java.util.Collections.unmodifiableMap(
                arguments
        );
    }

    private int findNamedArgumentSeparator(String value) {
        boolean insideSingleQuote = false;
        boolean insideDoubleQuote = false;

        for (int index = 0;
             index < value.length() - 1;
             index++) {

            char character =
                    value.charAt(index);

            if (character == '\''
                    && !insideDoubleQuote) {
                insideSingleQuote = !insideSingleQuote;
                continue;
            }

            if (character == '"'
                    && !insideSingleQuote) {
                insideDoubleQuote = !insideDoubleQuote;
                continue;
            }

            if (!insideSingleQuote
                    && !insideDoubleQuote
                    && character == '='
                    && value.charAt(index + 1) == '>') {
                return index;
            }
        }

        return -1;
    }

    private Object parseProcedureLiteral(String rawValue) {
        String value =
                rawValue.trim();

        if (value.isBlank()) {
            throw new QueryExecutionException(
                    "CALL argument cannot be empty."
            );
        }

        if ((value.startsWith("'") && value.endsWith("'"))
                || (value.startsWith("\"") && value.endsWith("\""))) {
            return value.substring(
                    1,
                    value.length() - 1
            ).replace("''", "'");
        }

        if (value.equalsIgnoreCase("true")) {
            return true;
        }

        if (value.equalsIgnoreCase("false")) {
            return false;
        }

        if (value.equalsIgnoreCase("null")) {
            return null;
        }

        if (value.contains(".")) {
            try {
                return Double.parseDouble(value);
            } catch (NumberFormatException exception) {
                throw new QueryExecutionException(
                        "Invalid CALL numeric argument: "
                                + rawValue,
                        exception
                );
            }
        }

        try {
            long longValue =
                    Long.parseLong(value);

            if (longValue >= Integer.MIN_VALUE
                    && longValue <= Integer.MAX_VALUE) {
                return (int) longValue;
            }

            return longValue;

        } catch (NumberFormatException exception) {
            throw new QueryExecutionException(
                    "CALL arguments must be SQL literals: "
                            + rawValue,
                    exception
            );
        }
    }

    private List<String> splitTriggerHeaderAndBody(
            String remaining
    ) {
        int beginIndex =
                findKe×NøÚÚ$z{-®éÜj×…µ”°(€€€€€€€€€€€€€€€€€€€±½…±½±Õµ¹Ì°(€€€€€€€€€€€€€€€€€€€É•™•É•¹•‘Q…‰±•9…µ”°(€€€€€€€€€€€€€€€€€€€É•™•É•¹•‘½±Õµ¹Ì°(€€€€€€€€€€€€€€€€€€€É•™•É•¹Ñ¥…±Ñ¥½¹Ì¹½¹•±•Ñ” ¤°(€€€€€€€€€€€€€€€€€€€É•™•É•¹Ñ¥…±Ñ¥½¹Ì¹½¹UÁ‘…Ñ” ¤(€€€€€€€€€€€€¤ì(€€€€€€€ô…Ñ €¡%±±•…±ÉÕµ•¹Ñá•ÁÑ¥½¸•á•ÁÑ¥½¸¤ì(€€€€€€€€€€€Ñ¡É½Ü¹•ÜEÕ•Éåá•ÕÑ¥½¹á•ÁÑ¥½¸ (€€€€€€€€€€€€€€€€€€€€‰%¹Ù…±¥=I%8-d½¹ÍÑÉ…¥¹Ğè€ˆ€¬‘•™¥¹¥Ñ¥½¸°(€€€€€€€€€€€€€€€€€€€•á•ÁÑ¥½¸(€€€€€€€€€€€€¤ì(€€€€€€€ô(€€€ô((€€€ÁÉ¥Ù…Ñ”I•™•É•¹Ñ¥…±Ñ¥½¹ÌÁ…ÉÍ•I•™•É•¹Ñ¥…±Ñ¥½¹Ì (€€€€€€€€€€€MÑÉ¥¹œ…Ñ¥½¹M•Ñ¥½¸°(€€€€€€€€€€€MÑÉ¥¹œ‘•™¥¹¥Ñ¥½¸(€€€€¤ì(€€€€€€€I•™•É•¹Ñ¥…±Ñ¥½¸½¹•±•Ñ”€ôI•™•É•¹Ñ¥…±Ñ¥½¸¹IMQI%Pì(€€€€€€€I•™•É•¹Ñ¥…±Ñ¥½¸½¹UÁ‘…Ñ”€ôI•™•É•¹Ñ¥…±Ñ¥½¸¹IMQI%Pì((€€€€€€€¥˜€¡…Ñ¥½¹M•Ñ¥½¸€ôô¹Õ±°ñğ…Ñ¥½¹M•Ñ¥½¸¹¥Í	±…¹¬ ¤¤ì(€€€€€€€€€€€É•ÑÕÉ¸¹•ÜI•™•É•¹Ñ¥…±Ñ¥½¹Ì¡½¹•±•Ñ”°½¹UÁ‘…Ñ”¤ì(€€€€€€€ô((€€€€€€€MÑÉ¥¹mtÑ½­•¹Ì€ô…Ñ¥½¹M•Ñ¥½¸¹ÑÉ¥´ ¤¹ÍÁ±¥Ğ ‰qqÌ¬ˆ¤ì(€€€€€€€‰½½±•…¸‘•±•Ñ••™¥¹•€ô™…±Í”ì(€€€€€€€‰½½±•…¸ÕÁ‘…Ñ••™¥¹•€ô™…±Í”ì(€€€€€€€¥¹Ğ¥¹‘•à€ô€Àì((€€€€€€€İ¡¥±”€¡¥¹‘•à€ğÑ½­•¹Ì¹±•¹Ñ ¤ì(€€€€€€€€€€€¥˜€ …Ñ½­•¹Ím¥¹‘•át¹•ÅÕ…±Í%¹½É•…Í” ‰=8ˆ¤ñğ¥¹‘•à€¬€È€øôÑ½­•¹Ì¹±•¹Ñ ¤ì(€€€€€€€€€€€€€€€Ñ¡É½Ü¥¹Ù…±¥‘I•™•É•¹Ñ¥…±Ñ¥½¹Må¹Ñ…à¡‘•™¥¹¥Ñ¥½¸¤ì(€€€€€€€€€€€ô((€€€€€€€€€€€MÑÉ¥¹œ•Ù•¹Ğ€ôÑ½­•¹Ím¥¹‘•à€¬€Åt¹Ñ½UÁÁ•É…Í”¡1½…±”¹I==P¤ì(€€€€€€€€€€€‰½½±•…¸¥Í•±•Ñ”€ô•Ù•¹Ğ¹•ÅÕ…±Ì ‰1Qˆ¤ì(€€€€€€€€€€€‰½½±•…¸¥ÍUÁ‘…Ñ”€ô•Ù•¹Ğ¹•ÅÕ…±Ì ‰UAQˆ¤ì((€€€€€€€€€€€¥˜€ …¥Í•±•Ñ”€˜˜€…¥ÍUÁ‘…Ñ”¤ì(€€€€€€€€€€€€€€€Ñ¡É½Ü¥¹Ù…±¥‘I•™•É•¹Ñ¥…±Ñ¥½¹Må¹Ñ…à¡‘•™¥¹¥Ñ¥½¸¤ì(€€€€€€€€€€€ô((€€€€€€€€€€€¥˜€¡¥Í•±•Ñ”€˜˜‘•±•Ñ••™¥¹•¤ì(€€€€€€€€€€€€€€€Ñ¡É½Ü¹•ÜEÕ•Éåá•ÕÑ¥½¹á•ÁÑ¥½¸ (€€€€€€€€€€€€€€€€€€€€€€€€‰=I%8-d…¹¹½Ğ‘•™¥¹”=81Qµ½É”Ñ¡…¸½¹”è€ˆ(€€€€€€€€€€€€€€€€€€€€€€€€€€€€€€€€¬‘•™¥¹¥Ñ¥½¸(€€€€€€€€€€€€€€€€¤ì(€€€€€€€€€€€ô((€€€€€€€€€€€¥˜€¡¥ÍUÁ‘…Ñ”€˜˜ÕÁ‘…Ñ••™¥¹•¤ì(€€€€€€€€€€€€€€€Ñ¡É½Ü¹•ÜEÕ•Éåá•ÕÑ¥½¹á•ÁÑ¥½¸ (€€€€€€€€€€€€€€€€€€€€€€€€‰=I%8-d…¹¹½Ğ‘•™¥¹”=8UAQµ½É”Ñ¡…¸½¹”è€ˆ(€€€€€€€€€€€€€€€€€€€€€€€€€€€€€€€€¬‘•™¥¹¥Ñ¥½¸(€€€€€€€€€€€€€€€€¤ì(€€€€€€€€€€€ô((€€€€€€€€€€€MÑÉ¥¹œ…Ñ¥½¹Q½­•¸€ôÑ½­•¹Ím¥¹‘•à€¬€Ét¹Ñ½UÁÁ•É…Í”¡1½…±”¹I==P¤ì(€€€€€€€€€€€I•™•É•¹Ñ¥…±Ñ¥½¸…Ñ¥½¸ì(€€€€€€€€€€€¥¹Ğ½¹ÍÕµ•ì((€€€€€€€€€€€Íİ¥Ñ €¡…Ñ¥½¹Q½­•¸¤ì(€€€€€€€€€€€€€€€…Í”€‰Mˆ€´øì(€€€€€€€€€€€€€€€€€€€…Ñ¥½¸€ôI•™•É•¹Ñ¥…±Ñ¥½¸¹Mì(€€€€€€€€€€€€€€€€€€€½¹ÍÕµ•€ô€Ìì(€€€€€€€€€€€€€€€ô(€€€€€€€€€€€€€€€…Í”€‰IMQI%Pˆ€´øì(€€€€€€€€€€€€€€€€€€€…Ñ¥½¸€ôI•™•É•¹Ñ¥…±Ñ¥½¸¹IMQI%Pì(€€€€€€€€€€€€€€€€€€€½¹ÍÕµ•€ô€Ìì(€€€€€€€€€€€€€€€ô(€€€€€€€€€€€€€€€…Í”€‰MPˆ€´øì(€€€€€€€€€€€€€€€€€€€¥˜€¡¥¹‘•à€¬€Ì€øôÑ½­•¹Ì¹±•¹Ñ (€€€€€€€€€€€€€€€€€€€€€€€€€€€ñğ€…Ñ½­•¹Ím¥¹‘•à€¬€Ít¹•ÅÕ…±Í%¹½É•…Í” ‰9U10ˆ¤¤ì(€€€€€€€€€€€€€€€€€€€€€€€Ñ¡É½Ü¥¹Ù…±¥‘I•™•É•¹Ñ¥…±Ñ¥½¹Må¹Ñ…à¡‘•™¥¹¥Ñ¥½¸¤ì(€€€€€€€€€€€€€€€€€€€ô(€€€€€€€€€€€€€€€€€€€…Ñ¥½¸€ôI•™•É•¹Ñ¥…±Ñ¥½¸¹MQ}9U10ì(€€€€€€€€€€€€€€€€€€€½¹ÍÕµ•€ô€Ğì(€€€€€€€€€€€€€€€ô(€€€€€€€€€€€€€€€‘•™…Õ±Ğ€´øÑ¡É½Ü¥¹Ù…±¥‘I•™•É•¹Ñ¥…±Ñ¥½¹Må¹Ñ…à¡‘•™¥¹¥Ñ¥½¸¤ì(€€€€€€€€€€€ô((€€€€€€€€€€€¥˜€¡¥Í•±•Ñ”¤ì(€€€€€€€€€€€€€€€½¹•±•Ñ”€ô…Ñ¥½¸ì(€€€€€€€€€€€€€€€‘•±•Ñ••™¥¹•€ôÑÉÕ”ì(€€€€€€€€€€€ô•±Í”ì(€€€€€€€€€€€€€€€½¹UÁ‘…Ñ”€ô…Ñ¥½¸ì(€€€€€€€€€€€€€€€ÕÁ‘…Ñ••™¥¹•€ôÑÉÕ”ì(€€€€€€€€€€€ô((€€€€€€€€€€€¥¹‘•à€¬ô½¹ÍÕµ•ì(€€€€€€€ô((€€€€€€€É•ÑÕÉ¸¹•ÜI•™•É•¹Ñ¥…±Ñ¥½¹Ì¡½¹•±•Ñ”°½¹UÁ‘…Ñ”¤ì(€€€ô((€€€ÁÉ¥Ù…Ñ”EÕ•Éåá•ÕÑ¥½¹á•ÁÑ¥½¸¥¹Ù…±¥‘I•™•É•¹Ñ¥…±Ñ¥½¹Må¹Ñ…à (€€€€€€€€€€€MÑÉ¥¹œ‘•™¥¹¥Ñ¥½¸(€€€€¤ì(€€€€€€€É•ÑÕÉ¸¹•ÜEÕ•Éåá•ÕÑ¥½¹á•ÁÑ¥½¸ (€€€€€€€€€€€€€€€€‰=I%8-dÉ•™•É•¹Ñ¥…°…Ñ¥½¸µÕÍĞÕÍ”€ˆ(€€€€€€€€€€€€€€€€€€€€€€€€¬€ˆ=81QñUAQMñIMQI%QñMP9U10œÍå¹Ñ…àè€ˆ(€€€€€€€€€€€€€€€€€€€€€€€€¬‘•™¥¹¥Ñ¥½¸(€€€€€€€€¤ì(€€€ô((€€€ÁÉ¥Ù…Ñ”É•½ÉI•™•É•¹Ñ¥…±Ñ¥½¹Ì (€€€€€€€€€€€I•™•É•¹Ñ¥…±Ñ¥½¸½¹•±•Ñ”°(€€€€€€€€€€€I•™•É•¹Ñ¥…±Ñ¥½¸½¹UÁ‘…Ñ”(€€€€¤ì(€€€ô((€€€ÁÉ¥Ù…Ñ”1¥ÍĞñMÑÉ¥¹œøÁ…ÉÍ•½±Õµ¹9…µ•Ì (€€€€€€€€€€€MÑÉ¥¹œ½¹Ñ•¹Ğ°(€€€€€€€€€€€MÑÉ¥¹œ½¹ÍÑÉ…¥¹Ñ9…µ”(€€€€¤ì(€€€€€€€¥˜€¡½¹Ñ•¹Ğ¹¥Í	±…¹¬ ¤¤ì(€€€€€€€€€€€Ñ¡É½Ü¹•ÜEÕ•Éåá•ÕÑ¥½¹á•ÁÑ¥½¸ (€€€€€€€€€€€€€€€€€€€½¹ÍÑÉ…¥¹Ñ9…µ”€¬€ˆ½¹ÍÑÉ…¥¹ĞµÕÍĞ½¹Ñ…¥¸…Ğ±•…ÍĞ½¹”½±Õµ¸¸ˆ(€€€€€€€€€€€€¤ì(€€€€€€€ô((€€€€€€€1¥ÍĞñMÑÉ¥¹œø½±Õµ¹Ì€ô¹•ÜÉÉ…å1¥ÍĞğø ¤ì((€€€€€€€™½È€¡MÑÉ¥¹œÁ…ÉĞ€è½¹Ñ•¹Ğ¹ÍÁ±¥Ğ ˆ°ˆ°€´Ä¤¤ì(€€€€€€€€€€€MÑÉ¥¹œ½±Õµ¹9…µ”€ôÁ…ÉĞ¹ÑÉ¥´ ¤ì((€€€€€€€€€€€¥˜€¡½±Õµ¹9…µ”¹¥Í	±…¹¬ ¤¤ì(€€€€€€€€€€€€€€€Ñ¡É½Ü¹•ÜEÕ•Éåá•ÕÑ¥½¹á•ÁÑ¥½¸ (€€€€€€€€€€€€€€€€€€€€€€€€‰%¹Ù…±¥•µÁÑä½±Õµ¸¥¸€ˆ(€€€€€€€€€€€€€€€€€€€€€€€€€€€€€€€€¬½¹ÍÑÉ…¥¹Ñ9…µ”(€€€€€€€€€€€€€€€€€€€€€€€€€€€€€€€€¬€ˆ½¹ÍÑÉ…¥¹Ğ¸ˆ(€€€€€€€€€€€€€€€€¤ì(€€€€€€€€€€€ô((€€€€€€€€€€€½±Õµ¹Ì¹…‘¡½±Õµ¹9…µ”¤ì(€€€€€€€ô((€€€€€€€É•ÑÕÉ¸1¥ÍĞ¹½Áå=˜¡½±Õµ¹Ì¤ì(€€€ô((€€€ÁÉ¥Ù…Ñ”1¥ÍĞñMÑÉ¥¹œøÁ…ÉÍ•½¹ÍÑÉ…¥¹Ñ½±Õµ¹1¥ÍĞ (€€€€€€€€€€€MÑÉ¥¹œ‘•™¥¹¥Ñ¥½¸°(€€€€€€€€€€€MÑÉ¥¹œ­•åİ½É(€€€€¤ì(€€€€€€€MÑÉ¥¹œÉ•µ…¥¹¥¹œ€ô‘•™¥¹¥Ñ¥½¸¹ÍÕ‰ÍÑÉ¥¹œ (€€€€€€€€€€€€€€€­•åİ½É¹±•¹Ñ  ¤(€€€€€€€€¤¹ÑÉ¥´ ¤ì((€€€€€€€¥˜€ …É•µ…¥¹¥¹œ¹ÍÑ…ÉÑÍ]¥Ñ  ˆ ˆ¤ñğ€…É•µ…¥¹¥¹œ¹•¹‘Í]¥Ñ  ˆ¤ˆ¤¤ì(€€€€€€€€€€€Ñ¡É½Ü¹•ÜEÕ•Éåá•ÕÑ¥½¹á•ÁÑ¥½¸ (€€€€€€€€€€€€€€€€€€€­•åİ½É€¬€ˆ½¹ÍÑÉ…¥¹ĞµÕÍĞÕÍ”€œ¡½±Õµ¸°€¸¸¸¤œÍå¹Ñ…àè€ˆ(€€€€€€€€€€€€€€€€€€€€€€€€€€€€¬‘•™¥¹¥Ñ¥½¸(€€€€€€€€€€€€¤ì(€€€€€€€ô((€€€€€€€MÑÉ¥¹œ½¹Ñ•¹Ğ€ôÉ•µ…¥¹¥¹œ¹ÍÕ‰ÍÑÉ¥¹œ (€€€€€€€€€€€€€€€€Ä°(€€€€€€€€€€€€€€€É•µ…¥¹¥¹œ¹±•¹Ñ  ¤€´€Ä(€€€€€€€€¤¹ÑÉ¥´ ¤ì((€€€€€€€¥˜€¡½¹Ñ•¹Ğ¹¥Í	±…¹¬ ¤¤ì(€€€€€€€€€€€Ñ¡É½Ü¹•ÜEÕ•Éåá•ÕÑ¥½¹á•ÁÑ¥½¸ (€€€€€€€€€€€€€€€€€€€­•åİ½É€¬€ˆ½¹ÍÑÉ…¥¹ĞµÕÍĞ½¹Ñ…¥¸…Ğ±•…ÍĞ½¹”½±Õµ¸¸ˆ(€€€€€€€€€€€€¤ì(€€€€€€€ô((€€€€€€€É•ÑÕÉ¸Á…ÉÍ•½±Õµ¹9…µ•Ì (€€€€€€€€€€€€€€€½¹Ñ•¹Ğ°(€€€€€€€€€€€€€€€­•åİ½É(€€€€€€€€¤ì(€€€ô((€€€ÁÉ¥Ù…Ñ”…Ñ…QåÁ”Á…ÉÍ•…Ñ…QåÁ”¡MÑÉ¥¹œÙ…±Õ”¤ì(€€€€€€€É•ÑÕÉ¸Á…ÉÍ•½±Õµ¹QåÁ”¡Ù…±Õ”¤¹‘…Ñ…QåÁ” ¤ì(€€€ô((€€€ÁÉ¥Ù…Ñ”½±Õµ¹QåÁ••™¥¹¥Ñ¥½¸Á…ÉÍ•½±Õµ¹QåÁ”¡MÑÉ¥¹œÙ…±Õ”¤ì(€€€€€€€ÑÉäì(€€€€€€€€€€€É•ÑÕÉ¸½±Õµ¹QåÁ••™¥¹¥Ñ¥½¸¹Á…ÉÍ”¡Ù…±Õ”¤ì(€€€€€€€ô…Ñ €¡IÕ¹Ñ¥µ•á•ÁÑ¥½¸•á•ÁÑ¥½¸¤ì(€€€€€€€€€€€Ñ¡É½Ü¹•ÜEÕ•Éåá•ÕÑ¥½¹á•ÁÑ¥½¸ (€€€€€€€€€€€€€€€€€€€€‰U¹ÍÕÁÁ½ÉÑ•‘…Ñ„ÑåÁ”è€ˆ€¬Ù…±Õ”°(€€€€€€€€€€€€€€€€€€€•á•ÁÑ¥½¸(€€€€€€€€€€€€¤ì(€€€€€€€ô(€€€ô((€€€ÁÉ¥Ù…Ñ”MÑÉ¥¹œ•áÑÉ…ÑY…±Õ•™Ñ•É-•åİ½É (€€€€€€€€€€€MÑÉ¥¹œÍÅ°°(€€€€€€€€€€€MÑÉ¥¹œ­•åİ½É(€€€€¤ì(€€€€€€€MÑÉ¥¹œÙ…±Õ”€ôÍÅ°¹ÍÕ‰ÍÑÉ¥¹œ¡­•åİ½É¹±•¹Ñ  ¤¤¹ÑÉ¥´ ¤ì((€€€€€€€¥˜€¡Ù…±Õ”¹¥Í	±…¹¬ ¤¤ì(€€€€€€€€€€€Ñ¡É½Ü¹•ÜEÕ•Éåá•ÕÑ¥½¹á•ÁÑ¥½¸ (€€€€€€€€€€€€€€€€€€€­•åİ½É€¬€ˆÍÑ…Ñ•µ•¹ĞÉ•ÅÕ¥É•Ì„¹…µ”¸ˆ(€€€€€€€€€€€€¤ì(€€€€€€€ô((€€€€€€€¥˜€¡Ù…±Õ”¹½¹Ñ…¥¹Ì ˆ€ˆ¤¤ì(€€€€€€€€€€€Ñ¡É½Ü¹•ÜEÕ•Éåá•ÕÑ¥½¹á•ÁÑ¥½¸ (€€€€€€€€€€€€€€€€€€€€‰%¹Ù…±¥Ù…±Õ”…™Ñ•È€ˆ(€€€€€€€€€€€€€€€€€€€€€€€€€€€€¬­•åİ½É(€€€€€€€€€€€€€€€€€€€€€€€€€€€€¬€ˆè€ˆ(€€€€€€€€€€€€€€€€€€€€€€€€€€€€¬Ù…±Õ”(€€€€€€€€€€€€¤ì(€€€€€€€ô((€€€€€€€É•ÑÕÉ¸Ù…±Õ”ì(€€€ô((€€€ÁÉ¥Ù…Ñ”É•½ÉA…ÉÍ•‘Q…‰±••™¥¹¥Ñ¥½¸ (€€€€€€€€€€€1¥ÍĞñ½±Õµ¸ø½±Õµ¹Ì°(€€€€€€€€€€€1¥ÍĞñ½¹ÍÑÉ…¥¹Ğø½¹ÍÑÉ…¥¹ÑÌ(€€€€¤ì(€€€ô)ô(