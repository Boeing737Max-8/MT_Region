package Thanhhoa.mt_region.core.region;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * Điều phối region mỗi tick của level (sau vanilla tick).
 *
 * <p>Main chỉ làm việc cấu trúc (activate/gộp, flushDirtyOut, endOfTick/tách). Phần thân task của region
 * (drainInbox, drainDirty) LUÔN chạy trên worker của {@link RegionScheduler}, kể cả khi batch chỉ có 1 region.
 * Không còn đường nào đẩy việc ngược về Main. Chỉ khi tắt multi-thread (-Dmt_region.singleThread=true)
 * thì mới chạy tuần tự trên Main để debug.
 *
 * <p>Một lượt: nhiều pass (loser id lớn trước winner id nhỏ, để batch vừa nộp được áp ngay trong tick);
 * mỗi region: activate (nếu có pendingForward), drainInbox, drainDirty. Cuối tick: endOfTick (nhả cạnh, tách).
 */
public final class RegionDriver {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final int MAX_PASSES = 16;
    /** Stage 1 của tick: scheduled + random + inbox, chạy trước runBlockEvents. */
    public static final int STAGE_PRE = 0;
    /** Stage 2 của tick: inbox + entity + block entity + inbox, chạy khi tickBlockEntities kết thúc. */
    public static final int STAGE_POST = 1;
    public static final int DRAIN_BUDGET = 50_000;
    public static final int DIRTY_BUDGET = 2048;
    private static final int WHEEL_SIZE = 64;
    private static final int WHEEL_MASK = WHEEL_SIZE - 1;
    private static final long END_OF_TICK_INTERVAL = 15L;
    private static final boolean VERIFY_ENABLED = true;

    private static final Comparator<Region> BY_ID_DESC = (a, b) -> Long.compare(b.id, a.id);
    private static final Comparator<Region> BY_WORK_DESC = (a, b) -> Integer.compare(b.workScore, a.workScore);

    private static int estimateWork(Region r) {
        return (r.entityTickQueue.size() << 2)
                + (r.blockEntityTickQueue.size() << 1)
                + r.scheduledWork().size()
                + r.randomTickQueue.size()
                + r.inbox.size()
                + r.dirty.size()
                + r.chunks.size();
    }

    private final RegionEngine engine;
    private final RegionSplit split;
    private final LongConsumer dirtyRunner;
    private RegionScheduler scheduler;
    private final ArrayList<Region> parallelBuf = new ArrayList<>();
    private final ArrayList<Region> activeBatchBuf = new ArrayList<>();
    private final ArrayList<Region> dueBuf = new ArrayList<>();
    private final ArrayList<Region> stageBuf = new ArrayList<>();
    private final ArrayList<Region> stageTmp = new ArrayList<>();
    private int stageEpoch;

    public long ticks;
    public long merges;
    public long tasksRun;
    public long gateBusy;
    public long budgetHits;
    public long passLimitHits;
    public int lastPasses;

    public RegionDriver(RegionEngine engine, RegionSplit split, LongConsumer dirtyRunner) {
        this.engine = engine;
        this.split = split;
        this.dirtyRunner = dirtyRunner;
    }

    public RegionEngine engine() {
        return engine;
    }

    public void tick(long gameTime) {
        if (!engine.isLive()) {
            engine.bindMainThread(Thread.currentThread());
            engine.markLive();
            LOGGER.info("[MT_Region] driver bắt đầu chạy trên thread {} (gameTime {})", Thread.currentThread().getName(), gameTime);
        }
        engine.resetActing();
        engine.setTick(gameTime);
        flushPhases(); // an toàn: không để việc tick còn sót trong hàng đợi khi gộp/tách ở cuối tick
        engine.runDeferred();
        engine.flushDirtyOut();
        ticks++;

        int pass = runActivePasses(MAX_PASSES);
        lastPasses = pass;
        if (pass == MAX_PASSES && !engine.active.isEmpty()) {
            passLimitHits++;
        }

        // endOfTick: chỉ region đang theo dõi và đã đến hạn wakeAt (hoặc có splitCheck).
        if (!engine.watch.isEmpty()) {
            List<Region> due = dueBuf;
            due.clear();
            for (Region r : engine.watch) {
                if (r.splitCheck || r.wakeAt <= gameTime) {
                    due.add(r);
                }
            }
            if (!due.isEmpty()) {
                due.sort(BY_ID_DESC);
                for (Region r : due) {
                    engine.setActing(r);
                    try {
                        split.endOfTick(r, gameTime);
                        r.wakeAt = gameTime + END_OF_TICK_INTERVAL;
                    } catch (Throwable t) {
                        engine.metrics.taskFailed.increment();
                        t.printStackTrace();
                    } finally {
                        engine.resetActing();
                    }
                }
                engine.flushDirtyOut();
            }
        }
        if (RegionEngine.MULTI_THREAD_ENABLED) {
            for (Region r : engine.table.values()) {
                r.ghostOverlay.clear();
            }
        }
        if (engine.active.isEmpty()) {
            engine.pendingNeighbor.set(0); // không còn inbox nào chờ: tự chữa bộ đếm lệch do task bị bỏ
        }
        if (ticks % 1200 == 0) {
            LOGGER.info("[MT_Region] {}", stats());
        }
        if (VERIFY_ENABLED && ticks % 200 == 0) {
            List<String> violations = RegionDiagnostics.verify(engine);
            if (!violations.isEmpty()) {
                LOGGER.warn("[MT_Region] Diagnostics phát hiện {} vi phạm: {}", violations.size(), violations);
            }
        }
    }

