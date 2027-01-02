package Thanhhoa.mt_region.core.region;

import Thanhhoa.mt_region.core.gate.Handoff;
import Thanhhoa.mt_region.core.link.EdgeSet;
import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Một region: tập chunk cộng tập cạnh. Dữ liệu nội bộ chỉ chủ chạm vào; biên là
 * inbox, gate, pendingForward.
 */
public final class Region {
    /**
     * Sentinel đặt vào pendingForward khi region đang tự đóng (tách hoặc rỗng).
     * requestLink thấy sentinel thì không lấy region này làm loser, tránh rò gate
     * (lỗi L4).
     */
    public static final Region RETIRING = new Region(Long.MAX_VALUE, 0L);

    public final long id;
    public final long createdTick;

    public volatile Region forward;
    public final AtomicReference<Region> pendingForward = new AtomicReference<>(null);

    /** >= 0: số yêu cầu gộp đang chờ vào region này; -1: đã vào trạng thái đóng. */
    public final AtomicInteger gate = new AtomicInteger(0);

    public volatile boolean closed = false;
    public volatile RegionState state = RegionState.ACTIVE;

    public final ConcurrentLinkedQueue<Handoff> inbox = new ConcurrentLinkedQueue<>();

    /**
     * Buffer cho các ghi vào cấu trúc CẤP LEVEL (blockEvents, LevelTicks...) phát
     * sinh khi worker của region này chạy. Cấp phát lười để region không có ghi cấp level
     * không tốn ConcurrentLinkedQueue + Node.
     */
    private volatile ConcurrentLinkedQueue<Runnable> levelWrites;

    public ConcurrentLinkedQueue<Runnable> levelWrites() {
        ConcurrentLinkedQueue<Runnable> q = levelWrites;
        if (q != null) {
            return q;
        }
        synchronized (this) {
            q = levelWrites;
            if (q == null) {
                q = new ConcurrentLinkedQueue<>();
                levelWrites = q;
            }
            return q;
        }
    }

    public ConcurrentLinkedQueue<Runnable> levelWritesOrNull() {
        return levelWrites;
    }
    /**
     * Buffer phẳng cho LevelTicks.schedule() trên worker: tránh cấp phát lambda cho
     * từng ScheduledTick.
     */
    public final ArrayList<LevelTicks<?>> bufferedTickLists = new ArrayList<>();
    public final ArrayList<ScheduledTick<?>> bufferedTickItems = new ArrayList<>();
    /** Buffer phẳng cho mod randomTick block/fluid trên worker: tránh cấp phát lambda mỗi block. */
    public final ArrayList<ServerLevel> bufferedRandomBlockLevels = new ArrayList<>();
    public final ArrayList<BlockPos> bufferedRandomBlockPos = new ArrayList<>();
    public final ArrayList<BlockState> bufferedRandomBlockStates = new ArrayList<>();
    public final ArrayList<Level> bufferedRandomFluidLevels = new ArrayList<>();
    public final ArrayList<BlockPos> bufferedRandomFluidPos = new ArrayList<>();
    public final ArrayList<FluidState> bufferedRandomFluidStates = new ArrayList<>();
    /** Buffer phẳng cho ServerLevel.blockEvent trên worker: tránh cấp phát lambda mỗi block event. */
    public final ArrayList<ServerLevel> bufferedBlockEventLevels = new ArrayList<>();
    public final ArrayList<BlockPos> bufferedBlockEventPos = new ArrayList<>();
    public final ArrayList<Block> bufferedBlockEventBlocks = new ArrayList<>();
    public final it.unimi.dsi.fastutil.ints.IntArrayList bufferedBlockEventIds = new it.unimi.dsi.fastutil.ints.IntArrayList();
    public final it.unimi.dsi.fastutil.ints.IntArrayList bufferedBlockEventParams = new it.unimi.dsi.fastutil.ints.IntArrayList();
    /** Buffer phẳng + dedup O(1) theo BlockPos cho ServerLevel.sendBlockUpdated trong cùng 1 barrier. */
    public final ArrayList<ServerLevel> bufferedUpdateLevels = new ArrayList<>();
    public final ArrayList<BlockPos> bufferedUpdatePos = new ArrayList<>();
    public final ArrayList<BlockState> bufferedUpdateOld = new ArrayList<>();
    public final ArrayList<BlockState> bufferedUpdateNew = new ArrayList<>();
    public final it.unimi.dsi.fastutil.ints.IntArrayList bufferedUpdateFlags = new it.unimi.dsi.fastutil.ints.IntArrayList();
    public it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap bufferedUpdateIndex;

