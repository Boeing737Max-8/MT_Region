package Thanhhoa.mt_region.api;

import Thanhhoa.mt_region.core.gate.Handoff;
import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.link.LinkKind;
import Thanhhoa.mt_region.core.region.LevelWriteBuffer;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.util.ChunkKeyUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * API công khai gọn nhẹ cho mod ngoài sử dụng các cơ chế bảo vệ, định tuyến và tối ưu của MT_Region
 * (không cần phụ thuộc vào các lớp nội bộ như RegionGate/RegionEngine).
 */
public final class MtRegionApi {
    private static final String MOD_BE_MODE = System.getProperty("mt_region.modBlockEntity", "auto");
    private static final Set<Class<? extends BlockEntity>> MAIN_THREAD_BLOCK_ENTITIES = ConcurrentHashMap.newKeySet();
    private static final List<String> MAIN_THREAD_BE_PREFIXES = new CopyOnWriteArrayList<>();
    private static final ConcurrentHashMap<Class<?>, Boolean> BE_MAIN_CACHE = new ConcurrentHashMap<>();
    private static volatile boolean hasMainThreadRules;

    private MtRegionApi() {}

    /** @return true nếu chế độ đa luồng của MT_Region đang bật. */
    public static boolean isMultiThreadEnabled() {
        return RegionEngine.MULTI_THREAD_ENABLED;
    }

    /** @return true nếu thread hiện tại là một MT-Region-Worker. */
    public static boolean isRegionWorker() {
        return RegionEngine.isRegionWorker();
    }

    /** Kiểm tra thread hiện tại có quyền ghi trực tiếp tại {@code pos} hay không. */
    public static boolean owns(Level level, BlockPos pos) {
        if (pos == null) {
            return true;
        }
        return ownsChunkKey(level, ChunkPos.asLong(pos));
    }

    /** Kiểm tra thread hiện tại có quyền ghi trực tiếp trong {@code chunkPos} hay không. */
    public static boolean ownsChunk(Level level, ChunkPos chunkPos) {
        if (chunkPos == null) {
            return true;
        }
        return ownsChunkKey(level, chunkPos.toLong());
    }

    /**
     * Nếu thread hiện tại đang sở hữu {@code pos} (hoặc đang ở Main) thì chạy ngay;
     * nếu khác region thì gửi sang region chủ của {@code pos}.
     */
    public static void executeOrPost(Level level, BlockPos pos, Runnable task) {
        if (task == null) {
            return;
        }
        RegionGate gate = gateOf(level);
        if (gate == null || !gate.engine().isLive()) {
            task.run();
            return;
        }
        long chunkKey = ChunkPos.asLong(pos);
        if (gate.owns(chunkKey)) {
            gate.touchChunk(chunkKey);
            task.run();
            return;
        }
        postToGate(gate, chunkKey, task);
    }

    /** Luôn gửi {@code task} tới region chủ của {@code pos} (hoặc chạy ngay nếu engine chưa live). */
    public static void post(Level level, BlockPos pos, Runnable task) {
        if (task == null) {
            return;
        }
        RegionGate gate = gateOf(level);
        if (gate == null || !gate.engine().isLive()) {
            task.run();
            return;
        }
        postToGate(gate, ChunkPos.asLong(pos), task);
    }

    /**
     * Chạy nguyên tử một thao tác chạm nhiều block/chunk (ví dụ multiblock, máy dịch chuyển, nổ tùy chỉnh).
     * Trên Main giữa 2 barrier chạy thẳng; trên worker sẽ kiểm tra vùng/atomic và fallback về Main sau barrier
     * nếu vượt trần gộp để không bị mất thao tác.
     */
    public static void runAtomic(Level level, BlockPos anchor, Collection<BlockPos> footprint, Runnable task) {
        if (task == null) {
            return;
        }
        RegionGate gate = gateOf(level);
        if (gate == null || !gate.engine().isLive()) {
            task.run();
            return;
        }
        if (!RegionEngine.isRegionWorker() && gate.engine().acting() == null) {
            task.run();
            return;
        }
        ChunkKeyUtil.Box box = new ChunkKeyUtil.Box();
        if (anchor != null) {
            box.include(anchor);
        }
        if (footprint != null) {
            for (BlockPos p : footprint) {
                if (p != null) {
                    box.include(p);
                }
            }
        }
        long[] chunks = box.chunks(0);
        if (chunks.length <= 1 && (chunks.length == 0 || gate.owns(chunks[0]))) {
            task.run();
            return;
        }
        long opKey = anchor != null ? anchor.asLong() : chunks[0];
        RegionGate.AtomicStatus status = gate.atomic(opKey, chunks);
        switch (status) {
            case RUN -> task.run();
            case RETRY_LATER -> gate.defer(1, () -> runAtomic(level, anchor, footprint, task));
            case REFUSE -> {
                if (!LevelWriteBuffer.tryBuffer(task)) {
                    gate.defer(1, task);
                }
            }
        }
    }

    /**
     * Đẩy thao tác chạm vào cấu trúc dùng chung toàn level về Main chạy ngay sau barrier hiện tại
     * (0 tick trễ thêm). Nếu đang ở Main thì chạy trực tiếp.
     */
    public static void runOnMainAfterBarrier(Level level, Runnable task) {
        if (task == null) {
            return;
        }
        RegionGate gate = gateOf(level);
        if (gate == null || !gate.engine().isLive() || !RegionEngine.isRegionWorker()) {
            task.run();
            return;
        }
        if (!LevelWriteBuffer.tryBuffer(task)) {
            gate.defer(1, task);
        }
    }

