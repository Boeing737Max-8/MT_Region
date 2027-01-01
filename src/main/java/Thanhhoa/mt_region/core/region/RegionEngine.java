package Thanhhoa.mt_region.core.region;

import Thanhhoa.mt_region.core.gate.Handoff;
import Thanhhoa.mt_region.core.link.EdgeLevel;
import Thanhhoa.mt_region.core.link.EdgeSet;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongPredicate;

/**
 * Lõi Tầng 1 ở chế độ Main-thread: TABLE, send, requestLink, activate,
 * drainInbox, unload, DIRTY.
 *
 * <p>
 * {@link RegionDriver} giao phần thân task của region cho worker của
 * {@link RegionScheduler} (Main chỉ gộp/tách).
 * "Chủ" được biểu diễn bằng {@code acting}: region đang được driver chạy trên
 * thread hiện tại. Ngoài driver (vanilla tick,
 * acting == null) thao tác chạy tại chỗ, riêng neighbor update và atomic vẫn bị
 * phân loại theo region
 * nguồn và đích để lộ lỗi gộp/biên.
 */
public final class RegionEngine {
    private static final Logger LOGGER = LogUtils.getLogger();

    /**
     * Trần số chunk của một region gộp NEAR. Vượt trần thì không gộp mà cross-link
     * (giao tiếp qua bảng đệm / ChunkInbox).
     * Mặc định 32 để region không phình thành một cụm lớn chạy trên một worker;
     * chỉnh bằng -Dmt_region.maxNearChunks=N
     * (512 là mặc định cũ). Lưu ý: truy vấn entity vắt qua biên hai region bị chặn
     * trả rỗng, nên cụm entity (làng) lớn
     * hơn trần sẽ có biên "mù" vĩnh viễn.
     */
    // public static final int MAX_NEAR_CHUNKS =
    // Integer.getInteger("mt_region.maxNearChunks", 32);
    public static final int MAX_NEAR_CHUNKS = Integer.getInteger("mt_region.maxNearChunks", 1);
    public static final int MAX_FAR_CHUNKS = Integer.getInteger("mt_region.maxFarChunks", 128);
    /** Số tick chặn requestLink NEAR cho cặp chunk vừa bị nhả (chống thrash). */
    public static final long THRASH_BLOCK_TICKS = 20L;
    public static final int ADD_EDGE_MAX_TRIES = 200;

    /**
     * Cờ bật chế độ Halo multi-thread (mặc định true; có thể tắt qua
     * -Dmt_region.singleThread=true).
     */
    public static volatile boolean MULTI_THREAD_ENABLED = !Boolean.getBoolean("mt_region.singleThread");

    record StampedHandoff(long tick, long srcRegionId, long seq, Handoff delegate) implements Handoff {
        private static final Comparator<StampedHandoff> ORDER = Comparator.comparingLong(StampedHandoff::tick)
                .thenComparingLong(StampedHandoff::srcRegionId)
                .thenComparingLong(StampedHandoff::seq);

        @Override
        public long chunkKey() {
            return delegate.chunkKey();
        }

        @Override
        public void run(Region owner) {
            delegate.run(owner);
        }

        @Override
        public boolean inStage() {
            return delegate.inStage();
        }

        @Override
        public int hop() {
            return delegate.hop();
        }
    }

    public enum LinkResult {
        SAME_REGION,
        MERGING,
        /**
         * Hai region được giữ riêng nhưng đánh dấu cross-link; giao tiếp biên qua inbox
         * (trễ 1 tick).
         */
        BRIDGE_LINKED,
        REFUSED_CAP,
        RETRY_LATER,
        BLOCKED
    }

    private record PairKey(long a, long b) {
        static PairKey of(long x, long y) {
            return x <= y ? new PairKey(x, y) : new PairKey(y, x);
        }
    }

    private final AtomicLong nextRegionId = new AtomicLong(1L);
    public final ChunkIndex chunkIndex = new ChunkIndex();
    public final ConcurrentHashMap<Long, Region> table = new ConcurrentHashMap<>();
    /**
     * Chỉ các region có ghi vào LevelWriteBuffer trong barrier vừa rồi (tránh quét
     * toàn bộ table.values()).
     */
    final Set<Region> pendingLevelWrites = ConcurrentHashMap.newKeySet();
    /** Region đã ghi vào GhostOverlay trong barrier hiện tại (kể cả region được đánh thức giữa stage động). */
    final Set<Region> touchedGhosts = ConcurrentHashMap.newKeySet();
    public final RegionMetrics metrics = new RegionMetrics();
    public final EntityCrossBuffer entityCrossBuffer = new EntityCrossBuffer();
    public final EntitySnapshotTable entitySnapshots = new EntitySnapshotTable();

    /** Region có việc ở lượt tới (inbox khác rỗng, có pendingForward, có DIRTY). */
    public final Set<Region> active = ConcurrentHashMap.newKeySet();
    /** Region cần endOfTick: có cạnh, hoặc cần kiểm tra tách. */
    public final Set<Region> watch = ConcurrentHashMap.newKeySet();
    /** Số lệnh neighbor đang chờ (đếm chung theo level). */
    public final AtomicInteger pendingNeighbor = new AtomicInteger();

