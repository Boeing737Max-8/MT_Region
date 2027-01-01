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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * Điều phối region mỗi tick của level (sau vanilla tick).
 *
 * <p>
 * Main chỉ làm việc cấu trúc (activate/gộp, flushDirtyOut, endOfTick/tách).
 * Phần thân task của region
 * (drainInbox, drainDirty) LUÔN chạy trên worker của {@link RegionScheduler},
 * kể cả khi batch chỉ có 1 region.
 * Không còn đường nào đẩy việc ngược về Main. Chỉ khi tắt multi-thread
 * (-Dmt_region.singleThread=true)
 * thì mới chạy tuần tự trên Main để debug.
 *
 * <p>
 * Một lượt: nhiều pass (loser id lớn trước winner id nhỏ, để batch vừa nộp được
 * áp ngay trong tick);
 * mỗi region: activate (nếu có pendingForward), drainInbox, drainDirty. Cuối
 * tick: endOfTick (nhả cạnh, tách).
 */
public final class RegionDriver {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final int MAX_PASSES = 16;
    /** Stage 1 của tick: scheduled + random + inbox, chạy trước runBlockEvents. */
    public static final int STAGE_PRE = 0;
    /**
     * Stage 2 của tick: inbox + entity + block entity + inbox, chạy khi
     * tickBlockEntities kết thúc.
     */
    public static final int STAGE_POST = 1;
    public static final int DRAIN_BUDGET = 50_000;
    public static final int DIRTY_BUDGET = 2048;
    public static final int ENTITY_SHARD_THRESHOLD = Integer.getInteger("mt_region.shardThreshold",
            Integer.getInteger("mt_region.entityShardThreshold", 64));
    private static final int WHEEL_SIZE = 64;
    private static final int WHEEL_MASK = WHEEL_SIZE - 1;
    private static final long END_OF_TICK_INTERVAL = 15L;
    private static final boolean VERIFY_ENABLED = Boolean.getBoolean("mt_region.verify");

    private static final Comparator<Region> BY_ID_DESC = (a, b) -> Long.compare(b.id, a.id);

    private final RegionEngine engine;
    private final RegionSplit split;
    private final LongConsumer dirtyRunner;
    private RegionScheduler scheduler;
    private final ArrayList<Region> parallelBuf = new ArrayList<>();
    private final ArrayList<Region> activeBatchBuf = new ArrayList<>();
    private final ArrayList<Region> dueBuf = new ArrayList<>();
    /** Timing Wheel 64 ô cho endOfTick: mỗi tick Main chỉ rút 1 ô O(1) thay vì quét toàn bộ watch. */
    @SuppressWarnings("unchecked")
    private final ArrayList<Region>[] watchWheel = new ArrayList[WHEEL_SIZE];
    private final AtomicBoolean statsVtRunning = new AtomicBoolean();
    private final AtomicBoolean f3VtRunning = new AtomicBoolean();
    private final AtomicBoolean verifyVtRunning = new AtomicBoolean();
    private final ArrayList<Region> stageBuf = new ArrayList<>();
    private final ArrayList<Region> stageTmp = new ArrayList<>();
    private final ArrayList<Region> shardedScheduledBuf = new ArrayList<>();
    private final ArrayList<Region> shardedEntityBuf = new ArrayList<>();
    private final ArrayList<Region> shardedBlockEntityBuf = new ArrayList<>();
    private int stageEpoch;

    public long ticks;
    public long merges;
    public long tasksRun;
    public long gateBusy;
    public long budgetHits;
    public long passLimitHits;
    public int lastPasses;

    // Cửa sổ trượt 10 tick cho F3 Debug Overlay (chỉ cập nhật khi F3 đang mở, chi
    // phí ~0 khi đóng).
    private static final int F3_WINDOW_TICKS = 10;
    private volatile long lastF3ReadNanos;
    private volatile String[] f3Lines = new String[0];
    private long prevWallNs;
    private long prevCritNs;
    private long prevBusyNs;
    private long prevWorkers;
    private long prevBarriers;
    private long prevRegions;
    private long prevRouted;
    private long prevBorderDrained;
    private long prevF3Tick;