    /** Hoãn chạy {@code task} trên Main sau {@code ticks} tick. */
    public static void defer(Level level, int ticks, Runnable task) {
        if (task == null) {
            return;
        }
        RegionGate gate = gateOf(level);
        if (gate == null || !gate.engine().isLive()) {
            task.run();
            return;
        }
        gate.defer(ticks, task);
    }

    /** Khai báo liên kết FAR giữa 2 chunk (dùng cho multiblock, cổng dịch chuyển, truyền tải xa). */
    public static LinkResult linkChunks(Level level, ChunkPos a, ChunkPos b, LinkMode mode, Object owner) {
        RegionGate gate = gateOf(level);
        if (gate == null || !gate.engine().isLive() || a == null || b == null) {
            return LinkResult.UNAVAILABLE;
        }
        LinkKind kind = (mode == LinkMode.LATE_OK) ? LinkKind.LATE_OK : LinkKind.SAME_REGION;
        return switch (gate.declareLink(a.toLong(), b.toLong(), kind, owner)) {
            case OK -> LinkResult.LINKED;
            case OK_SOFT -> LinkResult.SOFT_BRIDGED;
            case RETRY_LATER -> LinkResult.RETRY_LATER;
            case REFUSED -> LinkResult.REFUSED;
        };
    }

    /** Gỡ liên kết FAR đã khai báo trước đó. */
    public static void unlinkChunks(Level level, ChunkPos a, ChunkPos b, Object owner) {
        RegionGate gate = gateOf(level);
        if (gate != null && a != null && b != null) {
            gate.removeLink(a.toLong(), b.toLong(), owner);
        }
    }

    /** Làm mới thời gian hoạt động của liên kết FAR để tránh bị đánh dấu idle. */
    public static void touchLink(Level level, ChunkPos a, ChunkPos b, Object owner) {
        RegionGate gate = gateOf(level);
        if (gate != null && a != null && b != null) {
            gate.touchLink(a.toLong(), b.toLong(), owner);
        }
    }

    /**
     * Đăng ký một lớp {@link BlockEntity} (và các lớp con của nó) luôn tick trên Main thread
     * thay vì đẩy sang worker (hữu ích cho multiblock/cấu trúc dùng chung chưa thread-safe của mod ngoài).
     */
    public static void keepBlockEntityOnMain(Class<? extends BlockEntity> blockEntityClass) {
        if (blockEntityClass != null) {
            MAIN_THREAD_BLOCK_ENTITIES.add(blockEntityClass);
            BE_MAIN_CACHE.clear();
            hasMainThreadRules = true;
        }
    }

    /**
     * Đăng ký tiền tố package/tên lớp {@link BlockEntity} luôn tick trên Main thread
     * (không cần hard-dependency tới lớp của mod đó).
     */
    public static void keepBlockEntityPackageOnMain(String classNamePrefix) {
        if (classNamePrefix != null && !classNamePrefix.isEmpty()) {
            MAIN_THREAD_BE_PREFIXES.add(classNamePrefix);
            BE_MAIN_CACHE.clear();
            hasMainThreadRules = true;
        }
    }

    public static boolean hasMainThreadBlockEntities() {
        return hasMainThreadRules || "main".equalsIgnoreCase(MOD_BE_MODE);
    }

    public static boolean isMainThreadBlockEntity(BlockEntity be) {
        if (be == null || "parallel".equalsIgnoreCase(MOD_BE_MODE)) {
            return false;
        }
        Class<?> cls = be.getClass();
        Boolean cached = BE_MAIN_CACHE.get(cls);
        if (cached != null) {
            return cached;
        }
        boolean mainOnly = computeMainThreadOnly(cls);
        BE_MAIN_CACHE.put(cls, mainOnly);
        return mainOnly;
    }

    private static boolean computeMainThreadOnly(Class<?> cls) {
        String name = cls.getName();
        // Không bao giờ bọc lại lớp vanilla hoặc lớp của chính MT_Region.
        if (name.startsWith("net.minecraft.") || name.startsWith("Thanhhoa.mt_region.")) {
            return false;
        }
        if ("main".equalsIgnoreCase(MOD_BE_MODE)) {
            return true;
        }
        for (Class<? extends BlockEntity> registered : MAIN_THREAD_BLOCK_ENTITIES) {
            if (registered.isAssignableFrom(cls)) {
                return true;
            }
        }
        for (Class<?> c = cls; c != null && c != BlockEntity.class && c != Object.class; c = c.getSuperclass()) {
            String cName = c.getName();
            for (String prefix : MAIN_THREAD_BE_PREFIXES) {
                if (cName.startsWith(prefix)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static RegionGate gateOf(Level level) {
        return (level instanceof RegionGateProvider provider) ? provider.mt_region$getGate() : null;
    }

    private static boolean ownsChunkKey(Level level, long chunkKey) {
        RegionGate gate = gateOf(level);
        return gate == null || !gate.engine().isLive() || gate.owns(chunkKey);
    }

    private static void postToGate(RegionGate gate, long chunkKey, Runnable task) {
        gate.post(chunkKey, new Handoff() {
            @Override
            public long chunkKey() {
                return chunkKey;
            }

            @Override
            public void run(Region owner) {
                task.run();
            }
        });
    }
}
