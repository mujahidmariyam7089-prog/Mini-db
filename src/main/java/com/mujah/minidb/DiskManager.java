package com.mujah.minidb;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class DiskManager {

    private final RandomAccessFile file;

    public DiskManager(String fileName) throws FileNotFoundException {
        this.file = new RandomAccessFile(fileName, "rw");
    }

    public long appendLine(String line) throws IOException {
        long offset = file.length();
        file.seek(offset);
        file.write((line + "\n").getBytes(StandardCharsets.UTF_8));

        return offset;
    }

    public String readLineAt(long offset) throws IOException {
        file.seek(offset);
        String line = file.readLine();

        if (line == null) {
            return null;
        }

        return decode(line);
    }

    public List<String> readAllLines() throws IOException {
        List<String> lines = new ArrayList<>();
        file.seek(0);

        String line;

        while ((line = file.readLine()) != null) {
            lines.add(decode(line));
        }

        return lines;
    }

    public List<Long> rewriteAll(List<String> lines) throws IOException {
        file.setLength(0);
        file.seek(0);

        List<Long> offsets = new ArrayList<>();

        for (String line : lines) {
            offsets.add(file.getFilePointer());
            file.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        }

        return offsets;
    }

    public void sync() throws IOException {
        file.getFD().sync();
    }

    public void close() throws IOException {
        file.close();
    }

    public long fileSize() throws IOException {
        return file.length();
    }

    private String decode(String latin1Line) {
        return new String(
                latin1Line.getBytes(StandardCharsets.ISO_8859_1),
                StandardCharsets.UTF_8);
    }
}