    // ---- hàng đợi tick theo pha: Main xếp vào (chỉ khi barrier chưa chạy), worker
    // của region tự chạy rồi xóa ----
    // Ghi bởi Main trước barrier, đọc/xóa bởi worker trong barrier, Main đọc lại
    // sau barrier: có happens-before
    // qua submit/Future.get của executor nên không cần khóa.
    // Scheduled block/fluid tick là loại duy nhất còn dùng Runnable (mỗi tick mang
    // pos + block/fluid riêng);
    // entity / block entity / random tick dùng các hàng đợi phẳng bên dưới.
    private final ArrayList<Runnable> scheduledWork = new ArrayList<>();

    // Hàng đợi phẳng không cấp phát lambda cho entity / block entity / random tick
    public final ArrayList<Entity> entityTickQueue = new ArrayList<>();
    public final LongArrayList entityTickChunks = new LongArrayList(0);
    /** Chunk đang mượn trong phase multiblock; null ngoài phase. */
    volatile it.unimi.dsi.fastutil.longs.LongSet borrowed;

    boolean borrows(long chunkKey) {
        it.unimi.dsi.fastutil.longs.LongSet b = borrowed;
        return b != null && b.contains(chunkKey);
    }

    public final ArrayList<TickingBlockEntity> blockEntityTickQueue = new ArrayList<>();
    public final ArrayList<LevelChunk> randomTickQueue = new ArrayList<>();
    public int randomTickSpeed;
    /**
     * Dấu của stage gần nhất đã gom region này (chỉ Main đọc/ghi) để không thêm
     * trùng vào batch.
     */
    public int stageEpoch;
    /**
     * Dấu của stage mà region này đã chạy phần pha tick (tránh chạy lại phase khi
     * đánh thức trong stage).
     */
    public int stagePhaseEpoch;
    /**
     * Trạng thái thực thi trong stage: 0 = IDLE, 1 = QUEUED_OR_RUNNING, 2 = RERUN.
     */
    public final AtomicInteger stageExecState = new AtomicInteger(0);
    /**
     * EMA thời gian thực thi (ns) ở các barrier trước, dùng để xếp region nặng chạy
     * trước.
     */
    public volatile long emaWorkNanos;
    /**
     * Tổng thời gian thực thi (ns) cộng dồn cho cửa sổ F3 (đọc & reset trên Main).
     */
    public volatile long windowWorkNanos;
    /**
     * Điểm khối lượng việc, tính một lần trước khi sắp xếp batch (tránh tính lại
     * trong mỗi lần so sánh).
     */
    public int workScore;
    /**
     * Bit pha đã nằm trong tập chờ của engine (chỉ Main ghi), để không băm lại vào
     * tập đó cho từng entity.
     */
    public int phaseMask;

    // ---- bảng đệm chéo biên (cấp phát lười, chỉ region có tin chéo biên mới tốn
    // RAM) ----
    /**
     * Tin gửi đi: chỉ worker đang chạy region này ghi trong barrier, Main đọc rồi
     * xóa ở exchangeBorders.
     */
    private BorderBuffer borderOut;
    /**
     * Tin nhận: chỉ Main ghi giữa các barrier (exchange/settle), chỉ worker của
     * region này đọc trong barrier.
     */
    private BorderBuffer borderIn;

    public BorderBuffer borderOut() {
        BorderBuffer b = borderOut;
        if (b == null) {
            b = new BorderBuffer();
            borderOut = b;
        }
        return b;
    }

    public BorderBuffer borderOutOrNull() {
        return borderOut;
    }

    public BorderBuffer borderIn() {
        BorderBuffer b = borderIn;
        if (b == null) {
            b = new BorderBuffer();
            borderIn = b;
        }
        return b;
    }

    public BorderBuffer borderInOrNull() {
        return borderIn;
    }

    /**
     * Cập nhật EMA thời gian chạy của region (chỉ worker đang giữ region gọi, không
     * cần lock).
     */
    public void recordWorkNanos(long nanos) {
        long prev = emaWorkNanos;
        // Fast-attack / slow-decay: tải tăng đột ngột thì bám ngay để không cấp thiếu worker, tải giảm thì hạ dần.
        emaWorkNanos = (nanos >= prev) ? nanos : ((prev * 3L + nanos) >>> 2);
        windowWorkNanos += nanos;
    }

    /**
     * Ước lượng khối lượng việc ưu tiên lịch sử EMA thực tế (đơn vị ~1 µs) để worker bốc đúng region nặng thật
     * trước, giảm đuôi barrier. Chỉ dùng {@code queueWeight} làm gợi ý khởi động khi region chưa có mẫu EMA;
     * tránh gọi {@code inbox.size()} (O(N) trên {@code ConcurrentLinkedQueue}).
     */
    int pendingWeight() {
        long ema = emaWorkNanos;
        if (ema > 0L) {
            int emaUs = (int) Math.min(10_000_000L, ema >>> 10);
            int boost = inbox.isEmpty() ? 0 : 16;
            return emaUs + boost;
        }
        BorderBuffer in = borderInOrNull();
        return (entityTickQueue.size() << 3)
                + (blockEntityTickQueue.size() << 2)
                + scheduledWork.size()
                + randomTickQueue.size()
                + (in == null ? 0 : in.size())
                + (inbox.isEmpty() ? 0 : 16)
                + dirty.size();
    }

