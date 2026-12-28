package com.yekdb.server;

import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

public final class YekdbServer implements AutoCloseable {
    private final ServerSocket listener;
    private final Sessions sessions;
    private final Set<Socket> sockets = new HashSet<>();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Thread acceptor;

    public YekdbServer(int port, Path data) throws IOException {
        this(port, data, System.getenv("YEKDB_ADMIN_PASSWORD"));
    }

    public YekdbServer(int port, Path data, String bootstrapPassword) throws IOException {
        sessions = new Sessions(Files.createDirectories(data.toAbsolutePath().normalize()), bootstrapPassword);
        listener = new ServerSocket(port, 64, InetAddress.getByName("127.0.0.1"));
        acceptor = Thread.ofPlatform().name("yekdb-accept").start(this::accept);
    }

    public int port() {
        return listener.getLocalPort();
    }

    private void accept() {
        try {
            while (!listener.isClosed()) {
                Socket socket = listener.accept();
                synchronized (sockets) {
                    if (listener.isClosed() || sockets.size() >= 128) {
                        socket.close();
                        continue;
                    }
                    sockets.add(socket);
                    workers.submit(() -> serve(socket));
                }
            }
        } catch (IOException e) {
            if (!listener.isClosed()) System.err.println("Accept failed: " + e);
        }
    }

    private void serve(Socket socket) {
        try (socket; var session = sessions.new Session()) {
            socket.setSoTimeout(300_000);
            Transport.run(socket, session);
        } catch (EOFException | SocketException ignored) {
            // Peer disconnected or server stopped.
        } catch (IOException | RuntimeException e) {
            System.err.println("Session ended: " + e);
        } finally {
            synchronized (sockets) {
                sockets.remove(socket);
            }
        }
    }

    @Override public synchronized void close() throws IOException {
        listener.close();
        synchronized (sockets) {
            for (Socket socket : sockets) {
                try {
                    socket.close();
                } catch (IOException e) {
                    System.err.println(e);
                }
            }
        }
        workers.close();
    }

    public static void main(String[] args) throws Exception {
        int port = 7417;
        Path data = Path.of(System.getProperty("yekdb.data.dir", "data"));
        for (int i = 0; i < args.length; i += 2) {
            if (i + 1 >= args.length) throw new IllegalArgumentException("Missing option value");
            switch (args[i]) {
                case "--port" -> port = Integer.parseInt(args[i + 1]);
                case "--data" -> data = Path.of(args[i + 1]);
                default -> throw new IllegalArgumentException("Unknown option " + args[i]);
            }
        }
        try (var server = new YekdbServer(port, data)) {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    server.close();
                } catch (IOException e) {
                    System.err.println(e);
                }
            }));
            System.out.println("yekdb-server 127.0.0.1:" + server.port() + " " + data.toAbsolutePath());
            server.acceptor.join();
        }
    }
}