    /** Cache vòng 3x3 cho BlockEntity (không dùng nữa sau khi chuyển sang ChunkEntry.loadedNeighbors). */
    private final AtomicLong currentTick = new AtomicLong(0L);
    private final AtomicLong nextSeq = new AtomicLong(1L);
    /**
     * ThreadLocal đánh dấu thread worker đang chạy một region (dùng cho
     * multi-thread sau này).
     */
    private static final ThreadLocal<Region> WORKER_REGION = new ThreadLocal<>();
    private static final AtomicInteger ACTIVE_WORKERS = new AtomicInteger(0);
    /**
     * null cho tới khi driver chạy tick đầu tiên (không giả định thread dựng Level
     * là thread Main).
     */
    private volatile Thread mainThread;
    /**
     * false cho tới khi driver thực sự chạy: trước đó mọi guard bỏ qua, mod không
     * làm gì (an toàn).
     */
    private volatile boolean live;
    /**
     * Trần số hop cho tin nhắn đọc/trả lời chạy ngay trong một stage (vượt trần đẩy
     * sang stage sau).
     */
    public static final int MAX_IN_STAGE_HOPS = 4;
    private final ThreadLocal<Integer> activeHop = ThreadLocal.withInitial(() -> 0);
    private volatile java.util.function.Predicate<Region> inStageScheduler;

    public int currentHop() {
        return activeHop.get();
    }

    public void setInStageScheduler(java.util.function.Predicate<Region> scheduler) {
        this.inStageScheduler = scheduler;
    }

    /**
     * ThreadLocal region đang chạy trên thread hiện tại (hỗ trợ cả Main-thread lẫn
     * worker đa luồng).
     */
    private final ThreadLocal<Region> acting = new ThreadLocal<>();
    /** Batch vừa tạo bởi activate gần nhất (chỉ Main, dùng cho mergeNow). */
    private EngineHandoffs.AbsorbBatchHandoff lastBatch;

    private final ConcurrentHashMap<PairKey, Long> released = new ConcurrentHashMap<>();
    private final DeferredQueue deferred = new DeferredQueue(this);
    private final DirtyOutbox dirtyOut = new DirtyOutbox();

    public RegionEngine() {
    }

    // ---------------------------------------------------------------- tick, thread

    public long tick() {
        return currentTick.get();
    }

    public void setTick(long t) {
        currentTick.set(t);
    }

    public void bindMainThread(Thread t) {
        this.mainThread = t;
        this.chunkIndex.bindMainThread(t);
    }

    /** Driver đã chạy ít nhất một tick. */
    public boolean isLive() {
        return live;
    }

    public void markLive() {
        this.live = true;
    }

    public boolean isMainThread() {
        Thread t = mainThread;
        return t == null || t == Thread.currentThread();
    }

    public static boolean isRegionWorker() {
        if (!MULTI_THREAD_ENABLED) {
            return false;
        }
        Thread cur = Thread.currentThread();
        if (cur instanceof RegionScheduler.RegionWorkerThread w) {
            return w.currentRegion != null;
        }
        return ACTIVE_WORKERS.get() > 0 && WORKER_REGION.get() != null;
    }

    public static Region currentWorkerRegion() {
        Thread cur = Thread.currentThread();
        if (cur instanceof RegionScheduler.RegionWorkerThread w) {
            return w.currentRegion;
        }
        return ACTIVE_WORKERS.get() > 0 ? WORKER_REGION.get() : null;
    }

    public static RegionEngine currentWorkerEngine() {
        Thread cur = Thread.currentThread();
        if (cur instanceof RegionScheduler.RegionWorkerThread w) {
            return w.actingEngine;
        }
        return null;
    }

    public static void enterWorker(Region r) {
        if (Thread.currentThread() instanceof RegionScheduler.RegionWorkerThread w) {
            w.currentRegion = r;
            return;
        }
        if (WORKER_REGION.get() == null && r != null) {
            ACTIVE_WORKERS.incrementAndGet();
        }
        WORKER_REGION.set(r);
    }

    public static void exitWorker() {
        if (Thread.currentThread() instanceof RegionScheduler.RegionWorkerThread w) {
            w.currentRegion = null;
            return;
        }
        if (WORKER_REGION.get() != null) {
            ACTIVE_WORKERS.decrementAndGet();
        }
        WORKER_REGION.set(null);
    }

    public Region newRegion() {
        return new Region(nextRegionId.getAndIncrement(), tick());
    }

    // ---------------------------------------------------------------- chunk
    // lifecycle

    /**
     * Chunk được load: tạo region lẻ và vào TABLE. Load lại thì chỉ tăng gen (hủy
     * unload đang chờ).
     */
    public void registerChunk(long chunkKey) {
        registerChunk(chunkKey, null);
    }

    public void registerChunk(long chunkKey, LevelChunk levelChunk) {
        ChunkIndex.ChunkEntry existing = chunkIndex.getEntry(chunkKey);
        if (existing != null) {
            if (levelChunk != null) {
                chunkIndex.markChunkLoaded(chunkKey, existing, levelChunk);
            }
            existing.gen.incrementAndGet();
            return;
        }
        Region solo = newRegion();
        solo.chunks.add(chunkKey);
        solo.committed = 1;
        ChunkIndex.ChunkEntry created = new ChunkIndex.ChunkEntry(new ChunkIndex.State(solo, true));
        ChunkIndex.ChunkEntry prior = chunkIndex.putIfAbsent(chunkKey, created);
        if (prior != null) {
            if (levelChunk != null) {
                chunkIndex.markChunkLoaded(chunkKey, prior, levelChunk);
            }
            prior.gen.incrementAndGet();
            return;
        }
        if (levelChunk != null) {
            chunkIndex.markChunkLoaded(chunkKey, created, levelChunk);
        }
        table.put(solo.id, solo);
    }

    /**
     * Chunk bị unload: gửi UnloadRequest tới region đang giữ chunk, chủ xử lý ở
     * lượt tới.
     */
    public void requestUnload(long chunkKey) {
        ChunkIndex.ChunkEntry e = chunkIndex.getEntry(chunkKey);
        if (e == null) {
            return;
        }
        send(new EngineHandoffs.UnloadHandoff(this, chunkKey, e.gen.get()));
    }

