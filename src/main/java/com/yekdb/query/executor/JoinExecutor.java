package com.yekdb.query.executor;

import com.yekdb.query.evaluator.ExpressionEvaluator;
import com.yekdb.query.expression.ColumnExpression;
import com.yekdb.query.expression.ComparisonExpression;
import com.yekdb.query.expression.ComparisonOperator;
import com.yekdb.query.optimizer.JoinAlgorithm;
import com.yekdb.query.statement.JoinClause;
import com.yekdb.query.statement.JoinType;
import com.yekdb.query.statement.TableReference;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * YEKDB JOIN işlemlerinin temel executor sınıfıdır.
 *
 * Sprint 00-15:
 *
 * - INNER JOIN
 * - Nested Loop Join
 * - Table alias desteği
 * - Qualified column üretimi
 * - ON condition evaluation
 *
 * Sprint 00-16:
 *
 * - LEFT JOIN
 * - RIGHT JOIN
 * - FULL JOIN
 * - Eşleşmeyen satırlarda NULL üretimi
 * - Multiple JOIN için qualified kolon koruması
 *
 * Örnek:
 *
 * employee e
 * INNER JOIN department d
 * ON e.department_id = d.id
 */
public final class JoinExecutor {

    private final ExpressionEvaluator expressionEvaluator;
    private final JoinRowAssembler rowAssembler;

    public JoinExecutor() {
        this(new ExpressionEvaluator());
    }

    public JoinExecutor(
            ExpressionEvaluator expressionEvaluator
    ) {

        this.expressionEvaluator =
                Objects.requireNonNull(
                        expressionEvaluator,
                        "ExpressionEvaluator null olamaz."
                );

        this.rowAssembler = new JoinRowAssembler();
    }

    // --------------------------------------------------
    // PUBLIC API
    // --------------------------------------------------

    /**
     * Tek bir JOIN clause çalıştırır.
     *
     * @param leftTable  sol tablo referansı
     * @param leftRows   sol tablo satırları
     * @param joinClause JOIN bilgisi
     * @param rightRows  sağ tablo satırları
     * @return JOIN sonucu
     */
    public List<Map<String, Object>> execute(
            TableReference leftTable,
            List<Map<String, Object>> leftRows,
            JoinClause joinClause,
            List<Map<String, Object>> rightRows
    ) {

        Objects.requireNonNull(
                leftTable,
                "Sol tablo null olamaz."
        );

        Objects.requireNonNull(
                leftRows,
                "Sol tablo satırları null olamaz."
        );

        Objects.requireNonNull(
                joinClause,
                "JOIN bilgisi null olamaz."
        );

        Objects.requireNonNull(
                rightRows,
                "Sağ tablo satırları null olamaz."
        );

        return switch (joinClause.getJoinType()) {

            case INNER ->
                    executeInnerJoin(
                            leftTable,
                            leftRows,
                            joinClause,
                            rightRows
                    );

            case LEFT ->
                    executeLeftJoin(
                            leftTable,
                            leftRows,
                            joinClause,
                            rightRows
                    );

            case RIGHT ->
                    executeRightJoin(
                            leftTable,
                            leftRows,
                            joinClause,
                            rightRows
                    );

            case FULL ->
                    executeFullJoin(
                            leftTable,
                            leftRows,
                            joinClause,
                            rightRows
                    );
        };
    }

    /** Executes a planner-selected physical JOIN algorithm. */
    public List<Map<String, Object>> execute(
            TableReference leftTable,
            List<Map<String, Object>> leftRows,
            JoinClause joinClause,
            List<Map<String, Object>> rightRows,
            JoinAlgorithm algorithm
    ) {
        Objects.requireNonNull(algorithm, "JOIN algorithm cannot be null.");
        if (algorithm == JoinAlgorithm.NESTED_LOOP) {
            return execute(leftTable, leftRows, joinClause, rightRows);
        }
        if (!(joinClause.getCondition() instanceof ComparisonExpression comparison)
                || !comparison.isColumnToColumnComparison()
                || comparison.operator() != ComparisonOperator.EQUALS) {
            return execute(leftTable, leftRows, joinClause, rightRows);
        }
        JoinKeys keys = resolveJoinKeys(joinClause, comparison);
        if (keys == null) {
            return execute(leftTable, leftRows, joinClause, rightRows);
        }
        return executeLookupJoin(leftTable, leftRows, joinClause, rightRows, keys);
    }

