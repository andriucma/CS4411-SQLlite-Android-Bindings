package com.cs4411.medialist;

import android.app.Activity;
import android.util.Log;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Runs one background task at a time and delivers results only to a live screen. */
final class ScreenTasks {
    private final Activity screen;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    ScreenTasks(Activity screen) {
        this.screen = screen;
    }

    <T> void run(Callable<T> task, Consumer<T> onSuccess, Runnable onFailure) {
        executor.execute(() -> {
            try {
                T result = task.call();
                deliver(() -> onSuccess.accept(result));
            } catch (Exception error) {
                Log.e(screen.getClass().getSimpleName(), "Background operation failed", error);
                deliver(onFailure);
            }
        });
    }

    void shutdown() {
        executor.shutdown();
    }

    private void deliver(Runnable callback) {
        screen.runOnUiThread(() -> {
            if (!screen.isFinishing() && !screen.isDestroyed()) {
                callback.run();
            }
        });
    }
}