    // ---------------------------------------------------------------- ownership

    /**
     * Region đang chạy trên thread hiện tại. Trên worker đọc thẳng field của thread
     * (rẻ hơn ThreadLocal nhiều lần;
     * hàm này được gọi nhiều lần cho mỗi getBlockState/setBlock/neighbor update).
     * Field chỉ được tin khi do chính
     * engine này đặt; khác engine (worker của level này đụng sang level kia) thì
     * dùng ThreadLocal như cũ.
     */
    public static RegionEngine currentActingEngine() {
        if (Thread.currentThread() instanceof RegionScheduler.RegionWorkerThread w) {
            return w.actingEngine;
        }
        return null;
    }

    public Region acting() {
        if (Thread.currentThread() instanceof RegionScheduler.RegionWorkerThread w && w.actingEngine == this) {
            return w.actingRegion;
        }
        return acting.get();
    }

    public void setActing(Region r) {
        if (r == null) {
            acting.set(null);
            exitWorker();
        } else {
            acting.set(r);
            enterWorker(r);
        }
        syncFastActing(r);
    }

    public void resetActing() {
        acting.set(null);
        exitWorker();
        syncFastActing(null);
    }

    private void syncFastActing(Region r) {
        if (Thread.currentThread() instanceof RegionScheduler.RegionWorkerThread w) {
            if (r != null) {
                w.actingEngine = this;
                w.actingRegion = r;
                w.actingRegionId = r.id;
                w.actingEntitySharded = r.entitySharded;
                w.actingSnapshots = (EntitySnapshotTable.ENABLED && this.live) ? this.entitySnapshots : null;
            } else if (w.actingEngine == this) {
                w.actingEngine = null;
                w.actingRegion = null;
                w.actingRegionId = 0L;
                w.actingEntitySharded = false;
                w.actingSnapshots = null;
            }
        }
    }

    /**
     * Thao tác tại chunk này có được chạy tại chỗ không.
     * Ngoài driver trên Main: luôn có (vanilla). Trong region: chỉ khi chunk ready
     * và thuộc region đang chạy.
     * Chunk chưa đăng ký: fail-open (không để mất thao tác trong lúc
     * load/worldgen).
     */
    public boolean owns(long chunkKey) {
        if (!live) {
            return true;
        }
        ChunkIndex.ChunkEntry e = chunkIndex.getEntry(chunkKey);
        if (e == null) {
            return true;
        }
        Region a = acting();
        if (a == null) {
            return isMainThread();
        }
        if (a.borrows(chunkKey)) {
            return true;
        }
        ChunkIndex.State s = e.state; // một lần đọc: (region, ready) luôn nhất quán
        return s.ready && s.region.resolve() == a && a.state == RegionState.ACTIVE;
    }

    /**
     * Như {@link #owns} khi caller đã biết region đang chạy (a != null): bỏ
     * ThreadLocal và kiểm tra live.
     * Dùng trong vòng lặp qua nhiều chunk (ownsFootprint).
     */
    public boolean ownsAs(Region a, long chunkKey) {
        if (a.borrows(chunkKey)) {
            return true;
        }
        ChunkIndex.ChunkEntry e = chunkIndex.getEntry(chunkKey);
        if (e == null) {
            return true;
        }
        ChunkIndex.State s = e.state;
        return s.ready && s.region.resolve() == a && a.state == RegionState.ACTIVE;
    }

    /**
     * Gộp "chunk này có phải của region khác không" và "đọc ghost" thành MỘT lần
     * tra bảng (getBlockState trên worker
     * gọi hàm này cho mỗi lần đọc). Trả null khi block thuộc region đang chạy /
     * không cần ghost, trả BlockState cũ khi
     * region khác vừa ghi block đó trong tick này. Kết quả giống hệt
     * {@code !owns(ck) ? readGhost(ck, pos) : null}.
     */
    public BlockState readForeignGhost(long chunkKey, long packedBlockPos) {
        if (!live || !MULTI_THREAD_ENABLED) {
            return null;
        }
        Region a = acting();
        if (a != null && a.borrows(chunkKey)) {
            return null;
        }
        ChunkIndex.ChunkEntry e = chunkIndex.getEntry(chunkKey);
        if (e == null) {
            return null; // chunk chưa đăng ký: owns() fail-open
        }
        ChunkIndex.State s = e.state;
        if (a != null) {
            if (s.ready && s.region.resolve() == a && a.state == RegionState.ACTIVE) {
                return null; // của region đang chạy
            }
        } else if (isMainThread()) {
            return null;
        }
        return s.region.resolve().ghostOverlay.get(packedBlockPos);
    }

    /**
     * Neighbor update nguồn -> đích có phải đi qua inbox không.
     * Trong region: khi đích không thuộc region đang chạy. Ngoài region: khi nguồn
     * và đích thuộc hai region khác nhau
     * hoặc một đầu chưa ready (mô phỏng biên region).
     */
    public boolean mustPost(long srcChunk, long dstChunk) {
        if (!live || srcChunk == dstChunk) {
            return false;
        }
        ChunkIndex.ChunkEntry d = chunkIndex.getEntry(dstChunk);
        if (d == null) {
            return false;
        }
        ChunkIndex.State ds = d.state;
        Region a = acting();
        if (a != null) {
            return !(a.borrows(dstChunk) || ds.ready && ds.region.resolve() == a);
        }
        if (!isMainThread()) {
            return true;
        }
        ChunkIndex.ChunkEntry s = chunkIndex.getEntry(srcChunk);
        if (s == null) {
            return false;
        }
        ChunkIndex.State ss = s.state;
        if (!ds.ready || !ss.ready) {
            metrics.notReadyPost.increment();
            return true;
        }
        return ss.region.resolve() != ds.region.resolve();
    }