    /**
     * HASH_JOIN builds this lookup explicitly. INDEX_NESTED_LOOP reaches the
     * same probe contract after the planner has proved an eligible catalog
     * index; keeping row materialization here preserves the existing executor API.
     */
    private List<Map<String, Object>> executeLookupJoin(
            TableReference leftTable,
            List<Map<String, Object>> leftRows,
            JoinClause joinClause,
            List<Map<String, Object>> rightRows,
            JoinKeys keys
    ) {
        TableReference rightTable = rowAssembler.createRightTableReference(joinClause);
        Map<Object, List<IndexedRow>> lookup = new LinkedHashMap<>();
        for (int index = 0; index < rightRows.size(); index++) {
            Map<String, Object> rightRow = rightRows.get(index);
            Object key = readColumn(rightRow, keys.rightColumn());
            if (key != null) {
                lookup.computeIfAbsent(key, ignored -> new ArrayList<>())
                        .add(new IndexedRow(index, rightRow));
            }
        }

        List<Map<String, Object>> result = new ArrayList<>();
        Set<Integer> matchedRightRows = new HashSet<>();
        for (Map<String, Object> leftRow : leftRows) {
            Object key = readColumn(leftRow, keys.leftColumn());
            List<IndexedRow> candidates = key == null
                    ? List.of() : lookup.getOrDefault(key, List.of());
            boolean matched = false;
            for (IndexedRow candidate : candidates) {
                Map<String, Object> joined = rowAssembler.mergeRows(
                        leftTable, leftRow, rightTable, candidate.row());
                if (expressionEvaluator.evaluate(joinClause.getCondition(), joined)) {
                    result.add(joined);
                    matched = true;
                    matchedRightRows.add(candidate.index());
                }
            }
            if (!matched && (joinClause.getJoinType() == JoinType.LEFT
                    || joinClause.getJoinType() == JoinType.FULL)) {
                result.add(rowAssembler.createLeftUnmatchedRow(
                        leftTable, leftRow, rightTable, rightRows));
            }
        }

        if (joinClause.getJoinType() == JoinType.RIGHT
                || joinClause.getJoinType() == JoinType.FULL) {
            for (int index = 0; index < rightRows.size(); index++) {
                if (!matchedRightRows.contains(index)) {
                    result.add(rowAssembler.createRightUnmatchedRow(
                            leftTable, leftRows, rightTable, rightRows.get(index)));
                }
            }
        }
        return result;
    }

    private JoinKeys resolveJoinKeys(JoinClause joinClause, ComparisonExpression comparison) {
        TableReference rightTable = rowAssembler.createRightTableReference(joinClause);
        String rightQualifier = normalize(rightTable.hasAlias()
                ? rightTable.getAlias() : rightTable.getTableName());
        ColumnExpression left = comparison.getLeftColumnExpression();
        ColumnExpression right = comparison.getRightColumnExpression();
        if (rightQualifier.equals(normalize(right.getQualifier()))) {
            return new JoinKeys(left, right);
        }
        if (rightQualifier.equals(normalize(left.getQualifier()))) {
            return new JoinKeys(right, left);
        }
        return null;
    }