    public RegionDriver(RegionEngine engine, RegionSplit split, LongConsumer dirtyRunner) {
        this.engine = engine;
        this.split = split;
        this.dirtyRunner = dirtyRunner;
        for (int i = 0; i < WHEEL_SIZE; i++) {
            this.watchWheel[i] = new ArrayList<>();
        }
    }

    public RegionEngine engine() {
        return engine;
    }

    public void tick(long gameTime) {
        if (!engine.isLive()) {
            engine.bindMainThread(Thread.currentThread());
            engine.markLive();
            LOGGER.info("[MT_Region] driver bắt đầu chạy trên thread {} (gameTime {})",
                    Thread.currentThread().getName(), gameTime);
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

        // endOfTick qua Timing Wheel 64 ô: chỉ rút các region mới từ engine.watch rồi xử lý đúng 1 ô O(1).
        if (!engine.watch.isEmpty()) {
            Iterator<Region> wit = engine.watch.iterator();
            while (wit.hasNext()) {
                Region r = wit.next();
                wit.remove();
                if (r.closed || r.state != RegionState.ACTIVE || (!r.splitCheck && r.edges.size() == 0)) {
                    continue;
                }
                long targetTick = r.splitCheck ? (gameTime + 1L) : Math.max(gameTime, r.wakeAt);
                watchWheel[(int) (targetTick & WHEEL_MASK)].add(r);
            }
        }
        ArrayList<Region> bucket = watchWheel[(int) (gameTime & WHEEL_MASK)];
        if (!bucket.isEmpty()) {
            List<Region> due = dueBuf;
            due.clear();
            due.addAll(bucket);
            bucket.clear();
            due.sort(BY_ID_DESC);
            for (int i = 0, n = due.size(); i < n; i++) {
                Region r = due.get(i);
                if (r.closed || r.state != RegionState.ACTIVE || (!r.splitCheck && r.edges.size() == 0)) {
                    continue;
                }
                if (!r.splitCheck && r.wakeAt > gameTime) {
                    watchWheel[(int) (r.wakeAt & WHEEL_MASK)].add(r);
                    continue;
                }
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
                if (!r.closed && r.state == RegionState.ACTIVE && (r.splitCheck || r.edges.size() > 0)) {
                    long nextTick = r.splitCheck ? (gameTime + 1L) : r.wakeAt;
                    watchWheel[(int) (nextTick & WHEEL_MASK)].add(r);
                }
            }
            due.clear();
            engine.flushDirtyOut();
        }
        if (engine.active.isEmpty() && !engine.hasBorderPending()) {
            engine.pendingNeighbor.set(0); // không còn inbox hay bản ghi biên nào chờ: tự chữa bộ đếm lệch do task bị
                                           // bỏ
        }
        // Đẩy 3 việc vặt (stats, F3, diagnostics verify) sang Virtual Thread để Main không khựng vì duyệt table / format log.
        if (ticks % 1200 == 0 && statsVtRunning.compareAndSet(false, true)) {
            Thread.ofVirtual().name("MT-Region-VT-Stats").start(() -> {
                try {
                    LOGGER.info("[MT_Region] {}", stats());
                } catch (Throwable t) {
                    LOGGER.debug("[MT_Region] stats VT lỗi", t);
                } finally {
                    statsVtRunning.set(false);
                }
            });
        }
        if (ticks % F3_WINDOW_TICKS == 0
                && (ticks == F3_WINDOW_TICKS || (System.nanoTime() - lastF3ReadNanos) < 2_000_000_000L)
                && f3VtRunning.compareAndSet(false, true)) {
            Thread.ofVirtual().name("MT-Region-VT-F3").start(() -> {
                try {
                    updateF3Lines();
                } catch (Throwable t) {
                    LOGGER.debug("[MT_Region] F3 VT lỗi", t);
                } finally {
                    f3VtRunning.set(false);
                }
            });
        }
        if (VERIFY_ENABLED && ticks % 200 == 0 && verifyVtRunning.compareAndSet(false, true)) {
            Thread.ofVirtual().name("MT-Region-VT-Verify").start(() -> {
                try {
                    List<String> violations = RegionDiagnostics.verify(engine);
                    if (!violations.isEmpty()) {
                        LOGGER.warn("[MT_Region] Diagnostics phát hiện {} vi phạm: {}", violations.size(), violations);
                    }
                } catch (Throwable t) {
                    LOGGER.debug("[MT_Region] verify VT lỗi", t);
                } finally {
                    verifyVtRunning.set(false);
                }
            });
        }
    }

    /**
     * Một BARRIER cho cả stage thay vì một barrier cho mỗi pha / mỗi lần drain.
     * Mỗi region có việc chạy trọn phần của mình trên worker, liền một mạch:
     * <ul>
     * <li>STAGE_PRE: scheduled tick, random tick, rồi rút inbox.</li>
     * <li>STAGE_POST: rút inbox (hệ quả của block events), entity, block entity,
     * rồi rút inbox.</li>
     * </ul>
     * Region đang chờ gộp (pendingForward) chỉ chạy hàng đợi tick, phần inbox của
     * nó để pass activate cuối tick xử lý.
     * Việc chéo region còn dở sau stage vẫn nằm trong {@code engine.active} và được
     * rút ở cuối tick.
     */
    public void runStage(int stage) {
        if (!engine.isLive() || !RegionEngine.MULTI_THREAD_ENABLED) {
            return;
        }
        final int p0 = stage == STAGE_PRE ? RegionEngine.PHASE_SCHEDULED : RegionEngine.PHASE_ENTITY;
        final int p1 = stage == STAGE_PRE ? RegionEngine.PHASE_RANDOM : RegionEngine.PHASE_BLOCK_ENTITY;
        engine.resetActing();
        engine.exchangeBorders(); // chuyển bản ghi chéo biên của stage trước sang region đích (một stage trễ, cố
                                  // định)
        final int epoch = ++stageEpoch;
        stageBuf.clear();
        // 1. region có hàng đợi tick trong các pha của stage
        collectPhaseRegions(p0, p1, epoch);
        // 2. region đang có inbox chờ (trừ region đang chờ gộp: để activate ở cuối
        // tick)
        Iterator<Region> it = engine.active.iterator();
        while (it.hasNext()) {
            Region r = it.next();
            if (r.closed || r.state != RegionState.ACTIVE) {
                it.remove();
                continue;
            }
            Region pf = r.pendingForward.get();
            if (pf != null && pf != Region.RETIRING) {
                continue;
            }
            it.remove();
            addToStage(r, epoch);
        }
        // 3. region có bản ghi chéo biên chờ chạy (chỉ cần stage, không cần thêm pass
        // cuối tick)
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
            // [TEMP DISABLED] Hotspot Sharding tạm tắt theo yêu cầu: không chẻ region ra
            // nhiều worker nữa.
            /*
             * shardedScheduledBuf.clear();
             * shardedEntityBuf.clear();
             * shardedBlockEntityBuf.clear();
             * for (int i = 0; i < stageBuf.size(); i++) {
             * Region r = stageBuf.get(i);
             * if (r.closed || r.state != RegionState.ACTIVE) {
             * continue;
             * }
             * if (p0 <= RegionEngine.PHASE_SCHEDULED && p1 >= RegionEngine.PHASE_SCHEDULED
             * && r.scheduledWork().size() >= ENTITY_SHARD_THRESHOLD) {
             * shardedScheduledBuf.add(r);
             * }
             * if (p0 <= RegionEngine.PHASE_ENTITY && p1 >= RegionEngine.PHASE_ENTITY
             * && r.entityTickQueue.size() >= ENTITY_SHARD_THRESHOLD) {
             * shardedEntityBuf.add(r);
             * }
             * if (p0 <= RegionEngine.PHASE_BLOCK_ENTITY && p1 >=
             * RegionEngine.PHASE_BLOCK_ENTITY
             * && r.blockEntityTickQueue.size() >= ENTITY_SHARD_THRESHOLD) {
             * shardedBlockEntityBuf.add(r);
             * }
             * }
             */
            if (stage == STAGE_POST) {
                engine.entitySnapshots.captureStage(stageBuf);
            }
            engine.setInStageScheduler(scheduler()::scheduleInStage);
            try {
                runStageBatchDynamic(r -> runRegionStage(r, p0, p1, epoch));
            } finally {
                engine.setInStageScheduler(null);
            }
            /*
             * boolean ranSharded = false;
             * if (!shardedScheduledBuf.isEmpty()) {
             * for (int i = 0; i < shardedScheduledBuf.size(); i++) {
             * runShardedScheduled(shardedScheduledBuf.get(i));
             * }
             * shardedScheduledBuf.clear();
             * ranSharded = true;
             * }
             * if (!shardedEntityBuf.isEmpty()) {
             * for (int i = 0; i < shardedEntityBuf.size(); i++) {
             * runShardedEntities(shardedEntityBuf.get(i));
             * }
             * shardedEntityBuf.clear();
             * ranSharded = true;
             * }
             * if (!shardedBlockEntityBuf.isEmpty()) {
             * for (int i = 0; i < shardedBlockEntityBuf.size(); i++) {
             * runShardedBlockEntities(shardedBlockEntityBuf.get(i));
             * }
             * shardedBlockEntityBuf.clear();
             * ranSharded = true;
             * }
             * if (ranSharded) {
             * LevelWriteBuffer.flush(engine);
             * engine.entityCrossBuffer.flush(engine);
             * engine.flushDirtyOut();
             * }
             */
        }
    }