    /**
     * Hàng đợi scheduled block/fluid tick của pha
     * {@link RegionEngine#PHASE_SCHEDULED}.
     */
    public ArrayList<Runnable> scheduledWork() {
        return scheduledWork;
    }

    /** Mục đang vận chuyển xuyên biên (chỉ worker/chủ region chạm vào). */
    public record InTransitItem(long chunkKey, ItemStack stack) {
    }

    private static final AtomicLong NEXT_TRANSIT_ID = new AtomicLong(1L);
    public Long2ObjectOpenHashMap<InTransitItem> inTransit;

    public long putInTransit(long chunkKey, ItemStack stack) {
        long id = NEXT_TRANSIT_ID.getAndIncrement();
        Long2ObjectOpenHashMap<InTransitItem> map = inTransit;
        if (map == null) {
            map = new Long2ObjectOpenHashMap<>(2);
            inTransit = map;
        }
        map.put(id, new InTransitItem(chunkKey, stack == null ? null : stack.copy()));
        return id;
    }

    public InTransitItem removeInTransit(long id) {
        Long2ObjectOpenHashMap<InTransitItem> map = inTransit;
        return map == null ? null : map.remove(id);
    }

    public boolean hasInTransit() {
        Long2ObjectOpenHashMap<InTransitItem> map = inTransit;
        return map != null && !map.isEmpty();
    }

    // ---- dữ liệu chỉ chủ chạm vào ----
    public final LongOpenHashSet chunks = new LongOpenHashSet(2);
    public EdgeSet edges = new EdgeSet();
    /**
     * Vị trí block (BlockPos.asLong) cần kích lại neighborChanged (DIRTY, mục 6.1).
     */
    public final LongOpenHashSet dirty = new LongOpenHashSet(4);
    /** Overlay lưu BlockState cũ (tick N-1) cho chế độ Halo multi-thread. */
    public final GhostOverlay ghostOverlay = new GhostOverlay();
    /**
     * Bảng theo dõi entityId -> chunkKey đang thuộc region này (chỉ chủ chạm vào).
     */
    public final Int2LongOpenHashMap entityChunks = new Int2LongOpenHashMap(4);
    /**
     * Cạnh vừa đổi (hết hạn, gỡ, unload): cần kiểm tra đứt thành phần ở endOfTick.
     */
    public boolean splitCheck;
    /**
     * Thời điểm tick tiếp theo Driver cần gọi endOfTick cho region này (bánh xe
     * lịch).
     */
    public long wakeAt;
    /** Tick gần nhất có bất kỳ block/neighbor/atomic update nào trong region. */
    public volatile long lastUpdateTick;

    /**
     * true khi region này đang cross-link với region khác (do vượt trần
     * MAX_NEAR_CHUNKS hoặc splitIntoTwoRegions).
     * Giao tiếp tại biên cross-link đi qua inbox (chấp nhận trễ 1 tick).
     */
    public volatile boolean crossLinked;
    /**
     * Tập chunkKey biên cross-link: giao tiếp tại các chunk này phải đi qua inbox
     * thay vì inline.
     * Chỉ chủ chạm vào (endOfTick, splitIntoTwoRegions); đọc từ gate phải qua inbox
     * nên thread-safe.
     */
    public final ConcurrentLongSet bridgeChunks = new ConcurrentLongSet();
    /**
     * Tập chunkKey trong region đang có {@link ChunkInbox} khác rỗng chờ drain.
     */
    public final ConcurrentLongSet pendingChunkInboxes = new ConcurrentLongSet();

    /**
     * Số chunk đã cam kết thuộc region này, gồm cả chunk của batch đang bay tới
     * (cộng lúc activate).
     * Dùng kiểm trần lúc activate, vì lúc requestLink các yêu cầu đang chờ chưa vào
     * chunks.size().
     */
    public int committed;
    /** Số AbsorbBatch đã gửi vào region này nhưng chưa áp cấu trúc. */
    final AtomicInteger pendingAbsorb = new AtomicInteger(0);
    /** Trần nhỏ nhất trong các yêu cầu gộp đang chờ (FAR 256, NEAR 4096). */
    public final AtomicInteger mergeCap = new AtomicInteger(Integer.MAX_VALUE);

