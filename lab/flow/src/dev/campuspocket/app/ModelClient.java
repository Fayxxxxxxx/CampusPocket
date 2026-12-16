package dev.campuspocket.app;
import android.os.Handler;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Future;

final class ModelClient {
    static Handler ui;
    static final Worker WORK = new Worker();
    static String message(Exception error) { return error.getMessage(); }
    static final class Worker {
        Future<?> submit(Runnable job) {
            FutureTask<Void> task = new FutureTask<>(job, null);
            ui.postDelayed(task, 460);
            return task;
        }
    }
}
