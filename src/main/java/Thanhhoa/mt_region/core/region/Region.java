package Thanhhoa.mt_region.core.region;

import Thanhhoa.mt_region.core.gate.Handoff;
import Thanhhoa.mt_region.core.link.EdgeSet;
import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Một region: tập chunk cộng tập cạnh. Dữ liệu nội bộ chỉ chủ chạm vào; biên là inbox, gate, pendingForward.
 */
public final class Region {
    /**
     * Sentinel đặt vào pendingForward khi region đang tự đóng (tách hoặc rỗng).
     * requestLink thấy sentinel thì không lấy region này làm loser, tránh rò gate (lỗi L4).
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
     * Buffer cho các ghi vào cấu trúc CẤP LEVEL (blockEvents, LevelTicks...) phát sinh khi worker của region này chạy.
     * Worker chỉ add vào đây; Main áp vào cấu trúc thật sau barrier (xem LevelWriteBuffer.flush).
     */
    public final ConcurrentLinkedQueue<Runnable> levelWrites = new ConcurrentLinkedQueue<>();
    /** Buffer phẳng cho LevelTicks.schedule() trên worker: tránh cấp phát lambda cho từng ScheduledTick. */
    public final ArrayList<LevelTicks<?>> bufferedTickLists = new ArrayList<>();
    public final ArrayList<ScheduledTick<?>> bufferedTickItems = new ArrayList<>();

    // ---- hàng đợi tick theo pha: Main xếp vào (chỉ khi barrier chưa chạy), worker của region tự chạy rồi xóa ----
    // Ghi bởi Main trước barrier, đọc/xóa bởi worker trong barrier, Main đọc lại sau barrier: có happens-before
    // qua submit/Future.get của executor nên không cần khóa.
    // Scheduled block/fluid tick là loại duy nhất còn dùng Runnable (mỗi tick mang pos + block/fluid riêng);
    // entity / block entity / random tick dùng các hàng đợi phẳng bên dưới.
    private final ArrayList<Runnable> scheduledWork = new ArrayList<>();

    // Hàng đợi phẳng không cấp phát lambda cho entity / block entity / random tick
    public final ArrayList<Entity> entityTickQueue = new ArrayList<>();
    public final LongArrayList entityTickChunks = new LongArrayList();
    /** Chunk đang mượn trong phase multiblock; null ngoài phase. */
    volatile it.unimi.dsi.fastutil.longs.LongSet borrowed;

    boolean borrows(long chunkKey) {
        it.unimi.dsi.fastutil.longs.LongSet b = borrowed;
        return b != null && b.contains(chunkKey);
    }

    public final ArrayList<TickingBlockEntity> blockEntityTickQueue = new ArrayList<>();
    public final ArrayList<LevelChunk> randomTickQueue = new ArrayList<>();
    public int randomTickSpeed;
    /** Dấu của stage gần nhất đã gom region này (chỉ Main đọc/ghi) để không thêm trùng vào batch. */
    public int stageEpoch;
    /** Điểm khối lượng việc, tính một lần trước khi sắp xếp batch (tránh tính lại trong mỗi lần so sánh). */
    public int workScore;
    /** Bit pha đã nằm trong tập chờ của engine (chỉ Main ghi), để không băm lại vào tập đó cho từng entity. */
    public int phaseMask;

    // ---- bảng đệm chéo biên (cấp phát lười, chỉ region có tin chéo biên mới tốn RAM) ----
    /** Tin gửi đi: chỉ worker đang chạy region này ghi trong barrier, Main đọc rồi xóa ở exchangeBorders. */
    private BorderBuffer borderOut;
    /** Tin nhận: chỉ Main ghi giữa các barrier (exchange/settle), chỉ worker của region này đọc trong barrier. */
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

    /** Hàng đợi scheduled block/fluid tick của pha {@link RegionEngine#PHASE_SCHEDULED}. */
    public ArrayList<Runnable> scheduledWork() {
        return scheduledWork;
    }

    // ---- dữ liệu chỉ chủ chạm vào ----
    public final LongOpenHashSet chunks = new LongOpenHashSet();
    public EdgeSet edges = new EdgeSet();
    /** Vị trí block (BlockPos.asLong) cần kích lại neighborChanged (DIRTY, mục 6.1). */
    public final LongOpenHashSet dirty = new LongOpenHashSet();
    /** Overlay lưu BlockState cũ (tick N-1) cho chế độ Halo multi-thread. */
    public final GhostOverlay ghostOverlay = new GhostOverlay();
    /** Bảng theo dõi entityId -> chunkKey đang thuộc region này (chỉ chủ chạm vào). */
    public final Int2LongOpenHashMap entityChunks = new Int2LongOpenHashMap();
    /** Cạnh vừa đổi (hết hạn, gỡ, unload): cần kiểm tra đứt thành phần ở endOfTick. */
    public boolean splitCheck;
    /** Thời điểm tick tiếp theo Driver cần gọi endOfTick cho region này (bánh xe lịch). */
    public long wakeAt;
    /** Tick gần nhất có bất kỳ block/neighbor/atomic update nào trong region. */
    public volatile long lastUpdateTick;

    /**
     * true khi region này đang cross-link với region khác (do vượt trần MAX_NEAR_CHUNKS hoặc splitIntoTwoRegions).
     * Giao tiếp tại biên cross-link đi qua inbox (chấp nhận trễ 1 tick).
     */
    public volatile boolean crossLinked;
    /**
     * Tập chunkKey biên cross-link: giao tiếp tại các chunk này phải đi qua inbox thay vì inline.
     * Chỉ chủ chạm vào (endOfTick, splitIntoTwoRegions); đọc từ gate phải qua inbox nên thread-safe.
     */
    public final java.util.Set<Long> bridgeChunks = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /**
     * Tập chunkKey trong region đang có {@link ChunkInbox} khác rỗng chờ drain.
     */
    public final java.util.Set<Long> pendingChunkInboxes = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Số chunk đã cam kết thuộc region này, gồm cả chunk của batch đang bay tới (cộng lúc activate).
     * Dùng kiểm trần lúc activate, vì lúc requestLink các yêu cầu đang chờ chưa vào chunks.size().
     */
    public int committed;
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

    public void trackEntity(int entityId, long chunkKey) {
        entityChunks.put(entityId, chunkKey);
    }

    public void untrackEntity(int entityId) {
        entityChunks.remove(entityId);
    }

    public void untrackEntitiesInChunk(long chunkKey) {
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
     * Sentinel đặt trước để requestLink không kịp gắn pendingForward vào region sắp chết.
     * Thất bại thì hoàn tác sentinel.
     */
    public boolean tryRetire() {
        if (!pendingForward.compareAndSet(null, RETIRING)) {
            return false;
        }
        if (gate.compareAndSet(0, -1)) {
            return true;
        }
        pendingForward.compareAndSet(RETIRING, null);
        return false;
    }

    /** Giải phóng toàn bộ tham chiếu nội bộ khi region đã DEAD để tránh giữ Entity/Chunk/BlockState. */
    public void releaseOnDead() {
        scheduledWork.clear();
        entityTickQueue.clear();
        entityTickChunks.clear();
        blockEntityTickQueue.clear();
        randomTickQueue.clear();
        bufferedTickLists.clear();
        bufferedTickItems.clear();
        levelWrites.clear();
        ghostOverlay.clear();
        entityChunks.clear();
        bridgeChunks.clear();
        pendingChunkInboxes.clear();
        dirty.clear();
        chunks.clear();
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