    /**
     * Việc tick còn sót trong hàng đợi (xếp sau STAGE_POST, hoặc engine vừa live
     * giữa tick): chạy hết trước khi
     * gộp/tách ở cuối tick. Dùng chung đường gom và chạy batch với
     * {@link #runStage}, nhưng không rút inbox/biên.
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
     * Gom vào stageBuf mọi region có hàng đợi tick trong các pha [p0, p1]. Region
     * đang đóng (không nên xảy ra) chạy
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

    /**
     * Chạy stageBuf song song (RegionScheduler tự ưu tiên region nặng trước), rồi
     * Main áp ghi cấp level và đẩy dirty.
     */
    private void runStageBatch(Consumer<Region> work) {
        try {
            scheduler().runParallelBatch(engine, stageBuf, work);
        } finally {
            clearGhosts(stageBuf);
            stageBuf.clear();
            LevelWriteBuffer.flush(engine);
            engine.entityCrossBuffer.flush(engine);
            engine.flushDirtyOut();
        }
    }

    /**
     * Chạy stageBuf theo mô hình actor động (cho phép đánh thức region ngay trong
     * stage khi có tin nhắn đọc/trả lời).
     */
    private void runStageBatchDynamic(Consumer<Region> work) {
        try {
            scheduler().runDynamicBatch(engine, stageBuf, work);
        } finally {
            clearGhosts(stageBuf);
            stageBuf.clear();
            LevelWriteBuffer.flush(engine);
            engine.entityCrossBuffer.flush(engine);
            engine.flushDirtyOut();
        }
    }

