package com.mujah.minidb;

public class CrashWriter {
    public static void main(String[] args) throws Exception {
        String path = args[0];
        String prefix = args[1];

                SyncPolicy policy = args.length > 2
                ? SyncPolicy.valueOf(args[2])
                : SyncPolicy.ALWAYS;

        Database db = new Database(path, policy);

        for (int i = 0; i < 1_000_000; i++) {
            db.set(prefix + i, "value-" + i);
            System.out.println("ACK " + i);
            System.out.flush();
        }
    }
}