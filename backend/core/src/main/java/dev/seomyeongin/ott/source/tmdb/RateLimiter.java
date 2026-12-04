package dev.seomyeongin.ott.source.tmdb;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;

/** 초당 요청 수를 넘지 않도록 요청 간격을 고르게 벌린다 (여러 스레드에서 공유). */
class RateLimiter {

    private final long intervalNanos;
    private final ReentrantLock lock = new ReentrantLock();
    private long nextFreeAt = System.nanoTime();

    RateLimiter(int permitsPerSecond) {
        this.intervalNanos = TimeUnit.SECONDS.toNanos(1) / Math.max(1, permitsPerSecond);
    }

    void acquire() {
        long waitUntil;
        lock.lock();   // 가상 스레드에서 synchronized 대신 Lock (pinning 방지)
        try {
            long now = System.nanoTime();
            waitUntil = Math.max(now, nextFreeAt);
            nextFreeAt = waitUntil + intervalNanos;
        } finally {
            lock.unlock();
        }
        long sleep = waitUntil - System.nanoTime();
        if (sleep > 0) {
            LockSupport.parkNanos(sleep);
        }
    }
}
