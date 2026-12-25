package com.mujah.minidb;

public class CrashWriter {
    public static void main(String[] args) throws Exception {
        String path = args[0];
        String prefix = args[1];

        Database db = new Database(path);

        for (int i = 0; i < 1_000_000; i++) {
            db.set(prefix + i, "value-" + i);
            System.out.println("ACK " + i);
            System.out.flush();
        }
    }
}