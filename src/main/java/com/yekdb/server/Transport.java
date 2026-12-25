package com.yekdb.server;

import java.io.*;
import java.net.Socket;

final class Transport {
    static void run(Socket socket, Sessions.Session session) throws IOException {
        var in = new DataInputStream(socket.getInputStream());
        var out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        while (true) {
            String sql = in.readUTF();
            try {
                var result = session.execute(sql);
                out.writeBoolean(result.isSuccess());
                out.writeUTF(result.getMessage() + " " + result.getRows());
            } catch (RuntimeException e) {
                out.writeBoolean(false);
                out.writeUTF(String.valueOf(e.getMessage()));
            }
            out.flush();
        }
    }
}
