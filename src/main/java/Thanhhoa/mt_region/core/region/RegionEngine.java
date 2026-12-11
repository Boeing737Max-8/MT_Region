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
 * Lõi Tầng 1 ở chế độ Main-thread: TABLE, send, requestLink, activate, drainInbox, unload, DIRTY.
 *
 * <p>{@link RegionDriver} giao phần thân task của region cho worker của {@link RegionScheduler} (Main chỉ gộp/tách).
 * "Chủ" được biểu diễn bằng {@code acting}: region đang được driver chạy trên thread hiện tại. Ngoài driver (vanilla tick,
 * acting == null) thao tác chạy tại chỗ, riêng neighbor update và atomic vẫn bị phân loại theo region
 * nguồn và đích để lộ lỗi gộp/biên.
 */
public final class RegionEngine {
    private static final Logger LOGGER = LogUtils.getLogger();

    /**
     * Trần số chunk của một region gộp NEAR. Vượt trần thì không gộp mà cross-link (giao tiếp qua bảng đệm / ChunkInbox).
     * Mặc định 32 để region không phình thành một cụm lớn chạy trên một worker; chỉnh bằng -Dmt_region.maxNearChunks=N
     * (512 là mặc định cũ). Lưu ý: truy vấn entity vắt qua biên hai region bị chặn trả rỗng, nên cụm entity (làng) lớn
     * hơn trần sẽ có biên "mù" vĩnh viễn.
     */
    // public static final int MAX_NEAR_CHUNKS = Integer.getInteger("mt_region.maxNearChunks", 32);
    public static final int MAX_NEAR_CHUNKS = Integer.getInteger("mt_region.maxNearChunks", 1);
    public static final int MAX_FAR_CHUNKS = Integer.getInteger("mt_region.maxFarChunks", 128);
    /** Số tick chặn requestLink NEAR cho cặp chunk vừa bị nhả (chống thrash). */
    public static final long THRASH_BLOCK_TICKS = 20L;
    public static final int ADD_EDGE_MAX_TRIES = 200;

    /** Cờ bật chế độ Halo multi-thread (mặc định true; có thể tắt qua -Dmt_region.singleThread=true). */
    public static volatile boolean MULTI_THREAD_ENABLED = !Boolean.getBoolean("mt_region.singleThread");

    private record StampedHandoff(long tick, long srcRegionId, long seq, Handoff delegate) implements Handoff {
        private static final Comparator<StampedHandoff> ORDER =
                Comparator.comparingLong(StampedHandoff::tick)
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
    }

    public enum LinkResult {
        SAME_REGION,
        MERGING,
        /** Hai region được giữ riêng nhưng đánh dấu cross-link; giao tiếp biên qua inbox (trễ 1 tick). */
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

    private record Delayed(long due, Runnable task) {}

    private final AtomicLong nextRegionId = new AtomicLong(1L);
    public final ChunkIndex chunkIndex = new ChunkIndex();
    public final ConcurrentHashMap<Long, Region> table = new ConcurrentHashMap<>();
    public final RegionMetrics metrics = new RegionMetrics();
    public final EntityCrossBuffer entityCrossBuffer = new EntityCrossBuffer();

    /** Region có việc ở lượt tới (inbox khác rỗng, có pendingForward, có DIRTY). */
    public final Set<Region> active = ConcurrentHashMap.newKeySet();
    /** Region cần endOfTick: có cạnh, hoặc cần kiểm tra tách. */
    public final Set<Region> watch = ConcurrentHashMap.newKeySet();
    /** Số lệnh neighbor đang chờ (đếm chung theo level). */
    public final AtomicInteger pendingNeighbor = new AtomicInteger();

    private final AtomicLong currentTick = new AtomicLong(0L);
    private final AtomicLong nextSeq = new AtomicLong(1L);
    /** ThreadLocal đánh dấu thread worker đang chạy một region (dùng cho multi-thread sau này). */
    private static final ThreadLocal<Region> WORKER_REGION = new ThreadLocal<>();
    private static final AtomicInteger ACTIVE_WORKERS = new AtomicInteger(0);
    /** null cho tới khi driver chạy tick đầu tiên (không giả định thread dựng Level là thread Main). */
    private volatile Thread mainThread;
    /** false cho tới khi driver thực sự chạy: trước đó mọi guard bỏ qua, mod không làm gì (an toàn). */
    private volatile boolean live;
    /** ThreadLocal region đang chạy trên thread hiện tại (hỗ trợ cả Main-thread lẫn worker đa luồng). */
    private final ThreadLocal<Region> acting = new ThreadLocal<>();
    /** Batch vừa tạo bởi activate gần nhất (chỉ Main, dùng cho mergeNow). */
    private AbsorbBatchHandoff lastBatch;