    /**
     * atomic được chạy trong region base khi: ngoài driver trên Main, hoặc thread
     * hiện tại đang chạy đúng base.
     */
    public boolean canRunIn(Region base) {
        Region a = acting();
        return (a == null && isMainThread()) || a == base;
    }

    // ---------------------------------------------------------------- tick theo
    // pha (region tự chạy tick của mình)

    /** Scheduled block/fluid tick (trước raid/chunkSource/blockEvents). */
    public static final int PHASE_SCHEDULED = 0;
    /** Random tick theo chunk (ServerLevel.tickChunk). */
    public static final int PHASE_RANDOM = 1;
    /** Entity tick (tickNonPassenger). */
    public static final int PHASE_ENTITY = 2;
    /** Block entity tick. */
    public static final int PHASE_BLOCK_ENTITY = 3;
    public static final int PHASE_COUNT = 4;

    private final PhaseQueue phases = new PhaseQueue(PHASE_COUNT);

    /**
     * Lấy region hợp lệ để Main xếp việc tick vào hàng đợi của nó (không Handoff,
     * không qua inbox, không sort).
     * Trả null khi không xếp được: đang ở worker, chunk chưa đăng ký/chưa ready,
     * hoặc region đang đóng.
     * Gọi qua {@link Thanhhoa.mt_region.core.gate.TickRouter#claim}, đừng gọi trực
     * tiếp từ mixin.
     */
    public Region resolvePhaseTarget(long chunkKey) {
        if (!MULTI_THREAD_ENABLED || !live || acting() != null || !isMainThread()) {
            return null;
        }
        ChunkIndex.ChunkEntry e = chunkIndex.getEntry(chunkKey);
        if (e == null) {
            return null;
        }
        ChunkIndex.State s = e.state;
        if (!s.ready) {
            return null;
        }
        Region r = s.region.resolve();
        if (r.closed || r.state != RegionState.ACTIVE) {
            return null;
        }
        return r;
    }

    public void markPhasePending(int phase, Region r) {
        phases.mark(phase, r);
    }

    /**
     * Lấy (và xóa khỏi tập chờ) các region có việc trong pha, ghi vào danh sách tái
     * sử dụng. Chỉ gọi trên Main, ở barrier.
     */
    public void takePhase(int phase, List<Region> out) {
        phases.take(phase, out);
    }

    // ---------------------------------------------------------------- bảng đệm
    // chéo biên (tráo ở barrier)

    /**
     * Chạy một bản ghi biên trên worker của region chủ chunk đích (do
     * RegionNeighborUpdater đăng ký).
     */
    @FunctionalInterface
    public interface BorderRunner {
        void run(long target, long source, int meta);
    }

    /**
     * Tắt bằng -Dmt_region.noBufferedBorder=true để quay về Handoff từng task (so
     * sánh / gỡ lỗi).
     */
    public static final boolean BUFFERED_BORDER = !Boolean.getBoolean("mt_region.noBufferedBorder");

    private final BorderExchange borders = new BorderExchange(this);

    public void setBorderRunner(BorderRunner runner) {
        borders.setRunner(runner);
    }

    /** Worker gửi một bản ghi chéo biên. false thì caller dùng đường cũ. */
    public boolean enqueueBorder(long target, long source, int meta) {
        return borders.enqueue(target, source, meta);
    }

    public void exchangeBorders() {
        borders.exchange();
    }

    public void takeBorderRegions(List<Region> out) {
        borders.takeRegions(out);
    }

    public void keepBorderPending(Region r) {
        borders.keepPending(r);
    }

    public boolean hasBorderPending() {
        return borders.hasPending();
    }

    public void drainBorderIn(Region r) {
        borders.drainIn(r);
    }

    // ---------------------------------------------------------------- send

    private static boolean isStructuralHandoff(Handoff h) {
        Handoff base = (h instanceof StampedHandoff sh) ? sh.delegate() : h;
        return base instanceof EngineHandoffs.AddEdgeHandoff
                || base instanceof EngineHandoffs.RemoveEdgeHandoff
                || base instanceof EngineHandoffs.TouchEdgeHandoff
                || base instanceof EngineHandoffs.TouchEdgeIfPresentHandoff
                || base instanceof EngineHandoffs.UnloadHandoff
                || base instanceof EngineHandoffs.DirtyBatchHandoff
                || base instanceof EngineHandoffs.AbsorbBatchHandoff;
    }

