package com.yekdb.procedure;

import com.yekdb.database.exception.DatabaseOperationException;
import com.yekdb.storage.table.ColumnTypeDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProcedureCatalogStoreTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void shouldRoundTripDefinitionAndMetadata() {
        ProcedureCatalog catalog = new ProcedureCatalog();
        LocalDateTime createdAt = LocalDateTime.of(2026, 12, 17, 10, 15);
        ProcedureDefinition definition = new ProcedureDefinition(
                "create_user",
                List.of(new ProcedureParameter(
                        "user_name",
                        ColumnTypeDefinition.parse("VARCHAR(80)"))),
                "INSERT INTO users (name) VALUES (:user_name);\nSELECT * FROM users");
        catalog.registerProcedure(
                definition,
                new ProcedureMetadata("create_user", 1, createdAt, 3));

        ProcedureCatalogStore.save(temporaryDirectory, catalog);
        ProcedureCatalog recovered = ProcedureCatalogStore.load(temporaryDirectory);

        assertEquals(definition, recovered.getProcedure("create_user"));
        assertEquals(createdAt, recovered.getMetadata("create_user").getCreatedAt());
        assertEquals(3, recovered.getMetadata("create_user").getVersion());
    }

    @Test
    void loadsVersionOneParametersAsInputs() throws Exception {
        Path file = temporaryDirectory.resolve(ProcedureCatalogStore.FILE_NAME);
        try (var out = new java.io.DataOutputStream(Files.newOutputStream(file))) {
            out.writeUTF("YEKDB PROCEDURE CATALOG");
            out.writeInt(1);
            out.writeInt(1);
            out.writeUTF("lookup");
            out.writeInt(1);
            out.writeUTF("id");
            out.writeUTF("INT");
            out.writeUTF("SELECT * FROM users WHERE id = :id");
            out.writeUTF("lookup");
            out.writeInt(1);
            out.writeUTF("2026-12-17T10:15");
            out.writeInt(1);
        }
        var catalog = ProcedureCatalogStore.load(temporaryDirectory);
        assertEquals(ProcedureParameter.Mode.IN,
                catalog.getProcedure("lookup").getParameters().getFirst().getMode());
    }

    @Test
    void shouldRejectCorruptCatalog() throws Exception {
        Files.writeString(
                temporaryDirectory.resolve(ProcedureCatalogStore.FILE_NAME),
                "not-a-yekdb-catalog");

        assertThrows(
                DatabaseOperationException.class,
                () -> ProcedureCatalogStore.load(temporaryDirectory));
    }
}
