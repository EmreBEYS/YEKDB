package com.yekdb.server;

import com.yekdb.query.executor.ExecuteResult;
import com.yekdb.wire.Wire;
import java.io.*;
import java.net.Socket;
import java.util.Objects;

import static com.yekdb.wire.Wire.*;

final class Transport {
    static void run(Socket socket, Sessions.Session session) throws IOException {
        var in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        var out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        if (in.readInt() != MAGIC || in.readUnsignedShort() != VERSION) {
            error(out, BAD_VERSION, "Expected YEKD version 1");
            return;
        }
        out.writeByte(AUTH);
        out.flush();
        if (in.readUnsignedByte() != AUTH || !session.login(Wire.read(in, false), Wire.read(in, false))) {
            error(out, AUTH_FAILED, "Authentication failed");
            return;
        }
        out.writeByte(READY);
        out.writeShort(VERSION);
        out.flush();
        while (true) {
            String sql;
            try {
                if (in.readUnsignedByte() != QUERY) throw new IOException("Expected query");
                sql = Wire.read(in, false);
            } catch (EOFException e) {
                return;
            } catch (IOException e) {
                error(out, BAD_MESSAGE, "Invalid query frame");
                return;
            }
            ExecuteResult result;
            try {
                result = session.execute(sql);
            } catch (AccessCatalog.Denied e) {
                error(out, DENIED, e.getMessage());
                continue;
            } catch (Sessions.Busy e) {
                error(out, BUSY, e.getMessage());
                continue;
            } catch (RuntimeException e) {
                error(out, SQL_ERROR, e.getMessage());
                continue;
            }
            if (result.isSuccess()) send(out, result);
            else error(out, SQL_ERROR, result.getMessage());
        }
    }

    private static void send(DataOutputStream out, ExecuteResult result) throws IOException {
        var rows = result.getRows();
        var columns = result.getColumns();
        int width = columns.isEmpty() && !rows.isEmpty() ? rows.getFirst().size() : columns.size();
        if (width > MAX_COLUMNS || rows.stream().anyMatch(row -> row.size() != width)) {
            error(out, SQL_ERROR, "Invalid result width");
            return;
        }
        out.writeByte(META);
        out.writeInt(width);
        for (int i = 0; i < width; i++) {
            Wire.write(out, columns.isEmpty() ? "column" + (i + 1) : columns.get(i).getName());
            Wire.write(out, columns.isEmpty() ? "TEXT" : columns.get(i).getTypeDeclaration());
        }
        for (int start = 0; start < rows.size();) {
            int n = Math.min(BATCH, rows.size() - start);
            out.writeByte(ROWS);
            out.writeInt(n);
            for (int i = 0; i < n; i++) {
                var row = rows.get(start++);
                for (int j = 0; j < width; j++) Wire.write(out, Objects.toString(row.getValue(j), null));
            }
            out.flush();
        }
        out.writeByte(DONE);
        out.writeInt(result.getAffectedRows());
        Wire.write(out, result.getMessage());
        out.flush();
    }

    private static void error(DataOutputStream out, int code, String message) throws IOException {
        out.writeByte(ERROR);
        out.writeInt(code);
        Wire.write(out, Objects.requireNonNullElse(message, "Query failed"));
        out.flush();
    }
}