    /**
     * Giao thức gửi task (Mục 4.3):
     * - Task giao tiếp ngoài (neighbor/entity/BE/read-with-reply) tại chunk
     * cross-link đi vào {@link ChunkInbox} 2 chiều.
     * - Task cấu trúc và region thường dùng {@code Region.inbox}.
     */
    public boolean send(Handoff task) {
        Handoff cur = task;
        if (MULTI_THREAD_ENABLED && !(cur instanceof StampedHandoff)) {
            Region src = acting();
            long srcId = src != null ? src.id : 0L;
            cur = new StampedHandoff(tick(), srcId, nextSeq.getAndIncrement(), cur);
        }
        boolean allowChunkInbox = !isStructuralHandoff(cur);
        boolean chunkInboxPosted = false;
        java.util.function.Predicate<Region> stageSched = inStageScheduler;
        boolean wakeInStage = stageSched != null && cur.inStage() && cur.hop() <= MAX_IN_STAGE_HOPS;
        boolean first = true;
        while (true) {
            ChunkIndex.ChunkEntry e = chunkIndex.getEntry(cur.chunkKey());
            if (e == null) {
                metrics.dropped.increment();
                return !first;
            }
            Region r = e.state.region.resolve();
            if (allowChunkInbox && (chunkInboxPosted || r.crossLinked || e.bridgeInbox != null)) {
                if (!chunkInboxPosted) {
                    e.getOrCreateInbox().post(cur);
                    chunkInboxPosted = true;
                }
                r.pendingChunkInboxes.add(cur.chunkKey());
                if (!wakeInStage || !stageSched.test(r)) {
                    active.add(r);
                }
                if (!r.closed) {
                    return true;
                }
                // Region vừa đóng: task đã nằm an toàn trong ChunkInbox theo chunkKey, chỉ cần
                // gắn vào region mới ở vòng lặp tiếp theo (KHÔNG post lại tránh duplicate).
                metrics.resent.increment();
                first = false;
                continue;
            }
            r.inbox.add(cur);
            if (!wakeInStage || !stageSched.test(r)) {
                active.add(r);
            }
            if (!r.closed) {
                return true;
            }
            Handoff rescued = r.inbox.poll();
            if (rescued == null) {
                return true;
            }
            metrics.resent.increment();
            cur = rescued;
            first = false;
        }
    }

    // ---------------------------------------------------------------- requestLink

    public LinkResult requestLink(long chunkA, long chunkB, EdgeLevel level) {
        return requestLink(chunkA, chunkB, level, null);
    }

    /**
     * Yêu cầu liên kết và gộp hai chunk (Mục 4.4.3). Tức thời, không chờ, không xét
     * khoảng cách.
     */
    public LinkResult requestLink(long chunkA, long chunkB, EdgeLevel level, Object owner) {
        if (level == EdgeLevel.NEAR) {
            metrics.linksNear.increment();
        } else {
            metrics.linksFar.increment();
        }
        int cap = (level == EdgeLevel.FAR) ? MAX_FAR_CHUNKS : MAX_NEAR_CHUNKS;

        for (int attempt = 0; attempt < 8; attempt++) {
            Region a = chunkIndex.regionOf(chunkA);
            Region b = chunkIndex.regionOf(chunkB);
            if (a == null || b == null) {
                return LinkResult.RETRY_LATER;
            }
            for (int guard = 0; guard < 64; guard++) {
                a = a.resolve();
                b = b.resolve();
                if (a == b) {
                    sendAddEdge(chunkA, chunkB, level, owner, null);
                    metrics.sameRegion.increment();
                    return LinkResult.SAME_REGION;
                }
                Region L = a.id > b.id ? a : b;
                Region W = a.id > b.id ? b : a;

                if (L.committed + W.committed > cap) {
                    if (L.closed || W.closed || L.state != RegionState.ACTIVE || W.state != RegionState.ACTIVE) {
                        metrics.gateRetry.increment();
                        return LinkResult.RETRY_LATER;
                    }
                    metrics.capped.increment();
                    // Vượt trần: không gộp, giữ 2 region riêng và đánh dấu cross-link.
                    // Giao tiếp tại biên sẽ đi qua inbox (chấp nhận trễ 1 tick).
                    L.crossLinked = true;
                    W.crossLinked = true;
                    if (chunkIndex.getEntry(chunkA) != null) {
                        L.bridgeChunks.add(chunkA);
                        W.bridgeChunks.add(chunkA);
                    }
                    if (chunkIndex.getEntry(chunkB) != null) {
                        L.bridgeChunks.add(chunkB);
                        W.bridgeChunks.add(chunkB);
                    }
                    watch.add(L);
                    watch.add(W);
                    return LinkResult.BRIDGE_LINKED;
                }
                if (!W.tryAcquireIncoming()) {
                    if (W.state == RegionState.DEAD) {
                        break; // W đã chết (tách hoặc rỗng): đọc lại từ chunkIndex
                    }
                    metrics.gateRetry.increment();
                    return LinkResult.RETRY_LATER;
                }
                if (L.pendingForward.compareAndSet(null, W)) {
                    L.lowerMergeCap(cap);
                    sendAddEdge(chunkA, chunkB, level, owner, L);
                    active.add(L);
                    metrics.mergeReq.increment();
                    return LinkResult.MERGING;
                }
                Region P = L.pendingForward.get();
                if (P == null) {
                    W.releaseIncoming();
                    continue; // activate(L) vừa hoàn tác pendingForward về null: thử lại vòng lặp
                }
                if (P == Region.RETIRING) {
                    W.releaseIncoming();
                    metrics.gateRetry.increment();
                    return LinkResult.RETRY_LATER;
                }
                if (P == W) {
                    L.lowerMergeCap(cap);
                    W.releaseIncoming();
                    sendAddEdge(chunkA, chunkB, level, owner, L);
                    metrics.mergeReq.increment();
                    return LinkResult.MERGING;
                }
                W.releaseIncoming();
                a = P;
                b = W;
            }
        }
        return LinkResult.RETRY_LATER;
    }

    /**
     * Cạnh đi vào inbox của loser (hoặc region chung), không ghi thẳng vào edges
     * của ai (I7).
     */
    private void sendAddEdge(long a, long b, EdgeLevel level, Object owner, Region loser) {
        long anchor = a;
        if (loser != null && chunkIndex.regionOf(a) != loser && chunkIndex.regionOf(b) == loser) {
            anchor = b;
        }
        send(new EngineHandoffs.AddEdgeHandoff(this, anchor, a, b, level, owner));
    }

    public void removeLink(long a, long b, Object owner) {
        send(new EngineHandoffs.RemoveEdgeHandoff(this, a, a, b, owner));
    }