    public void lowerMergeCap(int cap) {
        mergeCap.accumulateAndGet(cap, Math::min);
    }

    public Region(long id, long createdTick) {
        this.id = id;
        this.createdTick = createdTick;
        this.entityChunks.defaultReturnValue(Long.MIN_VALUE);
    }

    /**
     * Cờ bật khi region đang chẻ entity hotspot qua nhiều worker (chỉ đồng bộ khi
     * true, bình thường lock-free).
     */
    public volatile boolean entitySharded;

    public void trackEntity(int entityId, long chunkKey) {
        if (entitySharded) {
            synchronized (entityChunks) {
                entityChunks.put(entityId, chunkKey);
            }
            return;
        }
        entityChunks.put(entityId, chunkKey);
    }

    public void untrackEntity(int entityId) {
        if (entitySharded) {
            synchronized (entityChunks) {
                entityChunks.remove(entityId);
            }
            return;
        }
        entityChunks.remove(entityId);
    }

    public void untrackEntitiesInChunk(long chunkKey) {
        if (entitySharded) {
            synchronized (entityChunks) {
                untrackEntitiesInChunkUnsafe(chunkKey);
            }
            return;
        }
        untrackEntitiesInChunkUnsafe(chunkKey);
    }

    private void untrackEntitiesInChunkUnsafe(long chunkKey) {
        if (entityChunks.isEmpty()) {
            return;
        }
        var it = entityChunks.int2LongEntrySet().fastIterator();
        while (it.hasNext()) {
            Int2LongMap.Entry e = it.next();
            if (e.getLongValue() == chunkKey) {
                it.remove();
            }
        }
    }

    public int chunkCount() {
        return chunks.size();
    }

    public boolean tryAcquireIncoming() {
        while (true) {
            int cur = gate.get();
            if (cur < 0) {
                return false;
            }
            if (gate.compareAndSet(cur, cur + 1)) {
                return true;
            }
        }
    }

    public void releaseIncoming() {
        int after = gate.decrementAndGet();
        if (after < 0) {
            throw new IllegalStateException("Region " + id + " gate underflow: " + after);
        }
    }

    /** gate 0 -> -1, dùng cho gộp đi (loser) . */
    public boolean tryBeginClose() {
        return gate.compareAndSet(0, -1);
    }

    /**
     * Tự đóng không qua gộp (tách hoặc rỗng): đặt sentinel rồi đóng gate.
     * Sentinel đặt trước để requestLink không kịp gắn pendingForward vào region sắp
     * chết.
     * Thất bại thì hoàn tác sentinel.
     */
    public boolean tryRetire() {
        if (pendingAbsorb.get() > 0) {
            // Còn batch gộp chưa áp: chunk của nó đã trỏ vào region này nhưng chưa có trong
            // chunks.
            // Đóng lúc này làm send() gửi lại batch vào chính region chết, lặp vô hạn.
            return false;
        }
        if (!pendingForward.compareAndSet(null, RETIRING)) {
            return false;
        }
        if (gate.compareAndSet(0, -1)) {
            return true;
        }
        pendingForward.compareAndSet(RETIRING, null);
        return false;
    }

    /**
     * Giải phóng toàn bộ tham chiếu nội bộ khi region đã DEAD để tránh giữ
     * Entity/Chunk/BlockState.
     */
    public void releaseOnDead() {
        scheduledWork.clear();
        scheduledWork.trimToSize();
        entityTickQueue.clear();
        entityTickQueue.trimToSize();
        entityTickChunks.clear();
        entityTickChunks.trim();
        blockEntityTickQueue.clear();
        blockEntityTickQueue.trimToSize();
        randomTickQueue.clear();
        randomTickQueue.trimToSize();
        bufferedTickLists.clear();
        bufferedTickLists.trimToSize();
        bufferedTickItems.clear();
        bufferedTickItems.trimToSize();
        if (levelWrites != null) {
            levelWrites.clear();
            levelWrites = null;
        }
        ghostOverlay.clear();
        entityChunks.clear();
        entityChunks.trim(0);
        bridgeChunks.clear();
        pendingChunkInboxes.clear();
        dirty.clear();
        dirty.trim(0);
        if (inTransit != null) {
            inTransit.clear();
            inTransit = null;
        }
        chunks.clear();
        chunks.trim(0);
        borderOut = null;
        borderIn = null;
    }

    /** Đi theo chuỗi forward tới region gốc, có nén đường đi. */
    public Region resolve() {
        Region next = this.forward;
        if (next == null) {
            return this;
        }
        while (next.forward != null) {
            next = next.forward;
        }
        Region root = next;
        Region cur = this;
        while (cur.forward != null && cur.forward != root) {
            Region f = cur.forward;
            cur.forward = root;
            cur = f;
        }
        return root;
    }
}