    /**
     * Một BARRIER cho cả stage thay vì một barrier cho mỗi pha / mỗi lần drain.
     * Mỗi region có việc chạy trọn phần của mình trên worker, liền một mạch:
     * <ul>
     *   <li>STAGE_PRE: scheduled tick, random tick, rồi rút inbox.</li>
     *   <li>STAGE_POST: rút inbox (hệ quả của block events), entity, block entity, rồi rút inbox.</li>
     * </ul>
     * Region đang chờ gộp (pendingForward) chỉ chạy hàng đợi tick, phần inbox của nó để pass activate cuối tick xử lý.
     * Việc chéo region còn dở sau stage vẫn nằm trong {@code engine.active} và được rút ở cuối tick.
     */
    public void runStage(int stage) {
        if (!engine.isLive() || !RegionEngine.MULTI_THREAD_ENABLED) {
            return;
        }
        final int p0 = stage == STAGE_PRE ? RegionEngine.PHASE_SCHEDULED : RegionEngine.PHASE_ENTITY;
        final int p1 = stage == STAGE_PRE ? RegionEngine.PHASE_RANDOM : RegionEngine.PHASE_BLOCK_ENTITY;
        engine.resetActing();
        engine.exchangeBorders(); // chuyển bản ghi chéo biên của stage trước sang region đích (một stage trễ, cố định)
        final int epoch = ++stageEpoch;
        stageBuf.clear();
        // 1. region có hàng đợi tick trong các pha của stage
        collectPhaseRegions(p0, p1, epoch);
        // 2. region đang có inbox chờ (trừ region đang chờ gộp: để activate ở cuối tick)
        Iterator<Region> it = engine.active.iterator();
        while (it.hasNext()) {
            Region r = it.next();
            if (r.closed || r.state != RegionState.ACTIVE) {
                continue;
            }
            Region pf = r.pendingForward.get();
            if (pf != null && pf != Region.RETIRING) {
                continue;
            }
            it.remove();
            addToStage(r, epoch);
        }
        // 3. region có bản ghi chéo biên chờ chạy (chỉ cần stage, không cần thêm pass cuối tick)
        engine.takeBorderRegions(stageTmp);
        for (int i = 0; i < stageTmp.size(); i++) {
            Region r = stageTmp.get(i);
            if (r.closed) {
                continue;
            }
            Region pf = r.pendingForward.get();
            if (r.state != RegionState.ACTIVE || (pf != null && pf != Region.RETIRING)) {
                engine.keepBorderPending(r);
                continue;
            }
            addToStage(r, epoch);
        }
        stageTmp.clear();
        if (!stageBuf.isEmpty()) {
            runStageBatch(r -> runRegionStage(r, p0, p1));
        }
    }

    /**
     * Việc tick còn sót trong hàng đợi (xếp sau STAGE_POST, hoặc engine vừa live giữa tick): chạy hết trước khi
     * gộp/tách ở cuối tick. Dùng chung đường gom và chạy batch với {@link #runStage}, nhưng không rút inbox/biên.
     */
    private void flushPhases() {
        if (!engine.isLive() || !RegionEngine.MULTI_THREAD_ENABLED) {
            return;
        }
        engine.resetActing();
        stageBuf.clear();
        collectPhaseRegions(0, RegionEngine.PHASE_COUNT - 1, ++stageEpoch);
        if (!stageBuf.isEmpty()) {
            runStageBatch(r -> runRegionPhases(r, 0, RegionEngine.PHASE_COUNT - 1));
        }
    }