    public void touchLink(long a, long b, Object owner) {
        send(new EngineHandoffs.TouchEdgeHandoff(this, a, a, b, owner));
    }

    /**
     * Ghi nhận chunk vừa có update (block/neighbor/atomic) để không nhả cạnh khi
     * còn hoạt động.
     */
    public void touchChunk(long chunkKey) {
        if (!live) {
            return;
        }
        Region r = chunkIndex.regionOf(chunkKey);
        if (r != null) {
            touchChunk(r);
        }
    }

    /** Phiên bản không tra lại ChunkIndex khi caller đã có sẵn Region. */
    public void touchChunk(Region r) {
        if (!live || r == null) {
            return;
        }
        long now = tick();
        if (r.lastUpdateTick != now) {
            r.lastUpdateTick = now;
        }
    }

    /**
     * Ghi nhận hoạt động qua biên: chỉ ghi EdgeSet trực tiếp khi thread hiện tại sở
     * hữu region, còn lại post sang chủ (#4).
     */
    public void touchEdge(long a, long b) {
        touchChunk(a);
        if (a == b) {
            return;
        }
        touchChunk(b);
        Region ra = chunkIndex.regionOf(a);
        if (ra != null && ra == chunkIndex.regionOf(b)) {
            if (canRunIn(ra)) {
                ra.edges.touchIfPresent(a, b, tick());
            } else {
                send(new EngineHandoffs.TouchEdgeIfPresentHandoff(this, a, b));
            }
        }
    }

    // ---------------------------------------------------------------- anti-thrash
    // (đã bỏ chặn sau nhả)

    public void markReleased(long a, long b, long now) {
        // Đã bỏ chặn sau nhả theo yêu cầu; thay bằng điều kiện nhả chặt hơn trong
        // RegionSplit.
    }

    // ---------------------------------------------------------------- activate /
    // drain

    /**
     * Loser tự gộp đi ở đầu lượt (Mục 4.4.5). Trả true nếu đã gộp xong và bị đóng.
     */
    public boolean activate(Region L) {
        Region target = L.pendingForward.get();
        if (target == null || target == Region.RETIRING) {
            return false;
        }
        Region W = target.resolve();

        // 1. Khóa cổng L; còn region khác đang chờ gộp vào L thì hoãn.
        if (!L.tryBeginClose()) {
            metrics.gateRetry.increment();
            return false;
        }
        // 1b. Gate = -1 nên kích thước L đã chốt: kiểm trần ở đây.
        if (W.committed + L.committed > L.mergeCap.get()) {
            L.mergeCap.set(Integer.MAX_VALUE);
            L.pendingForward.set(null);
            L.gate.compareAndSet(-1, 0);
            target.releaseIncoming();
            metrics.capped.increment();
            return false;
        }
        W.committed += L.committed;

        // 2. Dựng AbsorbBatch (chunk, cạnh, DIRTY, task chờ), gửi vào inbox W trước khi
        // repoint.
        long[] moved = L.chunks.toLongArray();
        List<Handoff> pending = new ArrayList<>();
        Handoff h;
        while ((h = L.inbox.poll()) != null) {
            pending.add(h);
        }
        EdgeSet movedEdges = L.edges;
        L.edges = new EdgeSet();
        long[] movedDirty = L.dirty.toLongArray();
        L.dirty.clear();
        Int2LongOpenHashMap movedEntities = L.entityChunks.isEmpty() ? null : new Int2LongOpenHashMap(L.entityChunks);
        L.entityChunks.clear();
        long[] movedChunkInboxes = L.pendingChunkInboxes.isEmpty() ? null
                : L.pendingChunkInboxes.drainToLongArray();
        it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<Region.InTransitItem> movedInTransit = !L.hasInTransit()
                ? null
                : new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>(L.inTransit);
        if (L.inTransit != null) {
            L.inTransit.clear();
        }

        List<Handoff> orphans = null;
        if (moved.length == 0) {
            orphans = pending; // region rỗng: không có chunk làm điểm neo, gửi lại theo vị trí sau khi đóng
        } else {
            EngineHandoffs.AbsorbBatchHandoff batch = new EngineHandoffs.AbsorbBatchHandoff(this, moved[0], moved,
                    movedEdges, movedDirty, movedEntities, movedChunkInboxes, movedInTransit, pending);
            batch.dest = W;
            W.pendingAbsorb.incrementAndGet();
            lastBatch = batch;
            W.inbox.add(batch);
            active.add(W);
        }

        // 3. Repoint chunk của L sang W với ready = false.
        for (long ck : moved) {
            chunkIndex.repoint(ck, W, false);
        }
        // 4. Publish forward.
        L.forward = W;
        // 5. Đóng inbox.
        L.closed = true;
        L.state = RegionState.CLOSING;
        // 6. Drain lần cuối, route lại theo chunk.
        while ((h = L.inbox.poll()) != null) {
            send(h);
        }
        if (orphans != null) {
            for (Handoff t : orphans) {
                send(t);
            }
        }
        // 7. Gỡ khỏi TABLE, DEAD, nhả gate của W.
        table.remove(L.id);
        L.state = RegionState.DEAD;
        L.releaseOnDead();
        active.remove(L);
        watch.remove(L);
        target.releaseIncoming();
        metrics.merged.increment();
        return true;
    }