    /**
     * Ghost overlay là ảnh chụp trạng thái lúc BẮT ĐẦU một barrier, chỉ để worker
     * khác đọc nhất quán trong LÚC barrier
     * đang chạy. Sau barrier mọi ghi đã hoàn tất và hiển thị, nên phải xóa ngay.
     * Giữ tới cuối tick (như trước) làm
     * bản ghi chéo biên giao ở stage kế trong cùng tick đọc phải trạng thái cũ, và
     * redstone chéo chunk bị mất tín hiệu.
     */
    private void clearGhosts(List<Region> batch) {
        if (!RegionEngine.MULTI_THREAD_ENABLED) {
            return;
        }
        for (int i = 0; i < batch.size(); i++) {
            batch.get(i).ghostOverlay.clear();
        }
        if (!engine.touchedGhosts.isEmpty()) {
            for (Region r : engine.touchedGhosts) {
                r.ghostOverlay.clear();
            }
            engine.touchedGhosts.clear();
        }
    }

    /**
     * Barrier multiblock: dùng lại scheduler, bộ đệm ghi và chuyển dirty của stage
     * thường.
     */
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

    /**
     * Chạy trên worker: lần đầu chạy đủ pha của stage, lần đánh thức lại trong
     * stage chỉ rút inbox.
     */
    private void runRegionStage(Region r, int p0, int p1, int epoch) {
        Region pf = r.pendingForward.get();
        boolean merging = pf != null && pf != Region.RETIRING;
        boolean firstInStage = (r.stagePhaseEpoch != epoch);
        if (firstInStage) {
            r.stagePhaseEpoch = epoch;
        }
        engine.setActing(r);
        try {
            if (firstInStage) {
                if (!merging) {
                    engine.drainBorderIn(r); // bản ghi chéo biên của stage trước chạy trước mọi việc khác
                }
                if (p0 == RegionEngine.PHASE_ENTITY && !merging) {
                    runRegionWork(r); // hệ quả của block events phải áp trước khi entity chạy
                }
                for (int p = p0; p <= p1; p++) {
                    runPhaseBody(r, p);
                }
            }
            if (!merging) {
                runRegionWork(r); // hệ quả của chính stage này (neighbor update, dirty, hoặc tin nhắn inStage
                                  // mới)
            }
        } finally {
            engine.resetActing();
        }
    }