    /**
     * Gom vào stageBuf mọi region có hàng đợi tick trong các pha [p0, p1]. Region đang đóng (không nên xảy ra) chạy
     * tại chỗ trên Main để không mất tick.
     */
    private void collectPhaseRegions(int p0, int p1, int epoch) {
        for (int p = p0; p <= p1; p++) {
            engine.takePhase(p, stageTmp);
            for (int i = 0; i < stageTmp.size(); i++) {
                Region r = stageTmp.get(i);
                if (r.closed || r.state != RegionState.ACTIVE) {
                    runPhaseBody(r, p);
                } else {
                    addToStage(r, epoch);
                }
            }
        }
        stageTmp.clear();
    }

    /** Thêm region vào batch của stage nếu stage này chưa gom nó. */
    private void addToStage(Region r, int epoch) {
        if (r.stageEpoch != epoch) {
            r.stageEpoch = epoch;
            stageBuf.add(r);
        }
    }

    /** Chạy stageBuf song song (việc nặng trước), rồi Main áp ghi cấp level và đẩy dirty. */
    private void runStageBatch(Consumer<Region> work) {
        if (stageBuf.size() > 1) {
            for (int i = 0; i < stageBuf.size(); i++) {
                Region r = stageBuf.get(i);
                r.workScore = estimateWork(r); // tính một lần mỗi region thay vì trong từng lần so sánh
            }
            stageBuf.sort(BY_WORK_DESC);
        }
        scheduler().runParallelBatch(stageBuf, work);
        clearGhosts(stageBuf);
        stageBuf.clear();
        LevelWriteBuffer.flush(engine);
        engine.entityCrossBuffer.flush(engine);
        engine.flushDirtyOut();
    }

    /**
     * Ghost overlay là ảnh chụp trạng thái lúc BẮT ĐẦU một barrier, chỉ để worker khác đọc nhất quán trong LÚC barrier
     * đang chạy. Sau barrier mọi ghi đã hoàn tất và hiển thị, nên phải xóa ngay. Giữ tới cuối tick (như trước) làm
     * bản ghi chéo biên giao ở stage kế trong cùng tick đọc phải trạng thái cũ, và redstone chéo chunk bị mất tín hiệu.
     */
    private static void clearGhosts(List<Region> batch) {
        if (!RegionEngine.MULTI_THREAD_ENABLED) {
            return;
        }
        for (int i = 0; i < batch.size(); i++) {
            batch.get(i).ghostOverlay.clear();
        }
    }

    /** Barrier multiblock: dùng lại scheduler, bộ đệm ghi và chuyển dirty của stage thường. */
    void runMultiblockBatch(List<Region> regions, Consumer<Region> work) {
        engine.resetActing();
        stageBuf.clear();
        stageBuf.addAll(regions);
        runStageBatch(r -> {
            engine.setActing(r);
            try {
                work.accept(r);
                runRegionWork(r);
            } finally {
                engine.resetActing();
            }
        });
    }

    /** Chạy trên worker: toàn bộ phần việc của một region trong một stage. */
    private void runRegionStage(Region r, int p0, int p1) {
        Region pf = r.pendingForward.get();
        boolean merging = pf != null && pf != Region.RETIRING;
        engine.setActing(r);
        try {
            if (!merging) {
                engine.drainBorderIn(r); // bản ghi chéo biên của stage trước chạy trước mọi việc khác
            }
            if (p0 == RegionEngine.PHASE_ENTITY && !merging) {
                runRegionWork(r); // hệ quả của block events phải áp trước khi entity chạy
            }
            for (int p = p0; p <= p1; p++) {
                runPhaseBody(r, p);
            }
            if (!merging) {
                runRegionWork(r); // hệ quả của chính stage này (neighbor update, dirty...)
            }
        } finally {
            engine.resetActing();
        }
    }

    /** Chạy trên worker: chỉ hàng đợi tick của các pha [p0, p1], không rút inbox/biên. */
    private void runRegionPhases(Region r, int p0, int p1) {
        engine.setActing(r);
        try {
            for (int p = p0; p <= p1; p++) {
                runPhaseBody(r, p);
            }
        } finally {
            engine.resetActing();
        }
    }

    /** Thân của một pha cho một region (caller đã setActing, trừ khi region đã đóng và chạy tại chỗ trên Main). */
    private void runPhaseBody(Region r, int phase) {
        switch (phase) {
            case RegionEngine.PHASE_SCHEDULED -> runScheduled(r);
            case RegionEngine.PHASE_RANDOM -> runRandom(r);
            case RegionEngine.PHASE_ENTITY -> runEntities(r);
            default -> runBlockEntities(r);
        }
    }

