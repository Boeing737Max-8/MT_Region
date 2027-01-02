package Thanhhoa.mt_region.core.region;

import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Bộ điều phối đa luồng tự quản (zero-allocation mỗi barrier):
 * - Thay FixedThreadPool + LinkedBlockingQueue + CountDownLatch + lambda mỗi
 * barrier bằng mảng
 * {@link RegionWorkerThread} cố định, đánh thức trực tiếp bằng
 * {@link LockSupport#unpark(Thread)} theo epoch.
 * - Hỗ trợ cả batch tĩnh ({@code nextIdx}) và batch động theo tin nhắn trong
 * stage (CAS 3 trạng thái + {@code inFlight}).
 */
public final class RegionScheduler {
    private static final AtomicInteger THREAD_ID = new AtomicInteger(1);

    public static final class RegionWorkerThread extends Thread {
        public Region currentRegion;
        ChunkIndex cacheIndex;
        int cacheEpoch;
        final long[] cacheKeys = new long[ChunkIndex.CACHE_SIZE];
        final ChunkIndex.ChunkEntry[] cacheEntries = new ChunkIndex.ChunkEntry[ChunkIndex.CACHE_SIZE];
        final ArrayList<RegionEngine.StampedHandoff> drainStampedBuf = new ArrayList<>();
        RegionEngine actingEngine;
        Region actingRegion;
        public long actingRegionId;
        public boolean actingEntitySharded;
        public EntitySnapshotTable actingSnapshots;
        public Entity currentTickingEntity;

        public RegionWorkerThread(Runnable target, String name) {
            super(target, name);
            setDaemon(true);
        }
    }

    private final RegionEngine engine;
    private final Consumer<Region> worker;
    private final int threads;
    private final RegionWorkerThread[] workers;

    // Trạng thái dùng lại qua mọi barrier (không cấp phát mỗi lần gọi).
    private final AtomicInteger nextIdx = new AtomicInteger();
    private final AtomicInteger remainingWorkers = new AtomicInteger();
    private final AtomicLong busySum = new AtomicLong();
    private final AtomicLong busyMax = new AtomicLong();

    // Hàng đợi động tái sử dụng cho runDynamicBatch.
    private static final int DYNAMIC_SPIN_ITERS = 48;
    private final ConcurrentLinkedQueue<Region> readyQueue = new ConcurrentLinkedQueue<>();
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicInteger dynamicParked = new AtomicInteger();
    private volatile boolean dynamicActive;

    /**
     * Gói (epoch << 16 | số worker tham gia) vào MỘT biến volatile: worker đọc đúng
     * một lần nên không thể
     * ghép epoch của barrier này với số worker của barrier sau. Chỉ Main ghi.
     */
    private volatile long dispatchWord;
    private static final int COUNT_BITS = 16;
    private static final int COUNT_MASK = (1 << COUNT_BITS) - 1;
    private volatile boolean shutdown;
    private volatile Thread mainWaiter;

    private static final Comparator<Region> BY_WORK_SCORE_DESC = (a, b) -> Integer.compare(b.workScore, a.workScore);
    private final ArrayList<Region> orderBuf = new ArrayList<>();

    // Tham số barrier hiện tại (publish qua volatile dispatchWord).
    private RegionEngine curEngine;
    private List<Region> curBatch;
    private Consumer<Region> curWork;
    private IntConsumer curIndexWork;
    private int curSize;
    private int curActiveWorkers;
    private boolean curDynamic;

    /**
     * Pool dùng chung giữa các dimension (Overworld/Nether/End). Tắt bằng
     * -Dmt_region.sharedScheduler=false.
     */
    public static final boolean SHARED_ENABLED = !"false"
            .equalsIgnoreCase(System.getProperty("mt_region.sharedScheduler", "true"));
    private static volatile RegionScheduler SHARED;

    public static RegionScheduler shared(int threads) {
        RegionScheduler s = SHARED;
        if (s == null || s.shutdown) {
            synchronized (RegionScheduler.class) {
                s = SHARED;
                if (s == null || s.shutdown) {
                    s = new RegionScheduler(null, null, threads);
                    SHARED = s;
                }
            }
        }
        return s;
    }

    public int workerCount() {
        return threads;
    }

    public RegionScheduler(RegionEngine engine, Consumer<Region> worker, int threads) {
        this.engine = engine;
        this.worker = worker;
        this.threads = Math.max(1, Math.min(threads, COUNT_MASK));
        this.workers = new RegionWorkerThread[this.threads];
        for (int i = 0; i < this.threads; i++) {
            final int idx = i;
            RegionWorkerThread t = new RegionWorkerThread(() -> workerLoop(idx),
                    "MT-Region-Worker-" + THREAD_ID.getAndIncrement());
            this.workers[i] = t;
            t.start();
        }
    }

    private void workerLoop(int workerIdx) {
        long seenWord = 0L;
        while (!shutdown) {
            long word = dispatchWord;
            if (word == seenWord) {
                LockSupport.park(this);
                continue;
            }
            seenWord = word;
            if (shutdown) {
                break;
            }
            if (workerIdx >= (int) (word & COUNT_MASK)) {
                continue;
            }
            long busy = 0L;
            try {
                if (curDynamic) {
                    busy = runDynamicWorker(curWork);
                } else if (curIndexWork != null) {
                    IntConsumer idxWork = curIndexWork;
                    int n = curSize;
                    int idx;
                    while ((idx = nextIdx.getAndAdd(8)) < n) {
                        int end = Math.min(n, idx + 8);
                        while (idx < end) {
                            long s = System.nanoTime();
                            try {
                                idxWork.accept(idx);
                            } catch (Throwable t) {
                                RegionEngine e = curEngine != null ? curEngine : engine;
                                if (e != null) {
                                    e.metrics.taskFailed.increment();
                                }
                                t.printStackTrace();
                            }
                            busy += System.nanoTime() - s;
                            idx++;
                        }
                    }
                } else {
                    List<Region> batch = curBatch;
                    Consumer<Region> work = curWork;
                    int n = curSize;
                    int idx;
                    while ((idx = nextIdx.getAndIncrement()) < n) {
                        busy += runOneTimed(batch.get(idx), work);
                    }
                }
            } finally {
                // Canh gác: Main không được sang barrier mới khi worker tham gia chưa xong.
                if (dispatchWord != word && !shutdown) {
                    System.err.println("[MT_Region] stale worker " + workerIdx
                            + " word=" + word + " now=" + dispatchWord);
                }
                busySum.addAndGet(busy);
                busyMax.accumulateAndGet(busy, Math::max);
                if (remainingWorkers.decrementAndGet() == 0) {
                    Thread w = mainWaiter;
                    if (w != null) {
                        LockSupport.unpark(w);
                    }
                }
            }
        }
    }

    private long runDynamicWorker(Consumer<Region> work) {
        long busy = 0L;
        int spins = 0;
        while (inFlight.get() > 0 && !shutdown) {
            Region r = readyQueue.poll();
            if (r == null) {
                if (spins < DYNAMIC_SPIN_ITERS) {
                    spins++;
                    Thread.onSpinWait();
                    continue;
                }
                spins = 0;
                if (inFlight.get() > 0 && !shutdown) {
                    dynamicParked.incrementAndGet();
                    try {
                        if (inFlight.get() > 0 && readyQueue.isEmpty() && !shutdown) {
                            LockSupport.park(this);
                        }
                    } finally {
                        dynamicParked.decrementAndGet();
                    }
                }
                continue;
            }
            spins = 0;
            for (;;) {
                busy += runOneTimed(r, work);
                if (r.stageExecState.compareAndSet(1, 0)) {
                    break;
                }
                // Trạng thái 2 (RERUN): đặt lại 1 và xử lý tiếp tin mới ngay trên worker này.
                r.stageExecState.set(1);
            }
            if (inFlight.decrementAndGet() == 0) {
                if (dynamicParked.get() > 0) {
                    unparkWorkers(curActiveWorkers);
                }
                break;
            }
        }
        return busy;
    }

    /**
     * Chẻ một hotspot (vd: hàng nghìn entity trong 1 chunk) ra toàn bộ worker pool,
     * mỗi lần bốc 8 phần tử.
     */
    public void runShardedIndexBatch(int totalItems, IntConsumer work) {
        runShardedIndexBatch(this.engine, totalItems, work);
    }

    public void runShardedIndexBatch(RegionEngine targetEngine, int totalItems, IntConsumer work) {
        if (totalItems <= 0) {
            return;
        }
        if (Thread.currentThread() instanceof RegionWorkerThread) {
            for (int i = 0; i < totalItems; i++) {
                work.accept(i);
            }
            return;
        }
        int workerCount = Math.min(threads, Math.max(1, (totalItems + 7) / 8));
        nextIdx.set(0);
        busySum.set(0L);
        busyMax.set(0L);
        curEngine = targetEngine;
        curBatch = null;
        curWork = null;
        curIndexWork = work;
        curSize = totalItems;
        curActiveWorkers = workerCount;
        curDynamic = false;

        long t0 = System.nanoTime();
        remainingWorkers.set(workerCount);
        mainWaiter = Thread.currentThread();
        publish(workerCount);
        unparkWorkers(workerCount);

        boolean interrupted = false;
        while (remainingWorkers.get() > 0) {
            LockSupport.park(this);
            if (Thread.interrupted()) {
                interrupted = true;
            }
        }
        mainWaiter = null;
        curIndexWork = null;
        curEngine = null;
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        recordBarrierMetrics(targetEngine, t0, workerCount, 1);
    }

    /** Chạy song song một batch region trên worker pool và chờ barrier cuối pha. */
    public void runParallelBatch(List<Region> batch) {
        runParallelBatch(this.engine, batch, worker);
    }

    /**
     * Chạy song song một batch region với công việc chỉ định (đường tĩnh,
     * zero-allocation).
     */
    public void runParallelBatch(List<Region> batch, Consumer<Region> work) {
        runParallelBatch(this.engine, batch, work);
    }

    /** Tối thiểu ~µs (EMA workScore) cho mỗi worker được đánh thức; tránh đánh thức cả 14 thread cho batch nhẹ. */
    private static final int MIN_WORK_PER_WORKER = Integer.getInteger("mt_region.minWorkPerWorkerUs", 250);

    private int chooseWorkerCount(List<Region> order, int n) {
        int maxWorkers = Math.min(threads, n);
        if (maxWorkers <= 1 || MIN_WORK_PER_WORKER <= 0) {
            return maxWorkers;
        }
        long total = 0L;
        for (int i = 0; i < n; i++) {
            int s = order.get(i).workScore;
            if (s > 0) {
                total += s;
            }
        }
        if (total <= 0L) {
            return maxWorkers;
        }
        int needed = (int) ((total + MIN_WORK_PER_WORKER - 1L) / MIN_WORK_PER_WORKER);
        return Math.max(1, Math.min(maxWorkers, needed));
    }

    public void runParallelBatch(RegionEngine targetEngine, List<Region> batch, Consumer<Region> work) {
        int n = batch.size();
        if (n == 0) {
            return;
        }
        if (Thread.currentThread() instanceof RegionWorkerThread) {
            for (int i = 0; i < n; i++) {
                runOneTimed(batch.get(i), work);
            }
            return;
        }
        List<Region> order = heaviestFirstInto(batch, threads, orderBuf);
        int workerCount = chooseWorkerCount(order, n);
        nextIdx.set(0);
        dispatchAndAwait(targetEngine, order, work, n, workerCount, false);
    }

    /**
     * Chạy một stage theo mô hình actor động: region có tin nhắn đọc/trả lời mới
     * được đẩy lại vào pool ngay
     * trong cùng stage (CAS 3 trạng thái), kết thúc khi {@code inFlight == 0}.
     */
    public void runDynamicBatch(List<Region> batch, Consumer<Region> work) {
        runDynamicBatch(this.engine, batch, work);
    }

    public void runDynamicBatch(RegionEngine targetEngine, List<Region> batch, Consumer<Region> work) {
        int n = batch.size();
        if (n == 0) {
            return;
        }
        if (Thread.currentThread() instanceof RegionWorkerThread) {
            for (int i = 0; i < n; i++) {
                runOneTimed(batch.get(i), work);
            }
            return;
        }
        List<Region> order = heaviestFirstInto(batch, threads, orderBuf);
        readyQueue.clear();
        inFlight.set(0);
        for (int i = 0; i < n; i++) {
            Region r = order.get(i);
            if (!r.closed && r.state == RegionState.ACTIVE && r.stageExecState.compareAndSet(0, 1)) {
                inFlight.incrementAndGet();
                readyQueue.add(r);
            }
        }
        int active = inFlight.get();
        if (active == 0) {
            return;
        }
        int workerCount = Math.min(active, chooseWorkerCount(order, n));
        dynamicActive = true;
        try {
            dispatchAndAwait(targetEngine, order, work, n, workerCount, true);
        } finally {
            dynamicActive = false;
        }
    }

    private void dispatchAndAwait(RegionEngine targetEngine, List<Region> order, Consumer<Region> work,
            int n, int workerCount, boolean dynamic) {
        busySum.set(0L);
        busyMax.set(0L);
        curEngine = targetEngine;
        curBatch = order;
        curWork = work;
        curSize = n;
        curActiveWorkers = workerCount;
        curDynamic = dynamic;

        long t0 = System.nanoTime();
        remainingWorkers.set(workerCount);
        mainWaiter = Thread.currentThread();
        publish(workerCount);
        unparkWorkers(workerCount);

        boolean interrupted = false;
        while (remainingWorkers.get() > 0) {
            LockSupport.park(this);
            if (Thread.interrupted()) {
                interrupted = true;
            }
        }
        mainWaiter = null;
        curBatch = null;
        curWork = null;
        curEngine = null;
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        recordBarrierMetrics(targetEngine, t0, workerCount, n);
    }

    /**
     * Mở barrier mới: tăng epoch và ghi kèm số worker tham gia trong cùng một lần
     * ghi.
     */
    private void publish(int workerCount) {
        long epoch = (dispatchWord >>> COUNT_BITS) + 1L;
        dispatchWord = (epoch << COUNT_BITS) | workerCount;
    }

    private void unparkWorkers(int count) {
        for (int i = 0; i < count; i++) {
            LockSupport.unpark(workers[i]);
        }
    }

    /**
     * Đánh thức một region vào stage hiện tại nếu nó chưa đang chạy. An toàn khi
     * gọi từ worker bất kỳ.
     */
    public boolean scheduleInStage(Region r) {
        if (!dynamicActive || r == null || r.closed || r.state != RegionState.ACTIVE) {
            return false;
        }
        Region pf = r.pendingForward.get();
        if (pf != null && pf != Region.RETIRING) {
            return false;
        }
        for (;;) {
            int s = r.stageExecState.get();
            if (s == 2) {
                return true;
            }
            if (s == 1) {
                if (r.stageExecState.compareAndSet(1, 2)) {
                    return true;
                }
                continue;
            }
            if (r.stageExecState.compareAndSet(0, 1)) {
                inFlight.incrementAndGet();
                readyQueue.add(r);
                unparkWorkers(curActiveWorkers);
                return true;
            }
        }
    }

    private void recordBarrierMetrics(RegionEngine targetEngine, long t0, int workerCount, int n) {
        RegionEngine e = targetEngine != null ? targetEngine : engine;
        if (e == null) {
            return;
        }
        RegionMetrics m = e.metrics;
        m.barriers.increment();
        m.barrierWallNanos.add(System.nanoTime() - t0);
        m.barrierCriticalNanos.add(busyMax.get());
        m.barrierBusyNanos.add(busySum.get());
        m.barrierWorkers.add(workerCount);
        m.barrierRegions.add(n);
    }

    /**
     * Số region nhiều hơn số worker thì tính {@code workScore} một lần rồi sắp xếp
     * nặng trước,
     * tránh gọi lại {@code pendingWeight()} (và
     * {@code ConcurrentLinkedQueue.size()}) O(N log N) lần.
     */
    public static List<Region> heaviestFirst(List<Region> batch, int workers) {
        if (batch.size() <= workers) {
            return batch;
        }
        ArrayList<Region> order = new ArrayList<>(batch);
        return sortByWorkScore(order);
    }

    private static List<Region> heaviestFirstInto(List<Region> batch, int workers, ArrayList<Region> buf) {
        if (batch.size() <= workers) {
            return batch;
        }
        buf.clear();
        buf.addAll(batch);
        return sortByWorkScore(buf);
    }

    private static final int PARTITION_THRESHOLD = 128;
    private static final int HEAVY_SCORE_THRESHOLD = 200; // ~200 µs EMA hoặc >= 25 entity

    private static List<Region> sortByWorkScore(ArrayList<Region> order) {
        int n = order.size();
        for (int i = 0; i < n; i++) {
            Region r = order.get(i);
            r.workScore = r.pendingWeight();
        }
        if (n > PARTITION_THRESHOLD) {
            // O(N) two-pointer partition cho batch lớn (1000+ chunk): đẩy region nặng lên
            // đầu, khỏi tốn O(N log N) trên Main.
            int left = 0;
            int right = n - 1;
            while (left < right) {
                while (left < right && order.get(left).workScore >= HEAVY_SCORE_THRESHOLD) {
                    left++;
                }
                while (left < right && order.get(right).workScore < HEAVY_SCORE_THRESHOLD) {
                    right--;
                }
                if (left < right) {
                    Region tmp = order.get(left);
                    order.set(left, order.get(right));
                    order.set(right, tmp);
                    left++;
                    right--;
                }
            }
            return order;
        }
        order.sort(BY_WORK_SCORE_DESC);
        return order;
    }

    private long runOneTimed(Region r, Consumer<Region> work) {
        if (r.closed || r.state != RegionState.ACTIVE) {
            return 0L;
        }
        long s = System.nanoTime();
        try {
            work.accept(r);
        } catch (Throwable t) {
            // Một region lỗi không được làm hỏng barrier của các region còn lại.
            RegionEngine e = curEngine != null ? curEngine : engine;
            if (e != null) {
                e.metrics.taskFailed.increment();
            }
            t.printStackTrace();
        }
        long dt = System.nanoTime() - s;
        r.recordWorkNanos(dt);
        return dt;
    }

    public void shutdown() {
        shutdown = true;
        publish(0);
        unparkWorkers(threads);
    }
}