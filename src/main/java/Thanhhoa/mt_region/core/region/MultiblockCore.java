package Thanhhoa.mt_region.core.region;

import Thanhhoa.mt_region.api.MultiblockAdapter;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Lõi phase multiblock, mỗi level một instance. Gom ticker theo cụm rồi chạy sau barrier region.
 * Region neo mượn chunk trong footprint rồi chạy job trên RegionScheduler. Cụm chưa ổn định chạy trên Main.
 */
public final class MultiblockCore {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final List<MultiblockAdapter> ADAPTERS = new CopyOnWriteArrayList<>();

    private final Map<Object, Job> jobs = new LinkedHashMap<>();

    public static void register(MultiblockAdapter adapter) {
        ADAPTERS.add(adapter);
    }

    public static boolean hasAdapters() {
        return !ADAPTERS.isEmpty();
    }

    /** @return true nếu ticker đã được nhận vào phase multiblock. */
    public boolean offer(BlockEntity be, TickingBlockEntity ticker) {
        if (be == null) {
            return false;
        }
        for (MultiblockAdapter adapter : ADAPTERS) {
            Object group = adapter.groupOf(be);
            if (group != null) {
                jobs.computeIfAbsent(group, g -> new Job(adapter, g)).tickers.add(ticker);
                return true;
            }
        }
        return false;
    }

    /** Nhận một việc không đến từ block entity (ví dụ mạng ống). */
    void offerGroup(Object group, MultiblockAdapter adapter, TickingBlockEntity ticker) {
        jobs.computeIfAbsent(group, g -> new Job(adapter, g)).tickers.add(ticker);
    }

    /** Gọi sau khi barrier STAGE_POST đã xong. */
    public void run(RegionDriver driver, RegionEngine engine) {
        if (jobs.isEmpty()) {
            return;
        }
        List<Job> main = new ArrayList<>();
        List<Job> merged = new ArrayList<>();
        for (Map.Entry<Object, Job> entry : jobs.entrySet()) {
            Job job = entry.getValue();
            if (driver == null || !engine.isLive() || !RegionEngine.MULTI_THREAD_ENABLED
                    || job.adapter.unstable(entry.getKey())) {
                main.add(job);
                continue;
            }
            // Nới 1 chunk để máy đụng được hàng xóm ngay ngoài vỏ.
            for (long key : job.adapter.footprint(entry.getKey())) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        job.chunks.add(ChunkPos.asLong(ChunkPos.getX(key) + dx, ChunkPos.getZ(key) + dz));
                    }
                }
            }
            // Các job đè footprint nhau nhập làm một để chạy tuần tự.
            for (int i = merged.size() - 1; i >= 0; i--) {
                Job other = merged.get(i);
                if (other.chunks.longStream().anyMatch(job.chunks::contains)) {
                    job.chunks.addAll(other.chunks);
                    job.tickers.addAll(other.tickers);
                    merged.remove(i);
                    i = merged.size(); // footprint vừa nở: quét lại
                }
            }
            merged.add(job);
        }
        Map<Region, List<Job>> byAnchor = new LinkedHashMap<>();
        for (Job job : merged) {
            Region anchor = engine.chunkIndex.regionOf(ChunkPos.asLong(job.tickers.get(0).getPos()));
            if (anchor == null || anchor.closed || anchor.state != RegionState.ACTIVE
                    || anchor.pendingForward.get() != null) {
                main.add(job);
            } else {
                byAnchor.computeIfAbsent(anchor, r -> new ArrayList<>()).add(job);
            }
        }
        if (!byAnchor.isEmpty()) {
            driver.runMultiblockBatch(new ArrayList<>(byAnchor.keySet()), region -> {
                for (Job job : byAnchor.get(region)) {
                    region.borrowed = job.chunks;
                    try {
                        tick(job);
                    } finally {
                        region.borrowed = null;
                    }
                }
            });
        }
        main.forEach(MultiblockCore::tick);
        jobs.clear();
    }

    private static void tick(Job job) {
        for (TickingBlockEntity ticker : job.tickers) {
            if (ticker.isRemoved()) {
                continue;
            }
            try {
                ticker.tick();
            } catch (Throwable t) {
                LOGGER.error("[MT_Region] multiblock tick lỗi tại {}", ticker.getPos(), t);
            }
        }
    }

    private static final class Job {
        final MultiblockAdapter adapter;
        final List<TickingBlockEntity> tickers = new ArrayList<>();
        final LongSet chunks = new LongOpenHashSet();

        Job(MultiblockAdapter adapter, Object group) {
            this.adapter = adapter;
        }
    }
}