    private void runScheduled(Region r) {
        List<Runnable> work = r.scheduledWork();
        if (work.isEmpty()) {
            return;
        }
        for (int i = 0; i < work.size(); i++) {
            runPhaseTask(work.get(i), r);
        }
        work.clear();
    }

    private void runRandom(Region r) {
        if (r.randomTickQueue.isEmpty()) {
            return;
        }
        int n = r.randomTickQueue.size();
        int speed = r.randomTickSpeed;
        for (int i = 0; i < n; i++) {
            LevelChunk chunk = r.randomTickQueue.get(i);
            try {
                if (chunk.getLevel() instanceof ServerLevel sl) {
                    sl.tickChunk(chunk, speed);
                }
            } catch (Throwable ex) {
                recordPhaseFailure(r, ex);
            }
        }
        r.randomTickQueue.clear();
    }

    private void runEntities(Region r) {
        if (r.entityTickQueue.isEmpty()) {
            return;
        }
        RegionScheduler.RegionWorkerThread wt = (Thread.currentThread() instanceof RegionScheduler.RegionWorkerThread w) ? w : null;
        int n = r.entityTickQueue.size();
        for (int i = 0; i < n; i++) {
            Entity e = r.entityTickQueue.get(i);
            long ck = r.entityTickChunks.getLong(i);
            if (e.isRemoved()) {
                continue;
            }
            if (wt != null) {
                wt.currentTickingEntity = e;
            }
            try {
                r.trackEntity(e.getId(), ck);
                if (e.level() instanceof ServerLevel sl) {
                    sl.tickNonPassenger(e);
                }
            } catch (Throwable ex) {
                recordPhaseFailure(r, ex);
            } finally {
                if (wt != null) {
                    wt.currentTickingEntity = null;
                }
            }
        }
        r.entityTickQueue.clear();
        r.entityTickChunks.clear();
    }

    private void runBlockEntities(Region r) {
        if (r.blockEntityTickQueue.isEmpty()) {
            return;
        }
        int n = r.blockEntityTickQueue.size();
        for (int i = 0; i < n; i++) {
            TickingBlockEntity ticker = r.blockEntityTickQueue.get(i);
            if (ticker.isRemoved()) {
                continue;
            }
            try {
                ticker.tick();
            } catch (Throwable ex) {
                recordPhaseFailure(r, ex);
            }
        }
        r.blockEntityTickQueue.clear();
    }

    /** Đếm lỗi theo (loại exception + frame trên cùng) để chỉ in stack trace đầy đủ một lần cho mỗi kiểu lỗi. */
    private final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong> failureCounts =
            new java.util.concurrent.ConcurrentHashMap<>();

    private void runPhaseTask(Runnable t, Region r) {
        try {
            t.run();
        } catch (Throwable ex) {
            recordPhaseFailure(r, ex);
        }
    }

    private void recordPhaseFailure(Region r, Throwable ex) {
        engine.metrics.taskFailed.increment();
        StackTraceElement[] st = ex.getStackTrace();
        String key = ex.getClass().getName() + "@" + (st.length > 0 ? st[0] : "?");
        long n = failureCounts.computeIfAbsent(key, k -> new java.util.concurrent.atomic.AtomicLong()).incrementAndGet();
        if (n == 1) {
            LOGGER.error("[MT_Region] tick task lỗi (lần đầu của kiểu lỗi này, region {})", r.id, ex);
        } else if (n % 1000 == 0) {
            LOGGER.error("[MT_Region] tick task lỗi lặp lại {} lần: {}", n, key);
        }
    }

    /** Dừng worker pool (gọi khi server dừng). */
    public void shutdown() {
        RegionScheduler s = scheduler;
        scheduler = null;
        if (s != null) {
            s.shutdown();
        }
        engine.clearAll();
    }

    private RegionScheduler scheduler() {
        RegionScheduler s = scheduler;
        if (s == null) {
            int threads = Integer.getInteger("mt_region.threads", Math.max(2, Runtime.getRuntime().availableProcessors() / 2));
            s = new RegionScheduler(engine, this::runRegionWork, threads);
            scheduler = s;
        }
        return s;
    }

