package com.zcshou.utils;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

public final class AppExecutors {
    private static final Executor DISK_IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "LumiLoc-DiskIO");
        t.setDaemon(true);
        return t;
    });

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private AppExecutors() {}

    public static void diskIO(Runnable task) {
        DISK_IO.execute(task);
    }

    public static void mainThread(Runnable task) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            MAIN_HANDLER.post(task);
        }
    }
}
