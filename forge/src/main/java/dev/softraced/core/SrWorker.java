package dev.softraced.core;

import java.util.concurrent.locks.ReentrantLock;

/**
 * Background thread that repeatedly runs one job (world scan + packing) while the engine lock is held.
 * The game thread must never wait for the lock during its tick: it uses {@link #tryLock()} and simply skips its optional work
 * when the worker is busy. Actions started by the player (commands, settings) may use {@link #lock()}.
 */
public final class SrWorker {
    private final ReentrantLock lock = new ReentrantLock();
    private volatile Thread thread;
    private volatile boolean running;
    private volatile Runnable job;
    private final long periodMs;

    public SrWorker(long periodMs) { this.periodMs = periodMs; }

    public boolean tryLock() { return lock.tryLock(); }
    public void lock() { lock.lock(); }
    public void unlock() { lock.unlock(); }

    public boolean isRunning() { return running && thread != null && thread.isAlive(); }

    /** Starts the thread if needed and sets the job to run (every period). */
    public synchronized void start(Runnable job) {
        this.job = job;
        if (isRunning()) return;
        running = true;
        Thread t = new Thread(this::loop, "Softraced-worker");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        thread = t;
        t.start();
    }

    /** Stops the thread; returns after the current iteration (the engine lock is then free). */
    public synchronized void stop() {
        running = false;
        Thread t = thread;
        thread = null;
        if (t != null && t != Thread.currentThread()) {
            t.interrupt();
            try { t.join(2000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    private void loop() {
        while (running) {
            long t0 = System.nanoTime();
            Runnable j = job;
            if (j != null) {
                lock.lock();
                try { j.run(); } catch (Throwable t) { /* the job reports its own failures */ } finally { lock.unlock(); }
            }
            long spent = (System.nanoTime() - t0) / 1_000_000L;
            try { Thread.sleep(Math.max(5L, periodMs - spent)); } catch (InterruptedException e) { if (!running) return; }
        }
    }
}
