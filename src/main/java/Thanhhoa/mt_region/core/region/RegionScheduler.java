package Thanhhoa.mt_region.core.region;

import net.minecraft.world.entity.Entity;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Bộ điều phối đa luồng 2 pha (hỗ trợ chạy song song các Region độc lập):
 * - Pha 1 (song song): Worker pool chạy {@code worker} (drainInbox & drainDirty) cho từng Region.
 *   Luôn chạy trên worker, kể cả batch chỉ có 1 region, để thread-affinity (acting, isRegionWorker,
 *   bỏ ThreadingDetector, đọc chunk lock-free) giống hệt nhau ở mọi lần chạy.
 * - Pha 2 (đồng bộ trên Main): activate (gộp), flushDirtyOut, và RegionSplit.endOfTick (tách).
 */
public final class RegionScheduler {
    private static final AtomicInteger THREAD_ID = new AtomicInteger(1);

    public static final class RegionWorkerThread extends Thread {
        public Region currentRegion;
        // Cache một mục của ChunkIndex.getEntry: chỉ chính thread này đọc/ghi nên không cần đồng bộ.
        ChunkIndex cacheIndex;
        long cacheKey;
        int cacheEpoch;
        ChunkIndex.ChunkEntry cacheEntry;
        // Đường nhanh cho RegionEngine.acting(): engine + region đang chạy trên thread này (ThreadLocal vẫn là nguồn chính).
        RegionEngine actingEngine;
        Region actingRegion;
        public Entity currentTickingEntity;

        public RegionWorkerThread(Runnable target, String name) {
            super(target, name);
            setDaemon(true);
        }
    }

    private final ExecutorService pool;
    private final RegionEngine engine;
    private final Consumer<Region> worker;
    private final int threads;
    private final AtomicInteger nextIdx = new AtomicInteger();
    // Số liệu một barrier (chỉ Main gọi runParallelBatch nên dùng chung field là an toàn, mỗi lần gọi reset lại).
    private final java.util.concurrent.atomic.AtomicLong busySum = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong busyMax = new java.util.concurrent.atomic.AtomicLong();

    public RegionScheduler(RegionEngine engine, Consumer<Region> worker, int threads) {
        this.engine = engine;
        this.worker = worker;
        this.threads = Math.max(1, threads);
        this.pool = Executors.newFixedThreadPool(this.threads, r ->
                new RegionWorkerThread(r, "MT-Region-Worker-" + THREAD_ID.getAndIncrement()));
    }

    /**
     * Chạy song song một batch region trên worker pool và chờ barrier cuối pha.
     * Luôn đi qua pool; chỉ khi đã đứng trên một worker (gọi lồng) mới chạy tại chỗ để khỏi tự chờ chính pool.
     */
    public void runParallelBatch(List<Region> batch) {
        runParallelBatch(batch, worker);
    }

    /** Như {@link #runParallelBatch(List)} nhưng với phần việc do caller chỉ định (ví dụ chạy hàng đợi tick của một pha). */
    public void runParallelBatch(List<Region> batch, Consumer<Region> work) {
        int n = batch.size();
        if (n == 0) {
            return;
        }
        if (Thread.currentThread() instanceof RegionWorkerThread) {
            for (int i = 0; i < n; i++) {
                runOne(batch.get(i), work);
            }
            return;
        }
        int workerCount = Math.min(threads, n);
        nextIdx.set(0);
        busySum.set(0L);
        busyMax.set(0L);
        long t0 = System.nanoTime();
        CountDownLatch latch = new CountDownLatch(workerCount);
        for (int w = 0; w < workerCount; w++) {
            pool.execute(() -> {
                long busy = 0L;
                try {
                    int idx;
                    while ((idx = nextIdx.getAndIncrement()) < n) {
                        long s = System.nanoTime();
                        runOne(batch.get(idx), work);
                        busy += System.nanoTime() - s;
                    }
                } finally {
                    busySum.addAndGet(busy);
                    busyMax.accumulateAndGet(busy, Math::max);
                    latch.countDown();
                }
            });
        }
        boolean interrupted = false;
        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        RegionMetrics m = engine.metrics;
        m.barriers.increment();
        m.barrierWallNanos.add(System.nanoTime() - t0);
        m.barrierCriticalNanos.add(busyMax.get());
        m.barrierBusyNanos.add(busySum.get());
        m.barrierWorkers.add(workerCount);
        m.barrierRegions.add(n);
    }

    private void runOne(Region r, Consumer<Region> work) {
        if (r.closed || r.state != RegionState.ACTIVE) {
            return;
        }
        try {
            work.accept(r);
        } catch (Throwable t) {
            // Một region lỗi không được làm hỏng barrier của các region còn lại.
            engine.metrics.taskFailed.increment();
            t.printStackTrace();
        }
    }

    public void shutdown() {
        pool.shutdownNow();
    }
}