    private final ConcurrentHashMap<PairKey, Long> released = new ConcurrentHashMap<>();
    private final ArrayList<Delayed> deferred = new ArrayList<>();
    private final Long2ObjectOpenHashMap<LongArrayList> dirtyOut = new Long2ObjectOpenHashMap<>();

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

    // ---------------------------------------------------------------- chunk lifecycle

    /** Chunk được load: tạo region lẻ và vào TABLE. Load lại thì chỉ tăng gen (hủy unload đang chờ). */
    public void registerChunk(long chunkKey) {
        registerChunk(chunkKey, null);
    }

    public void registerChunk(long chunkKey, LevelChunk levelChunk) {
        ChunkIndex.ChunkEntry existing = chunkIndex.getEntry(chunkKey);
        if (existing != null) {
            if (levelChunk != null) {
                existing.chunk = levelChunk;
            }
            existing.gen.incrementAndGet();
            return;
        }
        Region solo = newRegion();
        solo.chunks.add(chunkKey);
        solo.committed = 1;
        ChunkIndex.ChunkEntry created = new ChunkIndex.ChunkEntry(new ChunkIndex.State(solo, true));
        created.chunk = levelChunk;
        ChunkIndex.ChunkEntry prior = chunkIndex.putIfAbsent(chunkKey, created);
        if (prior != null) {
            if (levelChunk != null) {
                prior.chunk = levelChunk;
            }
            prior.gen.incrementAndGet();
            return;
        }
        table.put(solo.id, solo);
    }

    /** Chunk bị unload: gửi UnloadRequest tới region đang giữ chunk, chủ xử lý ở lượt tới. */
    public void requestUnload(long chunkKey) {
        ChunkIndex.ChunkEntry e = chunkIndex.getEntry(chunkKey);
        if (e == null) {
            return;
        }
        send(new UnloadHandoff(chunkKey, e.gen.get()));
    }

    // ---------------------------------------------------------------- ownership