    /**
     * Gộp đồng bộ loser L vào đích ngay lúc này và áp cấu trúc (chunk, cạnh, DIRTY,
     * ready), để caller kiểm lại ngay.
     * Task chờ của L vẫn nằm trong batch ở inbox đích, chạy ở driver (giữ thứ tự
     * theo chunk).
     * Chỉ chạy ngoài task của region (acting == null) trên Main; ngược lại trả
     * false và để driver gộp cuối tick.
     */
    public boolean mergeNow(Region L) {
        if (MULTI_THREAD_ENABLED || !live || acting() != null || !isMainThread()) {
            return false;
        }
        lastBatch = null;
        if (!activate(L)) {
            lastBatch = null;
            return false;
        }
        EngineHandoffs.AbsorbBatchHandoff b = lastBatch;
        lastBatch = null;
        if (b != null) {
            b.applyStructure(b.dest);
        }
        metrics.syncMerges.increment();
        return true;
    }

    /**
     * Gộp đồng bộ theo chuỗi pendingForward cho tới khi hai chunk cùng một region.
     * Trả true nếu đạt.
     */
    public boolean settle(long chunkA, long chunkB) {
        for (int i = 0; i < 8; i++) {
            Region a = chunkIndex.regionOf(chunkA);
            Region b = chunkIndex.regionOf(chunkB);
            if (a == null || b == null) {
                return false;
            }
            if (a == b) {
                return true;
            }
            Region loser = a.id > b.id ? a : b;
            Region pf = loser.pendingForward.get();
            if (pf == null || pf == Region.RETIRING || !mergeNow(loser)) {
                return false;
            }
        }
        return false;
    }

    /**
     * Drain inbox, tối đa budget task, mỗi task chạy với acting = self. Trả số task
     * đã chạy.
     */
    public int drainInbox(Region self, int budget) {
        if (self.closed) {
            return 0;
        }
        boolean hasInbox = !self.inbox.isEmpty();
        boolean hasChunkInbox = !self.pendingChunkInboxes.isEmpty();
        if (!hasInbox && !hasChunkInbox) {
            return 0;
        }
        int n = 0;
        Region prev = acting();
        boolean switchActing = (prev != self);
        if (switchActing) {
            setActing(self);
        }
        try {
            if (hasInbox) {
                if (MULTI_THREAD_ENABLED) {
                    RegionScheduler.RegionWorkerThread wt = (Thread
                            .currentThread() instanceof RegionScheduler.RegionWorkerThread w) ? w : null;
                    boolean reuseBuf = wt != null && wt.drainStampedBuf.isEmpty();
                    List<StampedHandoff> stamped = reuseBuf ? wt.drainStampedBuf : new ArrayList<>();
                    if (!reuseBuf) {
                        stamped.clear();
                    }
                    List<Handoff> unstamped = null;
                    Handoff h;
                    while (n < budget && (h = self.inbox.poll()) != null) {
                        n++;
                        if (h instanceof StampedHandoff sh) {
                            stamped.add(sh);
                        } else {
                            if (unstamped == null) {
                                unstamped = new ArrayList<>();
                            }
                            unstamped.add(h);
                        }
                    }
                    if (unstamped != null) {
                        for (Handoff u : unstamped) {
                            runTask(u, self);
                            if (self.closed) {
                                stamped.clear();
                                return n;
                            }
                        }
                    }
                    if (!stamped.isEmpty()) {
                        if (stamped.size() > 1) {
                            stamped.sort(StampedHandoff.ORDER);
                        }
                        try {
                            for (int i = 0; i < stamped.size(); i++) {
                                runTask(stamped.get(i), self);
                                if (self.closed) {
                                    break;
                                }
                            }
                        } finally {
                            stamped.clear();
                        }
                    }
                } else {
                    Handoff h;
                    while (n < budget && (h = self.inbox.poll()) != null) {
                        n++;
                        runTask(h, self);
                        if (self.closed) {
                            break;
                        }
                    }
                }
            }
            if (n < budget && !self.closed && hasChunkInbox && !self.pendingChunkInboxes.isEmpty()) {
                long[] keys = self.pendingChunkInboxes.toLongArray();
                for (long ck : keys) {
                    if (n >= budget || self.closed) {
                        break;
                    }
                    ChunkIndex.ChunkEntry e = chunkIndex.getEntry(ck);
                    if (e == null || e.bridgeInbox == null) {
                        self.pendingChunkInboxes.remove(ck);
                        continue;
                    }
                    ChunkInbox ci = e.bridgeInbox;
                    int ran = 0;
                    Handoff ch;
                    while (n + ran < budget && (ch = ci.pollReadPhase()) != null) {
                        ran++;
                        runTask(ch, self);
                        if (self.closed) {
                            break;
                        }
                    }
                    n += ran;
                    ci.flip();
                    if (ran == 0 && ci.hasPending() && n < budget && !self.closed) {
                        while (n + ran < budget && (ch = ci.pollReadPhase()) != null) {
                            ran++;
                            runTask(ch, self);
                            if (self.closed) {
                                break;
                            }
                        }
                        n += ran;
                        ci.flip();
                    }
                    if (!ci.hasPending()) {
                        self.pendingChunkInboxes.remove(ck);
                        // Re-check sau remove để không bị lost wakeup nếu producer vừa post() trước khi
                        // remove().
                        if (ci.hasPending()) {
                            self.pendingChunkInboxes.add(ck);
                            active.add(self);
                        }
                    } else {
                        active.add(self);
                    }
                }
            }
            if (n >= budget && (!self.inbox.isEmpty() || !self.pendingChunkInboxes.isEmpty())) {
                metrics.drainCapHit.increment();
            }
        } finally {
            if (switchActing) {
                setActing(prev);
            }
        }
        if (n > 0) {
            metrics.routed.add(n);
        }
        return n;
    }

