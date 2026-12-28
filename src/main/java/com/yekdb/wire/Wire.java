package com.yekdb.wire;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

public final class Wire {
    private Wire() {}

    public static final int MAGIC = 0x59454B44;
    public static final int VERSION = 1;
    public static final int READY = 1, QUERY = 2, META = 3, ROWS = 4, DONE = 5, ERROR = 6, AUTH = 7;
    public static final int BAD_VERSION = 1001, BAD_MESSAGE = 1002, SQL_ERROR = 2001, BUSY = 2002, AUTH_FAILED = 2800, DENIED = 4250;
    public static final int BATCH = 128, MAX_COLUMNS = 65535, MAX_BYTES = 8 * 1024 * 1024;

    public static int count(DataInputStream in, int limit) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > limit) throw new IOException("Invalid count: " + n);
        return n;
    }

    public static String read(DataInputStream in, boolean nullable) throws IOException {
        int length = in.readInt();
        if (nullable && length == -1) return null;
        if (length < 0 || length > MAX_BYTES) throw new IOException("Invalid field length");
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }

    public static void write(DataOutputStream out, String value) throws IOException {
        if (value == null) {
            out.writeInt(-1);
            return;
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IOException("Field too large");
        out.writeInt(bytes.length);
        out.write(bytes);
    }
}