    /**
     * Region đang chạy trên thread hiện tại. Trên worker đọc thẳng field của thread (rẻ hơn ThreadLocal nhiều lần;
     * hàm này được gọi nhiều lần cho mỗi getBlockState/setBlock/neighbor update). Field chỉ được tin khi do chính
     * engine này đặt; khác engine (worker của level này đụng sang level kia) thì dùng ThreadLocal như cũ.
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
            } else if (w.actingEngine == this) {
                w.actingEngine = null;
                w.actingRegion = null;
            }
        }
    }

    /**
     * Thao tác tại chunk này có được chạy tại chỗ không.
     * Ngoài driver trên Main: luôn có (vanilla). Trong region: chỉ khi chunk ready và thuộc region đang chạy.
     * Chunk chưa đăng ký: fail-open (không để mất thao tác trong lúc load/worldgen).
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
     * Như {@link #owns} khi caller đã biết region đang chạy (a != null): bỏ ThreadLocal và kiểm tra live.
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
     * Gộp "chunk này có phải của region khác không" và "đọc ghost" thành MỘT lần tra bảng (getBlockState trên worker
     * gọi hàm này cho mỗi lần đọc). Trả null khi block thuộc region đang chạy / không cần ghost, trả BlockState cũ khi
     * region khác vừa ghi block đó trong tick này. Kết quả giống hệt {@code !owns(ck) ? readGhost(ck, pos) : null}.
     */
    public BlockState readForeignGhost(long chunkKey, long packedBlockPos) {
        if (!live || !MULTI_THREAD_ENABLED) {
            return null;
        }
        Region borrower = acting();
        if (borrower != null && borrower.borrows(chunkKey)) {
            return null;
        }
        ChunkIndex.ChunkEntry e = chunkIndex.getEntry(chunkKey);
        if (e == null) {
            return null; // chunk chưa đăng ký: owns() fail-open
        }
        ChunkIndex.State s = e.state;
        Region a = acting();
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
     * Trong region: khi đích không thuộc region đang chạy. Ngoài region: khi nguồn và đích thuộc hai region khác nhau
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

    /** atomic được chạy trong region base khi: ngoài driver trên Main, hoặc thread hiện tại đang chạy đúng base. */
    public boolean canRunIn(Region base) {
        Region a = acting();
        return (a == null && isMainThread()) || a == base;
    }

    // ---------------------------------------------------------------- tick theo pha (region tự chạy tick của mình)

    /** Scheduled block/fluid tick (trước raid/chunkSource/blockEvents). */
    public static final int PHASE_SCHEDULED = 0;
    /** Random tick theo chunk (ServerLevel.tickChunk). */
    public static final int PHASE_RANDOM = 1;
    /** Entity tick (tickNonPassenger). */
    public static final int PHASE_ENTITY = 2;
    /** Block entity tick. */
    public static final int PHASE_BLOCK_ENTITY = 3;
    public static final int PHASE_COUNT = 4;

    /** Region có việc trong hàng đợi của từng pha (chỉ Main thêm/xóa, worker không chạm). */
    private final List<Set<Region>> phasePending = List.of(
            ConcurrentHashMap.<Region>newKeySet(),
            ConcurrentHashMap.<Region>newKeySet(),
            ConcurrentHashMap.<Region>newKeySet(),
            ConcurrentHashMap.<Region>newKeySet());

    /**
     * Lấy region hợp lệ để Main xếp việc tick vào hàng đợi của nó (không Handoff, không qua inbox, không sort).
     * Trả null khi không xếp được: đang ở worker, chunk chưa đăng ký/chưa ready, hoặc region đang đóng.
     * Gọi qua {@link Thanhhoa.mt_region.core.gate.TickRouter#claim}, đừng gọi trực tiếp từ mixin.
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
        // Chỉ Main gọi (qua claim) và chỉ Main lấy (takePhase): bit trong Region là đủ, khỏi băm vào tập concurrent
        // cho từng entity / block entity / chunk mỗi tick.
        int bit = 1 << phase;
        if ((r.phaseMask & bit) != 0) {
            return;
        }
        r.phaseMask |= bit;
        phasePending.get(phase).add(r);
    }

    /** Lấy (và xóa khỏi tập chờ) các region có việc trong pha, ghi vào danh sách tái sử dụng. Chỉ gọi trên Main, ở barrier. */
    public void takePhase(int phase, List<Region> out) {
        out.clear();
        Set<Region> set = phasePending.get(phase);
        if (set.isEmpty()) {
            return;
        }
        out.addAll(set);
        set.clear();
        int clear = ~(1 << phase);
        for (int i = 0; i < out.size(); i++) {
            out.get(i).phaseMask &= clear;
        }
    }

    // ---------------------------------------------------------------- bảng đệm chéo biên (tráo ở barrier)

    /** Chạy một bản ghi biên trên worker của region chủ chunk đích (do RegionNeighborUpdater đăng ký). */
    @FunctionalInterface
    public interface BorderRunner {
        void run(long target, long source, int meta);
    }

    /** Tắt bằng -Dmt_region.noBufferedBorder=true để quay về Handoff từng task (so sánh / gỡ lỗi). */
    public static final boolean BUFFERED_BORDER = !Boolean.getBoolean("mt_region.noBufferedBorder");

    private volatile BorderRunner borderRunner;
    /** Region có bản ghi trong borderOut / borderIn (chỉ Main đọc và xóa; worker chỉ thêm chính region mình vào out). */
    private final Set<Region> borderOutPending = ConcurrentHashMap.newKeySet();
    private final Set<Region> borderInPending = ConcurrentHashMap.newKeySet();
    private final ArrayList<Region> borderScratch = new ArrayList<>();

    public void setBorderRunner(BorderRunner runner) {
        this.borderRunner = runner;
    }

    /**
     * Worker xếp một bản ghi chéo biên vào bảng gửi đi của CHÍNH region mình đang chạy (một bên ghi, không khóa).
     * Không tạo Handoff, không đếm gợi ý gộp, nên neighbor update chéo biên không còn là lý do để gộp region.
     * Bản ghi tới tay region đích ở stage kế tiếp (exchangeBorders chạy trên Main giữa hai barrier).
     * Trả false khi không dùng được (không phải worker, tắt tính năng, engine chưa chạy): caller dùng đường cũ.
     */
    public boolean enqueueBorder(long target, long source, int meta) {
        if (!BUFFERED_BORDER || !MULTI_THREAD_ENABLED || !live || borderRunner == null) {
            return false;
        }
        Region a = acting();
        if (a == null) {
            return false;
        }
        BorderBuffer out = a.borderOut();
        if (out.size() == 0) {
            borderOutPending.add(a);
        }
        out.add(target, source, meta);
        metrics.borderQueued.increment();
        return true;
    }

    /**
     * Main, giữa hai barrier: chuyển bản ghi từ bảng gửi đi sang bảng nhận của region chủ chunk đích HIỆN TẠI
     * (định tuyến theo chunk, nên gộp/tách region không làm lạc tin), theo thứ tự id region nguồn để kết quả
     * không phụ thuộc lịch chạy của worker. Sau đó rà bảng nhận xem chủ chunk có đổi (gộp/tách/đóng) không.
     */
    public void exchangeBorders() {
        if (borderOutPending.isEmpty() && borderInPending.isEmpty()) {
            return;
        }
        final long exchangeStart = System.nanoTime();
        if (!borderOutPending.isEmpty()) {
            borderScratch.clear();
            borderScratch.addAll(borderOutPending);
            borderOutPending.clear();
            borderScratch.sort(Comparator.comparingLong(r -> r.id));
            for (int i = 0; i < borderScratch.size(); i++) {
                BorderBuffer out = borderScratch.get(i).borderOutOrNull();
                if (out == null) {
                    continue;
                }
                for (int j = 0; j < out.size(); j++) {
                    routeBorderRecord(out.target(j), out.source(j), out.meta(j));
                }
                out.clear();
            }
            borderScratch.clear();
        }
        settleBorderIn();
        metrics.borderExchangeNanos.add(System.nanoTime() - exchangeStart);
        metrics.borderExchanges.increment();
    }

    private void routeBorderRecord(long target, long source, int meta) {
        Region dest = chunkIndex.regionOf(ChunkPos.asLong(BlockPos.getX(target) >> 4, BlockPos.getZ(target) >> 4));
        if (dest == null) {
            metrics.borderDropped.increment();
            pendingNeighbor.decrementAndGet();
            return;
        }
        dest.borderIn().add(target, source, meta);
        borderInPending.add(dest);
    }

    /** Bản ghi nằm ở bảng nhận của region đã đổi chủ (gộp/tách/đóng) thì chuyển sang chủ mới. */
    private void settleBorderIn() {
        if (borderInPending.isEmpty()) {
            return;
        }
        borderScratch.clear();
        borderScratch.addAll(borderInPending);
        for (int i = 0; i < borderScratch.size(); i++) {
            Region r = borderScratch.get(i);
            BorderBuffer in = r.borderInOrNull();
            if (in == null || in.size() == 0) {
                borderInPending.remove(r);
                continue;
            }
            int n = in.size();
            int keep = 0;
            for (int j = 0; j < n; j++) {
                long t = in.target(j);
                long s = in.source(j);
                int m = in.meta(j);
                Region owner = chunkIndex.regionOf(ChunkPos.asLong(BlockPos.getX(t) >> 4, BlockPos.getZ(t) >> 4));
                if (owner == r && !r.closed) {
                    in.set(keep++, t, s, m);
                } else if (owner == null) {
                    metrics.borderDropped.increment();
                    pendingNeighbor.decrementAndGet();
                } else {
                    owner.borderIn().add(t, s, m);
                    borderInPending.add(owner);
                }
            }
            in.truncate(keep);
            if (keep == 0) {
                borderInPending.remove(r);
            }
        }
        borderScratch.clear();
    }

    /** Lấy (và xóa khỏi tập chờ) các region đang có bản ghi trong bảng nhận. Chỉ gọi trên Main. */
    public void takeBorderRegions(List<Region> out) {
        out.clear();
        if (borderInPending.isEmpty()) {
            return;
        }
        out.addAll(borderInPending);
        borderInPending.clear();
    }

    /** Giữ region trong tập chờ khi stage này chưa chạy được nó (đang chờ gộp...). */
    public void keepBorderPending(Region r) {
        borderInPending.add(r);
    }

    /** Worker của region r rút hết bảng nhận ở đầu stage. Chỉ Main ghi vào bảng này, và không trong lúc barrier chạy. */
    public void drainBorderIn(Region r) {
        BorderBuffer in = r.borderInOrNull();
        if (in == null || in.size() == 0) {
            return;
        }
        BorderRunner runner = borderRunner;
        int n = in.size();
        for (int i = 0; i < n; i++) {
            pendingNeighbor.decrementAndGet();
            try {
                if (runner != null) {
                    runner.run(in.target(i), in.source(i), in.meta(i));
                }
            } catch (Throwable t) {
                metrics.taskFailed.increment();
                LOGGER.error("[MT_Region] bản ghi chéo biên lỗi trong region {}", r.id, t);
            }
        }
        in.clear();
        metrics.borderDrained.add(n);
    }

    // ---------------------------------------------------------------- send

    private static boolean isStructuralHandoff(Handoff h) {
        Handoff base = (h instanceof StampedHandoff sh) ? sh.delegate() : h;
        return base instanceof AddEdgeHandoff
                || base instanceof RemoveEdgeHandoff
                || base instanceof TouchEdgeHandoff
                || base instanceof TouchEdgeIfPresentHandoff
                || base instanceof UnloadHandoff
                || base instanceof DirtyBatchHandoff
                || base instanceof AbsorbBatchHandoff;
    }

    /**
     * Giao thức gửi task (Mục 4.3):
     * - Task giao tiếp ngoài (neighbor/entity/BE/read-with-reply) tại chunk cross-link đi vào {@link ChunkInbox} 2 chiều.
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
        boolean first = true;
        while (true) {
            ChunkIndex.ChunkEntry e = chunkIndex.getEntry(cur.chunkKey());
            if (e == null) {
                metrics.dropped.increment();
                return !first;
            }
            Region r = e.state.region.resolve();
            if (allowChunkInbox && (r.crossLinked || e.bridgeInbox != null)) {
                e.getOrCreateInbox().post(cur);
                r.pendingChunkInboxes.add(cur.chunkKey());
                active.add(r);
                if (!r.closed) {
                    return true;
                }
                // Region vừa đóng: task đã nằm an toàn trong ChunkInbox theo chunkKey, chỉ cần gắn vào region mới.
                metrics.resent.increment();
                first = false;
                continue;
            }
            r.inbox.add(cur);
            active.add(r);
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

    /** Yêu cầu liên kết và gộp hai chunk (Mục 4.4.3). Tức thời, không chờ, không xét khoảng cách. */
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
                    metrics.capped.increment();
                    // Vượt trần: không gộp, giữ 2 region riêng và đánh dấu cross-link.
                    // Giao tiếp tại biên sẽ đi qua inbox (chấp nhận trễ 1 tick).
                    L.crossLinked = true;
                    W.crossLinked = true;
                    L.bridgeChunks.add(chunkB);
                    L.bridgeChunks.add(chunkA);
                    W.bridgeChunks.add(chunkA);
                    W.bridgeChunks.add(chunkB);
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

    /** Cạnh đi vào inbox của loser (hoặc region chung), không ghi thẳng vào edges của ai (I7). */
    private void sendAddEdge(long a, long b, EdgeLevel level, Object owner, Region loser) {
        long anchor = a;
        if (loser != null && chunkIndex.regionOf(a) != loser && chunkIndex.regionOf(b) == loser) {
            anchor = b;
        }
        send(new AddEdgeHandoff(anchor, a, b, level, owner));
    }

    public void removeLink(long a, long b, Object owner) {
        send(new RemoveEdgeHandoff(a, a, b, owner));
    }

    public void touchLink(long a, long b, Object owner) {
        send(new TouchEdgeHandoff(a, a, b, owner));
    }

    /** Ghi nhận chunk vừa có update (block/neighbor/atomic) để không nhả cạnh khi còn hoạt động. */
    public void touchChunk(long chunkKey) {
        if (!live) {
            return;
        }
        Region r = chunkIndex.regionOf(chunkKey);
        if (r != null) {
            long now = tick();
            if (r.lastUpdateTick != now) {
                r.lastUpdateTick = now;
            }
        }
    }

    /** Ghi nhận hoạt động qua biên: chỉ ghi EdgeSet trực tiếp khi thread hiện tại sở hữu region, còn lại post sang chủ (#4). */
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
                send(new TouchEdgeIfPresentHandoff(a, b));
            }
        }
    }

    // ---------------------------------------------------------------- anti-thrash (đã bỏ chặn sau nhả)

    public void markReleased(long a, long b, long now) {
        // Đã bỏ chặn sau nhả theo yêu cầu; thay bằng điều kiện nhả chặt hơn trong RegionSplit.
    }

    // ---------------------------------------------------------------- activate / drain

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
            L.gate.compareAndSet(-1, 0);
            L.pendingForward.set(null);
            L.mergeCap.set(Integer.MAX_VALUE);
            target.releaseIncoming();
            metrics.capped.increment();
            return false;
        }
        W.committed += L.committed;

        // 2. Dựng AbsorbBatch (chunk, cạnh, DIRTY, task chờ), gửi vào inbox W trước khi repoint.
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
        long[] movedChunkInboxes = L.pendingChunkInboxes.isEmpty() ? null : L.pendingChunkInboxes.stream().mapToLong(Long::longValue).toArray();
        L.pendingChunkInboxes.clear();

        List<Handoff> orphans = null;
        if (moved.length == 0) {
            orphans = pending; // region rỗng: không có chunk làm điểm neo, gửi lại theo vị trí sau khi đóng
        } else {
            AbsorbBatchHandoff batch = new AbsorbBatchHandoff(moved[0], moved, movedEdges, movedDirty, movedEntities, movedChunkInboxes, pending);
            batch.dest = W;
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
     * Gộp đồng bộ loser L vào đích ngay lúc này và áp cấu trúc (chunk, cạnh, DIRTY, ready), để caller kiểm lại ngay.
     * Task chờ của L vẫn nằm trong batch ở inbox đích, chạy ở driver (giữ thứ tự theo chunk).
     * Chỉ chạy ngoài task của region (acting == null) trên Main; ngược lại trả false và để driver gộp cuối tick.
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
        AbsorbBatchHandoff b = lastBatch;
        lastBatch = null;
        if (b != null) {
            b.applyStructure(b.dest);
        }
        metrics.syncMerges.increment();
        return true;
    }

    /** Gộp đồng bộ theo chuỗi pendingForward cho tới khi hai chunk cùng một region. Trả true nếu đạt. */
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

    /** Drain inbox, tối đa budget task, mỗi task chạy với acting = self. Trả số task đã chạy. */
    public int drainInbox(Region self, int budget) {
        if (self.closed) {
            return 0;
        }
        int n = 0;
        Region prev = acting();
        setActing(self);
        try {
            if (MULTI_THREAD_ENABLED) {
                List<StampedHandoff> stamped = new ArrayList<>();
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
                            return n;
                        }
                    }
                }
                if (!stamped.isEmpty()) {
                    stamped.sort(StampedHandoff.ORDER);
                    for (StampedHandoff sh : stamped) {
                        runTask(sh, self);
                        if (self.closed) {
                            break;
                        }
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
            if (n < budget && !self.closed && !self.pendingChunkInboxes.isEmpty()) {
                Long[] keys = self.pendingChunkInboxes.toArray(new Long[0]);
                for (Long ckObj : keys) {
                    if (n >= budget || self.closed) {
                        break;
                    }
                    long ck = ckObj;
                    ChunkIndex.ChunkEntry e = chunkIndex.getEntry(ck);
                    if (e == null || e.bridgeInbox == null) {
                        self.pendingChunkInboxes.remove(ckObj);
                        continue;
                    }
                    ChunkInbox ci = e.bridgeInbox;
                    int[] ran = {0};
                    ci.drainReadPhase(budget - n, h -> {
                        ran[0]++;
                        runTask(h, self);
                    });
                    n += ran[0];
                    ci.flip();
                    if (!ci.hasPending()) {
                        self.pendingChunkInboxes.remove(ckObj);
                    } else {
                        active.add(self);
                    }
                }
            }
            if (n >= budget && (!self.inbox.isEmpty() || !self.pendingChunkInboxes.isEmpty())) {
                metrics.drainCapHit.increment();
            }
        } finally {
            setActing(prev);
        }
        if (n > 0) {
            metrics.routed.add(n);
        }
        return n;
    }

    /** Ghi nhận BlockState cũ vào GhostOverlay khi region đang chạy ghi vào chunk của mình ở chế độ Halo. */
    public void recordGhost(long chunkKey, long packedBlockPos, BlockState oldState) {
        if (!MULTI_THREAD_ENABLED) {
            return;
        }
        Region r = chunkIndex.regionOf(chunkKey);
        if (r != null) {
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

    private void runTask(Handoff h, Region owner) {
        try {
            h.run(owner);
        } catch (Throwable t) {
            metrics.taskFailed.increment();
            LOGGER.error("[MT_Region] task {} lỗi trong region {}", h.getClass().getSimpleName(), owner.id, t);
        }
    }

    // ---------------------------------------------------------------- retire (rỗng / tách)

    /** Giải phóng toàn bộ bảng/hàng đợi khi level/server dừng để tránh rò RAM giữa các lần tải world. */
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
        for (int i = 0; i < PHASE_COUNT; i++) {
            phasePending.get(i).clear();
        }
        synchronized (deferred) {
            deferred.clear();
        }
        synchronized (dirtyOut) {
            dirtyOut.clear();
        }
        borderOutPending.clear();
        borderInPending.clear();
        borderScratch.clear();
        lastBatch = null;
    }

    /** Region rỗng: tự đóng nếu không ai đang gộp vào/ra. */
    public void retireEmpty(Region r) {
        if (!r.chunks.isEmpty() || r.closed || !r.tryRetire()) {
            return;
        }
        finishRetire(r);
        metrics.retiredEmpty.increment();
    }

    /** Sau tryRetire thành công và (nếu tách) đã repoint chunk sang con: đóng inbox, trả task, gỡ khỏi TABLE. */
    public void finishRetire(Region r) {
        r.closed = true;
        r.state = RegionState.CLOSING;
        Handoff h;
        while ((h = r.inbox.poll()) != null) {
            send(h);
        }
        if (!r.pendingChunkInboxes.isEmpty()) {
            for (Long ckObj : r.pendingChunkInboxes) {
                Region owner = chunkIndex.regionOf(ckObj);
                if (owner != null && owner != r && !owner.closed) {
                    owner.pendingChunkInboxes.add(ckObj);
                    active.add(owner);
                }
            }
            r.pendingChunkInboxes.clear();
        }
        table.remove(r.id);
        r.state = RegionState.DEAD;
        r.releaseOnDead();
        active.remove(r);
        watch.remove(r);
    }

    // ---------------------------------------------------------------- DIRTY

    /** Đánh dấu vị trí cần kích lại neighborChanged (không bỏ task khi quá hop/trần, mục 6.1). */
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
            r.dirty.add(pos);
            active.add(r);
            return;
        }
        synchronized (dirtyOut) {
            LongArrayList list = dirtyOut.get(ck);
            if (list == null) {
                list = new LongArrayList();
                dirtyOut.put(ck, list);
            }
            list.add(pos);
        }
    }

    /** Gửi các DIRTY không thuộc region đang chạy thành DirtyBatch (một message mỗi chunk). */
    public void flushDirtyOut() {
        List<DirtyBatchHandoff> out = null;
        synchronized (dirtyOut) {
            if (dirtyOut.isEmpty()) {
                return;
            }
            out = new ArrayList<>(dirtyOut.size());
            for (Long2ObjectMap.Entry<LongArrayList> en : dirtyOut.long2ObjectEntrySet()) {
                out.add(new DirtyBatchHandoff(en.getLongKey(), en.getValue().toLongArray()));
            }
            dirtyOut.clear();
        }
        for (DirtyBatchHandoff b : out) {
            send(b);
        }
    }

    // ---------------------------------------------------------------- deferred

    /** Chạy lại sau n tick (explosion RETRY_LATER, AddEdge chờ gộp). Chạy ngoài region, ở đầu lượt driver. */
    public void defer(int ticks, Runnable task) {
        synchronized (deferred) {
            deferred.add(new Delayed(tick() + Math.max(1, ticks), task));
        }
    }

    public void runDeferred() {
        List<Runnable> due = null;
        long now = tick();
        synchronized (deferred) {
            for (int i = deferred.size() - 1; i >= 0; i--) {
                if (deferred.get(i).due() <= now) {
                    if (due == null) {
                        due = new ArrayList<>();
                    }
                    due.add(0, deferred.remove(i).task());
                }
            }
        }
        if (due != null) {
            for (Runnable r : due) {
                try {
                    r.run();
                } catch (Throwable t) {
                    metrics.taskFailed.increment();
                    LOGGER.error("[MT_Region] deferred lỗi", t);
                }
            }
        }
    }

    // ---------------------------------------------------------------- handoffs

    private final class AddEdgeHandoff implements Handoff {
        private final long chunkKey;
        private final long a;
        private final long b;
        private final EdgeLevel level;
        private final Object owner;
        private int tries;

        private AddEdgeHandoff(long chunkKey, long a, long b, EdgeLevel level, Object owner) {
            this.chunkKey = chunkKey;
            this.a = a;
            this.b = b;
            this.level = level;
            this.owner = owner;
        }

        @Override
        public long chunkKey() {
            return chunkKey;
        }

        @Override
        public void run(Region region) {
            Region ra = chunkIndex.regionOf(a);
            Region rb = chunkIndex.regionOf(b);
            if (ra == null || rb == null) {
                metrics.dropped.increment(); // một đầu đã unload
                if (region.chunks.size() > 1) {
                    region.splitCheck = true;
                    watch.add(region);
                }
                return;
            }
            if (ra != region || rb != region) {
                // Đầu kia chưa gộp tới (hoặc gộp bị hoãn): thử lại, không ghi cạnh vượt biên (I7).
                if (++tries <= ADD_EDGE_MAX_TRIES) {
                    defer(1, () -> send(this));
                } else {
                    metrics.staleUse.increment();
                    if (region.chunks.size() > 1) {
                        region.splitCheck = true;
                        watch.add(region);
                    }
                }
                return;
            }
            region.edges.addOrTouch(a, b, level, tick(), owner);
            watch.add(region);
        }
    }

    private final class RemoveEdgeHandoff implements Handoff {
        private final long chunkKey;
        private final long a;
        private final long b;
        private final Object owner;

        private RemoveEdgeHandoff(long chunkKey, long a, long b, Object owner) {
            this.chunkKey = chunkKey;
            this.a = a;
            this.b = b;
            this.owner = owner;
        }

        @Override
        public long chunkKey() {
            return chunkKey;
        }

        @Override
        public void run(Region region) {
            if (region.edges.remove(a, b, EdgeLevel.FAR, owner)) {
                region.splitCheck = true;
                watch.add(region);
            }
        }
    }

    private final class TouchEdgeHandoff implements Handoff {
        private final long chunkKey;
        private final long a;
        private final long b;
        private final Object owner;

        private TouchEdgeHandoff(long chunkKey, long a, long b, Object owner) {
            this.chunkKey = chunkKey;
            this.a = a;
            this.b = b;
            this.owner = owner;
        }

        @Override
        public long chunkKey() {
            return chunkKey;
        }

        @Override
        public void run(Region region) {
            region.edges.addOrTouch(a, b, EdgeLevel.FAR, tick(), owner);
        }
    }

    private final class TouchEdgeIfPresentHandoff implements Handoff {
        private final long a;
        private final long b;

        private TouchEdgeIfPresentHandoff(long a, long b) {
            this.a = a;
            this.b = b;
        }

        @Override
        public long chunkKey() {
            return a;
        }

        @Override
        public void run(Region region) {
            if (chunkIndex.regionOf(b) == region) {
                region.edges.touchIfPresent(a, b, tick());
            }
        }
    }

    private final class UnloadHandoff implements Handoff {
        private final long chunkKey;
        private final int gen;

        private UnloadHandoff(long chunkKey, int gen) {
            this.chunkKey = chunkKey;
            this.gen = gen;
        }

        @Override
        public long chunkKey() {
            return chunkKey;
        }

        @Override
        public void run(Region region) {
            ChunkIndex.ChunkEntry e = chunkIndex.getEntry(chunkKey);
            if (e == null || e.gen.get() != gen) {
                return; // đã load lại sau yêu cầu unload này
            }
            region.edges.removeAllTouching(chunkKey);
            region.chunks.remove(chunkKey);
            region.bridgeChunks.remove(chunkKey);
            region.pendingChunkInboxes.remove(chunkKey);
            if (e.bridgeInbox != null) {
                metrics.dropped.add(e.bridgeInbox.clearAll());
                e.bridgeInbox = null;
            }
            region.untrackEntitiesInChunk(chunkKey);
            region.committed = Math.max(0, region.committed - 1);
            if (!region.dirty.isEmpty()) {
                region.dirty.removeIf((LongPredicate) pos -> ChunkPos.asLong(BlockPos.getX(pos) >> 4, BlockPos.getZ(pos) >> 4) == chunkKey);
            }
            e.chunk = null;
            chunkIndex.remove(chunkKey);
            metrics.unloads.increment();
            region.splitCheck = true;
            watch.add(region); // endOfTick sẽ tách hoặc đóng region rỗng
        }
    }

    private final class DirtyBatchHandoff implements Handoff {
        private final long chunkKey;
        private final long[] positions;

        private DirtyBatchHandoff(long chunkKey, long[] positions) {
            this.chunkKey = chunkKey;
            this.positions = positions;
        }

        @Override
        public long chunkKey() {
            return chunkKey;
        }

        @Override
        public void run(Region region) {
            for (long pos : positions) {
                region.dirty.add(pos);
            }
            active.add(region);
        }
    }

    private final class AbsorbBatchHandoff implements Handoff {
        private final long anchorChunk;
        private final long[] chunks;
        private final EdgeSet edges;
        private final long[] dirty;
        private final Int2LongOpenHashMap entities;
        private final long[] pendingChunkInboxes;
        private final List<Handoff> pendingTasks;
        private Region dest;
        private boolean structureApplied;

        private AbsorbBatchHandoff(long anchorChunk, long[] chunks, EdgeSet edges, long[] dirty, Int2LongOpenHashMap entities, long[] pendingChunkInboxes, List<Handoff> pendingTasks) {
            this.anchorChunk = anchorChunk;
            this.chunks = chunks;
            this.edges = edges;
            this.dirty = dirty;
            this.entities = entities;
            this.pendingChunkInboxes = pendingChunkInboxes;
            this.pendingTasks = pendingTasks;
        }

        @Override
        public long chunkKey() {
            return anchorChunk;
        }

        /** Áp chunk, cạnh, DIRTY vào winner và bật ready. Idempotent: gọi sớm (mergeNow) hoặc ở driver. */
        private void applyStructure(Region winner) {
            if (structureApplied) {
                return;
            }
            structureApplied = true;
            for (long ck : chunks) {
                if (chunkIndex.getEntry(ck) == null) {
                    winner.committed = Math.max(0, winner.committed - 1); // chunk đã unload trong lúc bay
                    continue;
                }
                winner.chunks.add(ck);
                chunkIndex.markReady(ck);
            }
            winner.edges.absorbFrom(edges);
            for (long pos : dirty) {
                winner.dirty.add(pos);
            }
            if (entities != null) {
                for (Int2LongMap.Entry e : entities.int2LongEntrySet()) {
                    if (winner.chunks.contains(e.getLongValue())) {
                        winner.entityChunks.put(e.getIntKey(), e.getLongValue());
                    }
                }
            }
            if (pendingChunkInboxes != null) {
                for (long ck : pendingChunkInboxes) {
                    if (winner.chunks.contains(ck)) {
                        winner.pendingChunkInboxes.add(ck);
                    }
                }
            }
            if (winner.edges.size() > 0 || winner.chunks.size() > 1) {
                if (winner.chunks.size() > 1) {
                    winner.splitCheck = true;
                }
                watch.add(winner);
            }
        }

        @Override
        public void run(Region winner) {
            applyStructure(winner);
            for (Handoff task : pendingTasks) {
                runTask(task, winner);
            }
        }
    }
}