    /**
     * Ghi nhận BlockState cũ vào GhostOverlay khi region đang chạy ghi vào chunk
     * của mình ở chế độ Halo.
     */
    public void recordGhost(long chunkKey, long packedBlockPos, BlockState oldState) {
        if (!MULTI_THREAD_ENABLED) {
            return;
        }
        recordGhost(chunkIndex.regionOf(chunkKey), packedBlockPos, oldState);
    }

    /** Phiên bản không tra lại ChunkIndex khi caller đã có sẵn Region chủ. */
    public void recordGhost(Region r, long packedBlockPos, BlockState oldState) {
        if (!MULTI_THREAD_ENABLED || r == null) {
            return;
        }
        Region a = acting();
        // Trong phase multiblock, region neo có thể mượn chunk của region khác; không
        // ghi vào ghostOverlay của
        // region khác vì region đó không nằm trong stageBuf để clear cuối barrier (và
        // có thể đang chạy job khác).
        if (a == null || a == r) {
            if (r.ghostOverlay.size() == 0) {
                touchedGhosts.add(r);
            }
            r.ghostOverlay.recordIfAbsent(packedBlockPos, oldState);
        }
    }

    /** Đọc BlockState tick N-1 từ GhostOverlay nếu có. */
    public BlockState readGhost(long chunkKey, long packedBlockPos) {
        if (!MULTI_THREAD_ENABLED) {
            return null;
        }
        Region r = chunkIndex.regionOf(chunkKey);
        return r != null ? r.ghostOverlay.get(packedBlockPos) : null;
    }

    void runTask(Handoff h, Region owner) {
        int prevHop = activeHop.get();
        activeHop.set(h.hop());
        try {
            h.run(owner);
        } catch (Throwable t) {
            metrics.taskFailed.increment();
            LOGGER.error("[MT_Region] task {} lỗi trong region {}", h.getClass().getSimpleName(), owner.id, t);
        } finally {
            activeHop.set(prevHop);
        }
    }

    // ---------------------------------------------------------------- retire (rỗng
    // / tách)

    /**
     * Giải phóng toàn bộ bảng/hàng đợi khi level/server dừng để tránh rò RAM giữa
     * các lần tải world.
     */
    public void clearAll() {
        for (Region r : table.values()) {
            r.releaseOnDead();
        }
        for (ChunkIndex.ChunkEntry e : chunkIndex.entries().values()) {
            e.chunk = null;
            e.bridgeInbox = null;
        }
        table.clear();
        chunkIndex.clear();
        active.clear();
        watch.clear();
        pendingLevelWrites.clear();
        touchedGhosts.clear();
        entityCrossBuffer.clear();
        entitySnapshots.clear();
        phases.clear();
        deferred.clear();
        dirtyOut.clear();
        borders.clear();
        lastBatch = null;
        inStageScheduler = null;
    }

    /** Region rỗng: tự đóng nếu không ai đang gộp vào/ra. */
    public void retireEmpty(Region r) {
        if (!r.chunks.isEmpty() || r.closed || !r.tryRetire()) {
            return;
        }
        finishRetire(r);
        metrics.retiredEmpty.increment();
    }

    /**
     * Sau tryRetire thành công và (nếu tách) đã repoint chunk sang con: đóng inbox,
     * trả task, gỡ khỏi TABLE.
     */
    public void finishRetire(Region r) {
        r.closed = true;
        r.state = RegionState.CLOSING;
        Handoff h;
        while ((h = r.inbox.poll()) != null) {
            send(h);
        }
        if (!r.pendingChunkInboxes.isEmpty()) {
            long[] pendingKeys = r.pendingChunkInboxes.drainToLongArray();
            for (long ck : pendingKeys) {
                Region owner = chunkIndex.regionOf(ck);
                if (owner != null && owner != r && !owner.closed) {
                    owner.pendingChunkInboxes.add(ck);
                    active.add(owner);
                }
            }
        }
        table.remove(r.id);
        r.state = RegionState.DEAD;
        r.releaseOnDead();
        active.remove(r);
        watch.remove(r);
    }

    // ---------------------------------------------------------------- DIRTY

    /**
     * Đánh dấu vị trí cần kích lại neighborChanged (không bỏ task khi quá hop/trần,
     * mục 6.1).
     */
    public void markDirty(long pos) {
        long ck = ChunkPos.asLong(BlockPos.getX(pos) >> 4, BlockPos.getZ(pos) >> 4);
        ChunkIndex.ChunkEntry e = chunkIndex.getEntry(ck);
        if (e == null) {
            metrics.dropped.increment();
            return;
        }
        metrics.dirtyMarked.increment();
        ChunkIndex.State s = e.state;
        Region r = s.region.resolve();
        Region a = acting();
        if (s.ready && (a == r || (a == null && isMainThread()))) {
            if (r.entitySharded) {
                synchronized (r.dirty) {
                    r.dirty.add(pos);
                }
            } else {
                r.dirty.add(pos);
            }
            active.add(r);
            return;
        }
        dirtyOut.add(ck, pos);
    }

    /**
     * Gửi các DIRTY không thuộc region đang chạy thành DirtyBatch (một message mỗi
     * chunk).
     */
    public void flushDirtyOut() {
        List<DirtyOutbox.Batch> out = dirtyOut.drain();
        if (out == null) {
            return;
        }
        for (DirtyOutbox.Batch b : out) {
            send(new EngineHandoffs.DirtyBatchHandoff(this, b.chunk(), b.positions()));
        }
    }

    // ---------------------------------------------------------------- deferred

    /**
     * Chạy lại sau n tick (explosion RETRY_LATER, AddEdge chờ gộp). Chạy ngoài
     * region, ở đầu lượt driver.
     */
    public void defer(int ticks, Runnable task) {
        deferred.add(ticks, task);
    }

    public void runDeferred() {
        deferred.runDue();
    }
}