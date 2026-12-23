package com.yekdb.cli.integration;

import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import com.yekdb.query.executor.QueryExecutor;
import com.yekdb.query.executor.QueryExecutionException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class StructuredOperatorsTest {
    @TempDir Path root;
    private QueryExecutor db;

    private QueryExecutor open() {
        var manager = new DatabaseManager(root);
        return new QueryExecutor(manager, new StorageQueryDataSource(manager));
    }

    @BeforeEach void setup() {
        db = open();
        db.execute("CREATE DATABASE ops");
        db.execute("USE DATABASE ops");
        db.execute("CREATE TABLE sample (id INT, doc JSON, tags INT[], grid INT[][])");
        db.execute("""
            INSERT INTO sample (id,doc,tags,grid) VALUES
            (1,'{"a":{"name":"Ada","nums":[1,2]},"x":null}','{1,2,3}','{{1,2},{3,4}}')
            """);
    }

    @AfterEach void close() { db.close(); }

    @Test void fieldsAndMissingKeys() {
        var row = db.execute("SELECT doc->'a'->>'name' AS label, doc->'x' AS value1, doc->>'missing' AS value2 FROM sample").getRows().get(0);
        assertEquals("Ada", row.getValue(0));
        assertEquals("null", row.getValue(1));
        assertNull(row.getValue(2));
        assertEquals(1, count("doc->'a'->>'name' = 'Ada'"));
        assertEquals(1, count("doc->'a'->'nums'->>1 = '2'"));
    }

    @Test void containmentAndExistence() {
        assertEquals(1, count("doc @> '{\"a\":{\"nums\":[2.0]}}'"));
        assertEquals(0, count("doc @> '{\"a\":{\"name\":\"Bob\"}}'"));
        assertEquals(1, count("doc ? 'x'"));
        assertEquals(0, count("doc ? 'missing'"));
    }

    @Test void arrayPredicates() {
        assertEquals(1, count("tags @> '{2,1}' AND tags && '{3,7}'"));
        assertEquals(0, count("tags && '{4,5}'"));
        assertEquals(1, count("tags <@ '{1,2,3,4}'"));
        assertEquals(0, count("tags @> '{NULL}'"));
        assertEquals(1, count("tags @> '{}'"));
    }

    @Test void matrixRecovery() {
        db.close();
        db = open();
        db.execute("USE DATABASE ops");
        assertEquals(1, count("grid && '{4}'"));
        assertThrows(QueryExecutionException.class, () -> db.execute("UPDATE sample SET grid = '{{1},{2,3}}' WHERE id = 1"));
    }

    private int count(String clause) {
        return db.execute("SELECT id FROM sample WHERE " + clause).getRowCount();
    }
}
