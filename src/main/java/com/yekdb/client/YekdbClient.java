package com.yekdb.client;

import com.yekdb.wire.Wire;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.*;
import java.util.function.Consumer;

import static com.yekdb.wire.Wire.*;

/** One connection, one outstanding request. Values are nullable UTF-8 text. */
public final class YekdbClient implements AutoCloseable {
    public record Column(String name, String type) {}
    public record Summary(List<Column> columns, int affectedRows, String message) {}
    public record Result(Summary summary, List<List<String>> rows) {}

    public static final class ServerError extends IOException {
        private final int code;

        private ServerError(int code, String message) {
            super(message);
            this.code = code;
        }

        public int code() { return code; }
    }

    private final Socket socket = new Socket();
    private final DataInputStream in;
    private final DataOutputStream out;
    private boolean reading;

    public YekdbClient(String host, int port) throws IOException {
        this(host, port, null, null);
    }

    public YekdbClient(String host, int port, String user, String password) throws IOException {
        try {
            socket.connect(new InetSocketAddress(host, port), 5000);
            socket.setSoTimeout(300_000);
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            out.writeInt(MAGIC);
            out.writeShort(VERSION);
            out.flush();
            int response = tag();
            if (response == AUTH) {
                if (user == null || password == null) throw new ServerError(AUTH_FAILED, "Credentials required");
                out.writeByte(AUTH);
                Wire.write(out, user);
                Wire.write(out, password);
                out.flush();
                response = tag();
            } else if (user != null || password != null) {
                throw new IOException("Server did not request authentication");
            }
            if (response != READY || in.readUnsignedShort() != VERSION) {
                throw new IOException("Incompatible YEKDB server");
            }
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    private int tag() throws IOException {
        int type = in.readUnsignedByte();
        if (type == ERROR) throw new ServerError(in.readInt(), Wire.read(in, false));
        return type;
    }

    public Result execute(String sql) throws IOException {
        var rows = new ArrayList<List<String>>();
        Summary summary = stream(sql, rows::addAll);
        return new Result(summary, List.copyOf(rows));
    }

    public synchronized Summary stream(String sql, Consumer<List<List<String>>> onBatch) throws IOException {
        Objects.requireNonNull(sql);
        Objects.requireNonNull(onBatch);
        if (reading) throw new IllegalStateException("Nested request");
        reading = true;
        try {
            out.writeByte(QUERY);
            Wire.write(out, sql);
            out.flush();
            if (tag() != META) throw new IOException("Expected metadata");
            int width = count(in, MAX_COLUMNS);
            var columns = new ArrayList<Column>();
            for (int i = 0; i < width; i++) {
                columns.add(new Column(Wire.read(in, false), Wire.read(in, false)));
            }
            while (true) {
                int type = tag();
                if (type == DONE) {
                    return new Summary(List.copyOf(columns), count(in, Integer.MAX_VALUE), Wire.read(in, false));
                }
                if (type != ROWS) throw new IOException("Unexpected response");
                int size = count(in, BATCH);
                if (size == 0) throw new IOException("Empty batch");
                var batch = new ArrayList<List<String>>();
                for (int i = 0; i < size; i++) {
                    var row = new ArrayList<String>();
                    for (int j = 0; j < width; j++) row.add(Wire.read(in, true));
                    batch.add(Collections.unmodifiableList(row));
                }
                onBatch.accept(List.copyOf(batch));
            }
        } catch (ServerError error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            close();
            throw error;
        } finally {
            reading = false;
        }
    }

    @Override public void close() throws IOException { socket.close(); }
}
