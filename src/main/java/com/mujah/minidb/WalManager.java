package com.mujah.minidb;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

public class WalManager implements AutoCloseable {

    private final RandomAccessFile file;
    private final SyncPolicy syncPolicy;

    public WalManager(String fileName) throws FileNotFoundException {
        this(fileName, SyncPolicy.ALWAYS);
    }

    public WalManager(String fileName, SyncPolicy syncPolicy)
            throws FileNotFoundException {
        this.file = new RandomAccessFile(fileName, "rw");
        this.syncPolicy = syncPolicy;
    }

    public synchronized List<String> readAll() throws IOException {
        List<String> records = new ArrayList<>();

        byte[] bytes = new byte[(int) file.length()];
        file.seek(0);
        file.readFully(bytes);

        String text = new String(bytes, StandardCharsets.UTF_8);
        boolean endsWithNewline = text.endsWith("\n");
        String[] lines = text.split("\n", -1);

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];

            if (line.isBlank()) {
                continue;
            }

            boolean isTornTail = i == lines.length - 1 && !endsWithNewline;

            String record;

            try {
                record = parseLine(line);
            } catch (IOException e) {
                if (isTornTail) {
                    break;
                }

                throw e;
            }

            records.add(record);
        }

        return records;
    }

    private String parseLine(String line) throws IOException {
        int separator = line.indexOf('|');

        if (separator == -1) {
            throw new IOException(
                    "Corrupted WAL record: missing checksum");
        }

        String storedChecksum = line.substring(0, separator);
        String record = line.substring(separator + 1);

        if (!storedChecksum.equals(checksum(record))) {
            throw new IOException(
                    "Corrupted WAL record: checksum mismatch");
        }

        return record;
    }

    private String checksum(String record) {
        CRC32 crc = new CRC32();
        crc.update(record.getBytes(StandardCharsets.UTF_8));
        return Long.toString(crc.getValue());
    }

    public synchronized void clear() throws IOException {
        file.setLength(0);
        file.seek(0);
    }

    @Override
    public synchronized void close() throws IOException {
        file.close();
    }
        public synchronized void append(String record) throws IOException {
        byte[] line = (checksum(record) + "|" + record + "\n")
                .getBytes(StandardCharsets.UTF_8);

        file.seek(file.length());
        file.write(line);

        if (syncPolicy == SyncPolicy.ALWAYS) {
            file.getFD().sync();
        }
    }
}