    private Object readColumn(Map<String, Object> row, ColumnExpression column) {
        Object exact = row.get(column.getQualifiedName());
        if (exact != null || row.containsKey(column.getQualifiedName())) {
            return exact;
        }
        exact = row.get(column.getColumnName());
        if (exact != null || row.containsKey(column.getColumnName())) {
            return exact;
        }
        String qualified = normalize(column.getQualifiedName());
        String unqualified = normalize(column.getColumnName());
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            String key = normalize(entry.getKey());
            if (key.equals(qualified) || key.equals(unqualified)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private record JoinKeys(ColumnExpression leftColumn, ColumnExpression rightColumn) {
    }

    private record IndexedRow(int index, Map<String, Object> row) {
    }

    // --------------------------------------------------
    // INNER JOIN
    // --------------------------------------------------

    /**
     * Nested Loop INNER JOIN uygular.
     *
     * Yalnızca ON koşulunu sağlayan satırlar
     * JOIN sonucuna eklenir.
     */
    private List<Map<String, Object>> executeInnerJoin(
            TableReference leftTable,
            List<Map<String, Object>> leftRows,
            JoinClause joinClause,
            List<Map<String, Object>> rightRows
    ) {

        List<Map<String, Object>> result =
                new ArrayList<>();

        TableReference rightTable =
                rowAssembler.createRightTableReference(
                        joinClause
                );

        for (Map<String, Object> leftRow
                : leftRows) {

            for (Map<String, Object> rightRow
                    : rightRows) {

                Map<String, Object> joinedRow =
                        rowAssembler.mergeRows(
                                leftTable,
                                leftRow,
                                rightTable,
                                rightRow
                        );

                boolean matches =
                        expressionEvaluator.evaluate(
                                joinClause.getCondition(),
                                joinedRow
                        );

                if (matches) {
                    result.add(joinedRow);
                }
            }
        }

        return result;
    }

    // --------------------------------------------------
    // LEFT JOIN
    // --------------------------------------------------

    /**
     * Nested Loop LEFT JOIN uygular.
     *
     * Sol tablodaki bütün satırlar korunur.
     *
     * Eğer sağ tabloda ON koşulunu sağlayan bir satır
     * bulunursa eşleşen JOIN sonucu eklenir.
     *
     * Eğer hiçbir sağ satır eşleşmezse sol satır korunur
     * ve sağ tablo kolonları NULL değerlerle oluşturulur.
     */
    private List<Map<String, Object>> executeLeftJoin(
            TableReference leftTable,
            List<Map<String, Object>> leftRows,
            JoinClause joinClause,
            List<Map<String, Object>> rightRows
    ) {

        List<Map<String, Object>> result =
                new ArrayList<>();

        TableReference rightTable =
                rowAssembler.createRightTableReference(
                        joinClause
                );

        for (Map<String, Object> leftRow
                : leftRows) {

            /*
             * Mevcut sol satırın sağ tabloda en az
             * bir eşleşme bulup bulmadığını tutar.
             */
            boolean matched = false;

            for (Map<String, Object> rightRow
                    : rightRows) {

                Map<String, Object> joinedRow =
                        rowAssembler.mergeRows(
                                leftTable,
                                leftRow,
                                rightTable,
                                rightRow
                        );

                boolean matches =
                        expressionEvaluator.evaluate(
                                joinClause.getCondition(),
                                joinedRow
                        );

                if (matches) {

                    result.add(joinedRow);

                    matched = true;
                }
            }

            /*
             * Sağ tarafta hiçbir eşleşme bulunamadıysa
             * LEFT JOIN gereği sol satır korunur.
             */
            if (!matched) {

                Map<String, Object> joinedRow =
                        rowAssembler.createLeftUnmatchedRow(
                                leftTable,
                                leftRow,
                                rightTable,
                                rightRows
                        );

                result.add(joinedRow);
            }
        }

        return result;
    }

    // --------------------------------------------------
    // RIGHT JOIN
    // --------------------------------------------------

    /**
     * Nested Loop RIGHT JOIN uygular.
     *
     * Sağ tablodaki bütün satırlar korunur.
     *
     * Eğer sol tabloda ON koşulunu sağlayan bir satır
     * bulunursa eşleşen JOIN sonucu eklenir.
     *
     * Eğer hiçbir sol satır eşleşmezse sağ satır korunur
     * ve sol tablo kolonları NULL değerlerle oluşturulur.
     */
    private List<Map<String, Object>> executeRightJoin(
            TableReference leftTable,
            List<Map<String, Object>> leftRows,
            JoinClause joinClause,
            List<Map<String, Object>> rightRows
    ) {

        List<Map<String, Object>> result =
                new ArrayList<>();

        TableReference rightTable =
                rowAssembler.createRightTableReference(
                        joinClause
                );

        /*
         * RIGHT JOIN'de dış döngü sağ tablo üzerinden
         * ilerler.
         *
         * Böylece sağ taraftaki bütün satırların
         * korunması garanti edilir.
         */
        for (Map<String, Object> rightRow
                : rightRows) {

            boolean matched = false;

            for (Map<String, Object> leftRow
                    : leftRows) {

                Map<String, Object> joinedRow =
                        rowAssembler.mergeRows(
                                leftTable,
                                leftRow,
                                rightTable,
                                rightRow
                        );

                boolean matches =
                        expressionEvaluator.evaluate(
                                joinClause.getCondition(),
                                joinedRow
                        );

                if (matches) {

                    result.add(joinedRow);

                    matched = true;
                }
            }

            /*
             * Sol tarafta hiçbir eşleşme bulunamadıysa
             * RIGHT JOIN gereği sağ satır korunur.
             */
            if (!matched) {

                Map<String, Object> joinedRow =
                        rowAssembler.createRightUnmatchedRow(
                                leftTable,
                                leftRows,
                                rightTable,
                                rightRow
                        );

                result.add(joinedRow);
            }
        }

        return result;
    }

    // --------------------------------------------------
    // FULL JOIN
    // --------------------------------------------------

    /**
     * Nested Loop FULL JOIN uygular.
     *
     * Her iki tablodaki bütün satırlar korunur.
     *
     * Eşleşen satırlar normal şekilde birleştirilir.
     *
     * Sol tarafta eşleşmeyen satırlar için
     * sağ tablo kolonları NULL olur.
     *
     * Sağ tarafta eşleşmeyen satırlar için
     * sol tablo kolonları NULL olur.
     */
    private List<Map<String, Object>> executeFullJoin(
            TableReference leftTable,
            List<Map<String, Object>> leftRows,
            JoinClause joinClause,
            List<Map<String, Object>> rightRows
    ) {

        List<Map<String, Object>> result =
                new ArrayList<>();

        TableReference rightTable =
                rowAssembler.createRightTableReference(
                        joinClause
                );

        /*
         * Sağ tablodaki hangi satırların eşleştiğini
         * indeks bazında takip eder.
         *
         * Bu yapı eşleşmiş sağ satırların işlem sonunda
         * tekrar eklenmesini engeller.
         */
        boolean[] rightMatched =
                new boolean[rightRows.size()];

        for (Map<String, Object> leftRow
                : leftRows) {

            boolean leftMatched = false;

            for (int rightIndex = 0;
                 rightIndex < rightRows.size();
                 rightIndex++) {

                Map<String, Object> rightRow =
                        rightRows.get(rightIndex);

                Map<String, Object> joinedRow =
                        rowAssembler.mergeRows(
                                leftTable,
                                leftRow,
                                rightTable,
                                rightRow
                        );

                boolean matches =
                        expressionEvaluator.evaluate(
                                joinClause.getCondition(),
                                joinedRow
                        );

                if (matches) {

                    result.add(joinedRow);

                    leftMatched = true;
                    rightMatched[rightIndex] = true;
                }
            }

            /*
             * Mevcut sol satır hiçbir sağ satırla
             * eşleşmediyse FULL JOIN gereği korunur.
             */
            if (!leftMatched) {

                Map<String, Object> joinedRow =
                        rowAssembler.createLeftUnmatchedRow(
                                leftTable,
                                leftRow,
                                rightTable,
                                rightRows
                        );

                result.add(joinedRow);
            }
        }

        /*
         * Sol taraf tamamlandıktan sonra hiçbir sol
         * satırla eşleşmemiş sağ satırlar eklenir.
         */
        for (int rightIndex = 0;
             rightIndex < rightRows.size();
             rightIndex++) {

            if (!rightMatched[rightIndex]) {

                Map<String, Object> joinedRow =
                        rowAssembler.createRightUnmatchedRow(
                                leftTable,
                                leftRows,
                                rightTable,
                                rightRows.get(rightIndex)
                        );

                result.add(joinedRow);
            }
        }

        return result;
    }

    // --------------------------------------------------
    // EŞLEŞMEYEN SATIRLAR
    // --------------------------------------------------

    /**
     * LEFT JOIN veya FULL JOIN sırasında sağ tarafta
     * eşleşme bulunmayan bir sol satır oluşturur.
     *
     * Sol tablo değerleri korunur.
     * Sağ tablo kolonları NULL olarak eklenir.
     */


    /**
     * RIGHT JOIN veya FULL JOIN sırasında sol tarafta
     * eşleşme bulunmayan bir sağ satır oluşturur.
     *
     * Sağ tablo değerleri korunur.
     * Sol tablo kolonları NULL olarak eklenir.
     */


    // --------------------------------------------------
    // ROW MERGE
    // --------------------------------------------------

    /**
     * Sol ve sağ satırı JOIN evaluator tarafından
     * kullanılabilecek qualified kolon isimleriyle
     * birleştirir.
     *
     * Örnek:
     *
     * employee e:
     *
     * id = 1
     * name = Yunus
     * department_id = 10
     *
     * department d:
     *
     * id = 10
     * name = IT
     *
     * Sonuç:
     *
     * employee.id = 1
     * e.id = 1
     *
     * employee.name = Yunus
     * e.name = Yunus
     *
     * department.id = 10
     * d.id = 10
     */


    // --------------------------------------------------
    // QUALIFIED COLUMNS
    // --------------------------------------------------

    /**
     * Bir satırdaki kolonları JOIN sonucuna ekler.
     *
     * Normal fiziksel tablo satırlarında:
     *
     * table.column
     *
     * ve alias varsa:
     *
     * alias.column
     *
     * biçiminde qualified kolonlar oluşturulur.
     *
     * Eğer kaynak satır daha önceki bir JOIN işleminden
     * geliyorsa ve kolon zaten qualified ise mevcut
     * kolon adı aynen korunur.
     */


    /**
     * Kaynak satır zaten qualified key içeriyorsa
     * gerçek kolon adını ayırır.
     *
     * Örnek:
     *
     * e.id
     *
     * ->
     *
     * id
     */


    /**
     * Kolon adının qualified olup olmadığını kontrol eder.
     *
     * Örnek:
     *
     * e.id             -> true
     * employee.id      -> true
     * d.company_id     -> true
     *
     * id               -> false
     * name             -> false
     */


    // --------------------------------------------------
    // RIGHT TABLE
    // --------------------------------------------------

    /**
     * JoinClause bilgisinden sağ tablo referansı üretir.
     */

}
