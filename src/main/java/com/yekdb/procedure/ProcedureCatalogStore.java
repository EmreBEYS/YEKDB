package com.yekdb.procedure;

import com.yekdb.database.exception.DatabaseOperationException;
import com.yekdb.storage.table.ColumnTypeDefinition;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Procedure katalogunu veritabanı dizininde kalıcı ve atomik olarak saklar.
 */
public final class ProcedureCatalogStore {

    public static final String FILE_NAME = "procedures.catalog";

    private static final String MAGIC = "YEKDB PROCEDURE CATALOG";
    private static final int FORMAT_VERSION = 2;
    private static final int MAX_ENTRY_COUNT = 100_000;

    private ProcedureCatalogStore() {
    }

    public static ProcedureCatalog load(Path databasePath) {
        Path catalogFile = catalogFile(databasePath);
        ProcedureCatalog catalog = new ProcedureCatalog();

        if (!Files.exists(catalogFile)) {
            return catalog;
        }

        try (DataInputStream input = new DataInputStream(
                new BufferedInputStream(Files.newInputStream(catalogFile)))) {
            String magic = input.readUTF();
            int formatVersion = input.readInt();
            int entryCount = input.readInt();

            if (!MAGIC.equals(magic)) {
                throw invalid(catalogFile, "invalid header", null);
            }
            if (formatVersion < 1 || formatVersion > FORMAT_VERSION) {
                throw invalid(catalogFile,
                        "unsupported format version: " + formatVersion, null);
            }
            if (entryCount < 0 || entryCount > MAX_ENTRY_COUNT) {
                throw invalid(catalogFile,
                        "invalid entry count: " + entryCount, null);
            }

            for (int index = 0; index < entryCount; index++) {
                ProcedureDefinition definition = readDefinition(input, formatVersion);
                ProcedureMetadata metadata = readMetadata(input, definition);
                catalog.registerProcedure(definition, metadata);
            }

            if (input.read() != -1) {
                throw invalid(catalogFile, "unexpected trailing data", null);
            }
            return catalog;

        } catch (DatabaseOperationException exception) {
            throw exception;
        } catch (IOException | IllegalArgumentException | DateTimeParseException exception) {
            throw invalid(catalogFile, "catalog is corrupt", exception);
        }
    }

    public static void save(Path databasePath, ProcedureCatalog catalog) {
        Objects.requireNonNull(catalog, "Procedure catalog cannot be null.");
        Path catalogFile = catalogFile(databasePath);
        Path temporaryFile = catalogFile.resolveSibling(FILE_NAME + ".tmp");

        try {
            Files.createDirectories(catalogFile.getParent());
            try (DataOutputStream output = new DataOutputStream(
                    new BufferedOutputStream(Files.newOutputStream(temporaryFile)))) {
                output.writeUTF(MAGIC);
                output.writeInt(FORMAT_VERSION);
                output.writeInt(catalog.size());

                for (ProcedureDefinition definition : catalog.listProcedures()) {
                    writeDefinition(output, definition);
                    writeMetadata(output,
                            catalog.getMetadata(definition.getProcedureName()));
                }
            }

            try {
                Files.move(temporaryFile, catalogFile,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporaryFile, catalogFile,
                        StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException exception) {
            try {
                Files.deleteIfExists(temporaryFile);
            } catch (IOException ignored) {
                // Asıl kalıcılık hatası korunur.
            }
            throw new DatabaseOperationException(
                    "Failed to persist procedure catalog: " + catalogFile,
                    exception);
        }
    }

    private static void writeDefinition(
            DataOutputStream output,
            ProcedureDefinition definition
    ) throws IOException {
        output.writeUTF(definition.getProcedureName());
        output.writeInt(definition.getParameterCount());
        for (ProcedureParameter parameter : definition.getParameters()) {
            output.writeUTF(parameter.getMode().name());
            output.writeUTF(parameter.getName());
            output.writeUTF(parameter.getTypeDefinition().declaration());
        }
        output.writeUTF(definition.getBody());
    }

    private static ProcedureDefinition readDefinition(
            DataInputStream input, int formatVersion
    ) throws IOException {
        String name = input.readUTF();
        int parameterCount = input.readInt();
        if (parameterCount < 0 || parameterCount > MAX_ENTRY_COUNT) {
            throw new IOException("Invalid procedure parameter count: " + parameterCount);
        }

        List<ProcedureParameter> parameters = new ArrayList<>(parameterCount);
        for (int index = 0; index < parameterCount; index++) {
            ProcedureParameter.Mode mode = formatVersion == 1 ? ProcedureParameter.Mode.IN
                    : ProcedureParameter.Mode.valueOf(input.readUTF());
            parameters.add(new ProcedureParameter(
                    input.readUTF(),
                    ColumnTypeDefinition.parse(input.readUTF()), mode));
        }
        return new ProcedureDefinition(name, parameters, input.readUTF());
    }

    private static void writeMetadata(
            DataOutputStream output,
            ProcedureMetadata metadata
    ) throws IOException {
        output.writeUTF(metadata.getProcedureName());
        output.writeInt(metadata.getParameterCount());
        output.writeUTF(metadata.getCreatedAt().toString());
        output.writeInt(metadata.getVersion());
    }

    private static ProcedureMetadata readMetadata(
            DataInputStream input,
            ProcedureDefinition definition
    ) throws IOException {
        ProcedureMetadata metadata = new ProcedureMetadata(
                input.readUTF(),
                input.readInt(),
                LocalDateTime.parse(input.readUTF()),
                input.readInt());

        if (!definition.getProcedureName().equals(metadata.getProcedureName())
                || definition.getParameterCount() != metadata.getParameterCount()) {
            throw new IOException("Procedure definition and metadata do not match.");
        }
        return metadata;
    }

    private static Path catalogFile(Path databasePath) {
        return Objects.requireNonNull(
                databasePath,
                "Database path cannot be null.")
                .normalize()
                .resolve(FILE_NAME);
    }

    private static DatabaseOperationException invalid(
            Path file,
            String detail,
            Throwable cause
    ) {
        String message = "Invalid procedure catalog (" + detail + "): " + file;
        return cause == null
                ? new DatabaseOperationException(message)
                : new DatabaseOperationException(message, cause);
    }
}
