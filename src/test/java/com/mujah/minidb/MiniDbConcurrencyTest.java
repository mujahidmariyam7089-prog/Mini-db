package com.mujah.minidb;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.Socket;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MiniDbConcurrencyTest {

    private static final int CLIENTS = 20;
    private static final int OPS_PER_CLIENT = 200;

    @TempDir
    Path tempDir;

    private MiniDbServer startServer(Database database)
            throws InterruptedException {
        MiniDbServer server =
                new MiniDbServer(0, database, "secret123");

        Thread t = new Thread(() -> {
            try {
                server.start();
            } catch (IOException ignored) {
            }
        });
        t.setDaemon(true);
        t.start();

        long deadline = System.currentTimeMillis() + 3000;
        while (server.getPort() == 0
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }

        assertTrue(server.getPort() != 0, "Server did not start");
        return server;
    }

    private String send(PrintWriter w, BufferedReader r, String cmd)
            throws IOException {
        w.println(cmd);
        return r.readLine();
    }

    @Test
    @Timeout(60)
    void concurrentIncrementsShouldNotLoseUpdates() throws Exception {
        Database database = new Database(
                tempDir.resolve("stress.db").toString());
        MiniDbServer server = startServer(database);
        ExecutorService pool = Executors.newFixedThreadPool(CLIENTS);

        try {
            List<Callable<Void>> jobs = new ArrayList<>();

            for (int c = 0; c < CLIENTS; c++) {
                final int id = c;

                jobs.add(() -> {
                    try (Socket s = new Socket(
                                 "localhost", server.getPort());
                         BufferedReader r = new BufferedReader(
                                 new InputStreamReader(
                                         s.getInputStream()));
                         PrintWriter w = new PrintWriter(
                                 s.getOutputStream(), true)) {

                        assertEquals("OK",
                                send(w, r, "AUTH secret123"));

                        for (int i = 0; i < OPS_PER_CLIENT; i++) {
                            send(w, r, "INCR counter");
                            send(w, r, "SET key-" + id + "-" + i + " v");
                        }
                    }
                    return null;
                });
            }

            for (Future<Void> f : pool.invokeAll(jobs)) {
                f.get();
            }

            try (Socket s = new Socket("localhost", server.getPort());
                 BufferedReader r = new BufferedReader(
                         new InputStreamReader(s.getInputStream()));
                 PrintWriter w = new PrintWriter(
                         s.getOutputStream(), true)) {

                send(w, r, "AUTH secret123");

                assertEquals(
                        String.valueOf(CLIENTS * OPS_PER_CLIENT),
                        send(w, r, "GET counter"));

                assertEquals(
                        String.valueOf(CLIENTS * OPS_PER_CLIENT + 1),
                        send(w, r, "COUNT"));
            }
        } finally {
            pool.shutdownNow();
            server.stop();
            database.close();
        }
    }
}