    /**
     * Chạy trên worker: chỉ hàng đợi tick của các pha [p0, p1], không rút
     * inbox/biên.
     */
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

    /**
     * Thân của một pha cho một region (caller đã setActing, trừ khi region đã đóng
     * và chạy tại chỗ trên Main).
     */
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
        /*
         * if (RegionEngine.MULTI_THREAD_ENABLED && work.size() >=
         * ENTITY_SHARD_THRESHOLD
         * && Thread.currentThread() instanceof RegionScheduler.RegionWorkerThread) {
         * return;
         * }
         */
        for (int i = 0; i < work.size(); i++) {
            runPhaseTask(work.get(i), r);
        }
        work.clear();
    }

    /** Chẻ scheduledWork hotspot ra toàn bộ worker pool. */
    private void runShardedScheduled(Region r) {
        List<Runnable> work = r.scheduledWork();
        int n = work.size();
        if (n == 0 || r.closed || r.state != RegionState.ACTIVE) {
            return;
        }
        r.entitySharded = true;
        try {
            scheduler().runShardedIndexBatch(n, idx -> {
                engine.setActing(r);
                try {
                    runPhaseTask(work.get(idx), r);
                } finally {
                    engine.resetActing();
                }
            });
        } finally {
            r.entitySharded = false;
            r.ghostOverlay.clear();
            work.clear();
        }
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
        /*
         * // Region hotspot (>= ENTITY_SHARD_THRESHOLD) được chẻ ra toàn bộ pool sau
         * runStageBatchDynamic.
         * if (RegionEngine.MULTI_THREAD_ENABLED && r.entityTickQueue.size() >=
         * ENTITY_SHARD_THRESHOLD
         * && Thread.currentThread() instanceof RegionScheduler.RegionWorkerThread) {
         * return;
         * }
         */
        RegionScheduler.RegionWorkerThread wt = (Thread.currentThread() instanceof RegionScheduler.RegionWorkerThread w)
                ? w
                : null;
        int n = r.entityTickQueue.size();
        for (int i = 0; i < n; i++) {
            tickSingleEntity(r, i, wt);
        }
        r.entityTickQueue.clear();
        r.entityTickChunks.clear();
    }

    /**
     * Chẻ một region có >= ENTITY_SHARD_THRESHOLD entity ra chạy song song trên
     * toàn bộ worker pool.
     */
    private void runShardedEntities(Region r) {
        int n = r.entityTickQueue.size();
        if (n == 0 || r.closed || r.state != RegionState.ACTIVE) {
            return;
        }
        r.entitySharded = true;
        try {
            scheduler().runShardedIndexBatch(n, idx -> {
                RegionScheduler.RegionWorkerThread wt = (Thread
                        .currentThread() instanceof RegionScheduler.RegionWorkerThread w) ? w : null;
                engine.setActing(r);
                try {
                    tickSingleEntity(r, idx, wt);
                } finally {
                    engine.resetActing();
                }
            });
        } finally {
            r.entitySharded = false;
            r.ghostOverlay.clear();
            r.entityTickQueue.clear();
            r.entityTickChunks.clear();
        }
    }

    private void tickSingleEntity(Region r, int idx, RegionScheduler.RegionWorkerThread wt) {
        Entity e = r.entityTickQueue.get(idx);
        long ck = r.entityTickChunks.getLong(idx);
        if (e.isRemoved()) {
            r.untrackEntity(e.getId());
            return;
        }
        if (wt != null) {
            wt.currentTickingEntity = e;
        }
        try {
            if (e.level() instanceof ServerLevel sl) {
                sl.tickNonPassenger(e);
            }
        } catch (Throwable ex) {
            try {
                var key = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
                if (key != null) {
                    Thanhhoa.mt_region.core.gate.ModAcl.recordWorkerFailure(key.getNamespace(), ex);
                }
            } catch (Throwable ignored) {
            }
            recordPhaseFailure(r, ex);
        } finally {
            if (e.isRemoved()) {
                r.untrackEntity(e.getId());
            }
            if (wt != null) {
                wt.currentTickingEntity = null;
            }
        }
    }

    private void runBlockEntities(Region r) {
        if (r.blockEntityTickQueue.isEmpty()) {
            return;
        }
        /*
         * if (RegionEngine.MULTI_THREAD_ENABLED && r.blockEntityTickQueue.size() >=
         * ENTITY_SHARD_THRESHOLD
         * && Thread.currentThread() instanceof RegionScheduler.RegionWorkerThread) {
         * return;
         * }
         */
        int n = r.blockEntityTickQueue.size();
        for (int i = 0; i < n; i++) {
            tickSingleBlockEntity(r, i);
        }
        r.blockEntityTickQueue.clear();
    }

    /** Chẻ blockEntityTickQueue hotspot ra toàn bộ worker pool. */
    private void runShardedBlockEntities(Region r) {
        int n = r.blockEntityTickQueue.size();
        if (n == 0 || r.closed || r.state != RegionState.ACTIVE) {
            return;
        }
        r.entitySharded = true;
        try {
            scheduler().runShardedIndexBatch(n, idx -> {
                engine.setActing(r);
                try {
                    tickSingleBlockEntity(r, idx);
                } finally {
                    engine.resetActing();
                }
            });
        } finally {
            r.entitySharded = false;
            r.ghostOverlay.clear();
            r.blockEntityTickQueue.clear();
        }
    }

    private void tickSingleBlockEntity(Region r, int idx) {
        TickingBlockEntity ticker = r.blockEntityTickQueue.get(idx);
        if (ticker.isRemoved()) {
            return;
        }
        String typeId = ticker.getType();
        String modId = null;
        java.util.concurrent.locks.ReentrantLock modLock = null;
        if (typeId != null && !typeId.startsWith("minecraft:")) {
            modId = Thanhhoa.mt_region.core.gate.ModAcl.modIdOf(typeId);
            modLock = Thanhhoa.mt_region.core.gate.ModAcl.lockFor(modId);
        }
        if (modLock != null) {
            modLock.lock();
        }
        try {
            ticker.tick();
        } catch (Throwable ex) {
            if (modId == null) {
                modId = Thanhhoa.mt_region.core.gate.ModAcl.modIdOf(typeId);
            }
            Thanhhoa.mt_region.core.gate.ModAcl.recordWorkerFailure(modId, ex);
            recordPhaseFailure(r, ex);
        } finally {
            if (modLock != null) {
                modLock.unlock();
            }
        }
    }

    /**
     * Đếm lỗi theo (loại exception + frame trên cùng) để chỉ in stack trace đầy đủ
     * một lần cho mỗi kiểu lỗi.
     */
    private final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong> failureCounts = new java.util.concurrent.ConcurrentHashMap<>();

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
        long n = failureCounts.computeIfAbsent(key, k -> new java.util.concurrent.atomic.AtomicLong())
                .incrementAndGet();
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
            int threads = Integer.getInteger("mt_region.threads",
                    Math.max(2, Runtime.getRuntime().availableProcessors() / 2));
            if (RegionScheduler.SHARED_ENABLED) {
                s = RegionScheduler.shared(threads);
            } else {
                s = new RegionScheduler(engine, this::runRegionWork, threads);
            }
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
                // Main: chỉ gộp (activate) region có pendingForward. Phần còn lại giao hết cho
                // worker.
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
                    scheduler().runParallelBatch(engine, parallelBuf, this::runRegionWork);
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

    /**
     * Chạy inbox + dirty cho một region (dùng chung cho cả Main-thread và worker
     * song song).
     */
    private void runRegionWork(Region r) {
        engine.drainInbox(r, DRAIN_BUDGET);
        drainDirty(r);
        if (!r.closed && (!r.inbox.isEmpty() || !r.pendingChunkInboxes.isEmpty())) {
            engine.active.add(r);
        }
    }

    private static final ThreadLocal<long[]> DIRTY_BATCH_BUF = ThreadLocal.withInitial(() -> new long[DIRTY_BUDGET]);

    private void drainDirty(Region r) {
        if (r.dirty.isEmpty() || r.closed) {
            return;
        }
        long[] batch = DIRTY_BATCH_BUF.get();
        int limit = Math.min(r.dirty.size(), DIRTY_BUDGET);
        int n = 0;
        var it = r.dirty.iterator();
        while (it.hasNext() && n < limit) {
            batch[n++] = it.nextLong();
            it.remove();
        }
        Region prev = engine.acting();
        boolean switchActing = (prev != r);
        if (switchActing) {
            engine.setActing(r);
        }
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
            if (switchActing) {
                engine.setActing(prev);
            }
        }
        if (!r.closed && !r.dirty.isEmpty()) {
            engine.active.add(r);
        }
    }

    /**
     * Trả về 3 dòng thông số luồng/barrier cho F3 menu (đánh dấu đang được xem để
     * kích hoạt cập nhật mỗi 10 tick).
     */
    public String[] f3Lines() {
        lastF3ReadNanos = System.nanoTime();
        return f3Lines;
    }

    private void updateF3Lines() {
        RegionMetrics m = engine.metrics;
        long wallNs = m.barrierWallNanos.sum();
        long critNs = m.barrierCriticalNanos.sum();
        long busyNs = m.barrierBusyNanos.sum();
        long workersSum = m.barrierWorkers.sum();
        long barriers = m.barriers.sum();
        long regSum = m.barrierRegions.sum();
        long routed = m.routed.sum();
        long border = m.borderDrained.sum();

        long dWall = Math.max(0L, wallNs - prevWallNs);
        long dCrit = Math.max(0L, critNs - prevCritNs);
        long dBusy = Math.max(0L, busyNs - prevBusyNs);
        long dWorkers = Math.max(0L, workersSum - prevWorkers);
        long dBarriers = Math.max(0L, barriers - prevBarriers);
        long dRegions = Math.max(0L, regSum - prevRegions);
        long dRouted = Math.max(0L, routed - prevRouted);
        long dBorder = Math.max(0L, border - prevBorderDrained);

        prevWallNs = wallNs;
        prevCritNs = critNs;
        prevBusyNs = busyNs;
        prevWorkers = workersSum;
        prevBarriers = barriers;
        prevRegions = regSum;
        prevRouted = routed;
        prevBorderDrained = border;

        long elapsedTicks = Math.max(1L, ticks - prevF3Tick);
        prevF3Tick = ticks;

        int poolSize = scheduler != null ? scheduler.workerCount() : 0;
        double wallMsPerTick = dWall / (elapsedTicks * 1_000_000.0);
        double critMsPerTick = dCrit / (elapsedTicks * 1_000_000.0);
        double ovhMsPerTick = Math.max(0.0, wallMsPerTick - critMsPerTick);
        double busyWorkers = dWall > 0 ? (double) dBusy / dWall : 0.0;
        double allocWorkers = dBarriers > 0 ? (double) dWorkers / dBarriers : poolSize;
        double utilPct = (allocWorkers > 0.0 && dWall > 0) ? Math.min(100.0, 100.0 * busyWorkers / allocWorkers) : 0.0;
        double avgRegPerBarrier = dBarriers > 0 ? (double) dRegions / dBarriers : 0.0;

        int maxChunks = 0;
        int multi = 0;
        int entities = 0;
        Region topRegion = null;
        long topNanos = -1L;
        for (Region r : engine.table.values()) {
            int c = r.chunks.size();
            if (c > maxChunks) {
                maxChunks = c;
            }
            if (c > 1) {
                multi++;
            }
            entities += r.entityChunks.size();
            long w = r.windowWorkNanos;
            r.windowWorkNanos = 0L;
            if (w > topNanos) {
                topNanos = w;
                topRegion = r;
            }
        }

        String mode = RegionEngine.MULTI_THREAD_ENABLED ? ("MULTI " + poolSize + "w") : "SINGLE";
        String line1 = String.format(java.util.Locale.ROOT,
                "[MT_Region] %s | reg=%d (multi=%d max=%d) ent=%d",
                mode, engine.table.size(), multi, maxChunks, entities);
        String line2 = String.format(java.util.Locale.ROOT,
                "[MT_Region] ms/t: wall=%.2f crit=%.2f ovh=%.2f | util=%.0f%% (%.1f/%dw)",
                wallMsPerTick, critMsPerTick, ovhMsPerTick, utilPct, busyWorkers, poolSize);
        String line3 = String.format(java.util.Locale.ROOT,
                "[MT_Region] bar=%d/10t reg/b=%.1f | route=%d bdr=%d fail=%d",
                dBarriers, avgRegPerBarrier, dRouted, dBorder, m.taskFailed.sum());
        String line4;
        if (topRegion != null && !topRegion.chunks.isEmpty()) {
            long topCk = topRegion.chunks.iterator().nextLong();
            long topMs = Math.round(topNanos / (elapsedTicks * 1_000_000.0));
            line4 = String.format(java.util.Locale.ROOT,
                    "[MT_Region] top=(%d,%d) %dms ent=%d",
                    net.minecraft.world.level.ChunkPos.getX(topCk),
                    net.minecraft.world.level.ChunkPos.getZ(topCk),
                    topMs,
                    topRegion.entityChunks.size());
        } else {
            line4 = "[MT_Region] top=none";
        }
        f3Lines = new String[] { line1, line2, line3, line4 };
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
