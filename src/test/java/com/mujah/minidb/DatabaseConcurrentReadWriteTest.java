package com.mujah.minidb;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseConcurrentReadWriteTest {

    @TempDir
    Path tempDir;

    @Test
    void readersAndWritersShouldNotFailOrCorruptData() throws Exception {
        int writers = 4;
        int readers = 4;
        int keysPerWriter = 150;

        ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();
        AtomicBoolean writersDone = new AtomicBoolean(false);

        try (Database db = new Database(tempDir.resolve("rw.db").toString())) {
            CountDownLatch writersFinished = new CountDownLatch(writers);
            List<Thread> threads = new ArrayList<>();

            for (int w = 0; w < writers; w++) {
                int id = w;
                threads.add(new Thread(() -> {
                    try {
                        for (int i = 0; i < keysPerWriter; i++) {
                            db.set("w" + id + "_" + i, "v" + i);
                        }
                    } catch (Throwable t) {
                        errors.add(t);
                    } finally {
                        writersFinished.countDown();
                    }
                }));
            }

            for (int r = 0; r < readers; r++) {
                threads.add(new Thread(() -> {
                    try {
                        while (!writersDone.get()) {
                            db.get("w0_5");
                            db.exists("w1_5");
                            db.count();
                            db.keys("w2_*");
                        }
                    } catch (Throwable t) {
                        errors.add(t);
                    }
                }));
            }

            threads.forEach(Thread::start);
            writersFinished.await();
            writersDone.set(true);

            for (Thread thread : threads) {
                thread.join();
            }

            assertTrue(errors.isEmpty(), "Unexpected errors: " + errors);
            assertEquals(writers * keysPerWriter, db.count());

            for (int w = 0; w < writers; w++) {
                for (int i = 0; i < keysPerWriter; i++) {
                    assertEquals("v" + i, db.get("w" + w + "_" + i));
                }
            }
        }
    }
}