package dev.softraced.core;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded CPU task pool for engine-data serialization while the caller holds the engine lock.
 * It must never be used for Minecraft world access or graphics API calls.
 */
public final class SrTaskPool implements AutoCloseable {
    private static final SrTaskPool SHARED = new SrTaskPool(defaultWorkerCount(), 32);
    private final ThreadPoolExecutor executor;

    public static SrTaskPool shared() { return SHARED; }

    public SrTaskPool(int workers) { this(workers, 32); }

    SrTaskPool(int workers, int queueCapacity) {
        int count = Math.max(1, Math.min(8, workers));
        AtomicInteger sequence = new AtomicInteger();
        ThreadFactory factory = task -> {
            Thread thread = new Thread(task, "Softraced-CPU-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            thread.setPriority(Thread.NORM_PRIORITY - 1);
            return thread;
        };
        executor = new ThreadPoolExecutor(count, count, 30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(Math.max(1, queueCapacity)), factory,
                new ThreadPoolExecutor.CallerRunsPolicy());
        executor.allowCoreThreadTimeOut(true);
    }

    private static int defaultWorkerCount() {
        return Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 1));
    }

    /** Runs independent CPU tasks and returns results in submission order. */
    public <T> List<T> invokeAll(List<? extends Callable<T>> tasks) {
        if (tasks == null || tasks.isEmpty()) return List.of();
        final List<Future<T>> futures;
        try {
            futures = executor.invokeAll(tasks);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for Softraced CPU tasks", interrupted);
        }
        List<T> results = new ArrayList<>(futures.size());
        for (Future<T> future : futures) {
            try {
                results.add(future.get());
            } catch (InterruptedException interrupted) {
                for (Future<T> pending : futures) pending.cancel(true);
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while collecting Softraced CPU tasks", interrupted);
            } catch (ExecutionException failure) {
                Throwable cause = failure.getCause();
                if (cause instanceof RuntimeException runtime) throw runtime;
                if (cause instanceof Error error) throw error;
                throw new IllegalStateException("Softraced CPU task failed", cause);
            }
        }
        return results;
    }

    public int workerCount() { return executor.getCorePoolSize(); }
    public int queuedTaskCount() { return executor.getQueue().size(); }

    @Override public void close() {
        executor.shutdownNow();
        try {
            if (!executor.awaitTermination(2, TimeUnit.SECONDS))
                throw new IllegalStateException("Softraced CPU workers did not stop");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