    private int runActivePasses(int maxPasses) {
        int pass = 0;
        for (; pass < maxPasses; pass++) {
            takeActive(activeBatchBuf);
            if (activeBatchBuf.isEmpty()) {
                break;
            }
            activeBatchBuf.sort(BY_ID_DESC);
            if (RegionEngine.MULTI_THREAD_ENABLED) {
                // Main: chỉ gộp (activate) region có pendingForward. Phần còn lại giao hết cho worker.
                parallelBuf.clear();
                for (int i = 0; i < activeBatchBuf.size(); i++) {
                    Region r = activeBatchBuf.get(i);
                    if (r.closed || r.state != RegionState.ACTIVE) {
                        continue;
                    }
                    Region pf = r.pendingForward.get();
                    if (pf != null && pf != Region.RETIRING) {
                        if (engine.activate(r)) {
                            merges++;
                        } else {
                            gateBusy++;
                            engine.active.add(r);
                        }
                    } else {
                        parallelBuf.add(r);
                    }
                }
                activeBatchBuf.clear();
                if (!parallelBuf.isEmpty()) {
                    scheduler().runParallelBatch(parallelBuf);
                    clearGhosts(parallelBuf);
                    parallelBuf.clear();
                    LevelWriteBuffer.flush(engine);
                    engine.entityCrossBuffer.flush(engine);
                }
            } else {
                for (int i = 0; i < activeBatchBuf.size(); i++) {
                    process(activeBatchBuf.get(i));
                }
                activeBatchBuf.clear();
            }
            engine.flushDirtyOut();
        }
        return pass;
    }

    private void takeActive(List<Region> out) {
        out.clear();
        Iterator<Region> it = engine.active.iterator();
        while (it.hasNext()) {
            out.add(it.next());
            it.remove();
        }
    }

    private void process(Region r) {
        if (r.closed || r.state != RegionState.ACTIVE) {
            return;
        }
        Region pf = r.pendingForward.get();
        if (pf != null && pf != Region.RETIRING) {
            if (engine.activate(r)) {
                merges++;
                return;
            }
            gateBusy++;
            engine.active.add(r); // còn region đang chờ gộp vào r: thử lại pass sau
        }
        int n = engine.drainInbox(r, DRAIN_BUDGET);
        tasksRun += n;
        drainDirty(r);
        if (!r.inbox.isEmpty() || !r.pendingChunkInboxes.isEmpty()) {
            budgetHits++;
            engine.active.add(r);
        }
    }

    /** Chạy inbox + dirty cho một region (dùng chung cho cả Main-thread và worker song song). */
    private void runRegionWork(Region r) {
        engine.drainInbox(r, DRAIN_BUDGET);
        drainDirty(r);
        if (!r.inbox.isEmpty() || !r.pendingChunkInboxes.isEmpty()) {
            engine.active.add(r);
        }
    }

    private void drainDirty(Region r) {
        if (r.dirty.isEmpty() || r.closed) {
            return;
        }
        long[] batch = new long[Math.min(r.dirty.size(), DIRTY_BUDGET)];
        int n = 0;
        var it = r.dirty.iterator();
        while (it.hasNext() && n < batch.length) {
            batch[n++] = it.nextLong();
            it.remove();
        }
        Region prev = engine.acting();
        engine.setActing(r);
        try {
            for (int i = 0; i < n; i++) {
                try {
                    dirtyRunner.accept(batch[i]);
                    engine.metrics.dirtyDrained.increment();
                } catch (Throwable t) {
                    engine.metrics.taskFailed.increment();
                    t.printStackTrace();
                }
            }
        } finally {
            engine.setActing(prev);
        }
        if (!r.dirty.isEmpty()) {
            engine.active.add(r);
        }
    }

    public String stats() {
        int maxChunks = 0;
        int multi = 0;
        int edges = 0;
        int dirty = 0;
        int entities = 0;
        int crossLinked = 0;
        for (Region r : engine.table.values()) {
            int c = r.chunks.size();
            if (c > maxChunks) {
                maxChunks = c;
            }
            if (c > 1) {
                multi++;
            }
            edges += r.edges.size();
            dirty += r.dirty.size();
            entities += r.entityChunks.size();
            if (r.crossLinked) {
                crossLinked++;
            }
        }
        return "ticks=" + ticks
                + " regions=" + engine.table.size()
                + " multiChunk=" + multi
                + " maxChunks=" + maxChunks
                + " crossLinked=" + crossLinked
                + " edges=" + edges
                + " dirty=" + dirty
                + " entities=" + entities
                + " entries=" + engine.chunkIndex.entries().size()
                + " merges=" + merges
                + " tasks=" + tasksRun
                + " gateBusy=" + gateBusy
                + " budgetHits=" + budgetHits
                + " passLimit=" + passLimitHits
                + " lastPasses=" + lastPasses
                + " pendingNeighbor=" + engine.pendingNeighbor.get();
    }
}
