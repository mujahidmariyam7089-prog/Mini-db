package com.mujah.minidb;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.io.BufferedOutputStream;
import java.io.FileOutputStream;
import java.nio.file.Path;

public class DiskManager {

    private final RandomAccessFile file;

     public DiskManager(String fileName) throws IOException {
        this.file = new RandomAccessFile(fileName, "rw");
        trimTornTail(this.file);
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
        private static void trimTornTail(RandomAccessFile file) throws IOException {
        long length = file.length();

        if (length == 0) {
            return;
        }

        for (long position = length - 1; position >= 0; position--) {
            file.seek(position);

                        if (file.readByte() == '\n') {
                file.setLength(position + 1);
                return;
            }
        }

        file.setLength(0);
    }
    public long fileSize() throws IOException {
        return file.length();
    }

    private String decode(String latin1Line) {
        return new String(
                latin1Line.getBytes(StandardCharsets.ISO_8859_1),
                StandardCharsets.UTF_8);
    }

    public static List<Long> writeFile(Path target, List<String> lines)
            throws IOException {
        List<Long> offsets = new ArrayList<>();
        long position = 0;

        try (FileOutputStream out = new FileOutputStream(target.toFile());
                BufferedOutputStream buffered = new BufferedOutputStream(out)) {

            for (String line : lines) {
                byte[] bytes = (line + "\n").getBytes(StandardCharsets.UTF_8);
                offsets.add(position);
                buffered.write(bytes);
                position += bytes.length;
            }

            buffered.flush();
            out.getFD().sync();
        }

        return offsets;
    }

    public List<long[]> lineStartOffsets() throws IOException {
        List<long[]> offsets = new ArrayList<>();
        file.seek(0);

        String line;
        long offset = 0;

        while ((line = file.readLine()) != null) {
            offsets.add(new long[] { offset });
            offset = file.getFilePointer();
        }

        return offsets;
    }
}