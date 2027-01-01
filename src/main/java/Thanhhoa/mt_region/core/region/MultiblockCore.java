package Thanhhoa.mt_region.core.region;

import Thanhhoa.mt_region.api.MultiblockAdapter;
import Thanhhoa.mt_region.api.NetworkAdapter;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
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
 * Lõi phase chung cho Multiblock và mạng ống dẫn/dây dẫn ({@link NetworkAdapter}), mỗi level một instance.
 * Gom ticker theo cụm/mạng rồi chạy trong <b>1 barrier duy nhất</b> sau {@code STAGE_POST}.
 * <ul>
 *   <li>Các cụm/mạng không đụng footprint (đã nới halo) chạy song song trên {@link RegionScheduler}.</li>
 *   <li>Các cụm/mạng giao nhau tự gộp thành 1 job nối đuôi (không thêm barrier phụ).</li>
 *   <li>Nếu chỉ có &lt; 2 region neo độc lập, chạy thẳng trên Main (0 chi phí barrier).</li>
 *   <li>Cụm/mạng {@code unstable} chạy an toàn trên Main.</li>
 * </ul>
 */
public final class MultiblockCore {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final List<MultiblockAdapter> ADAPTERS = new CopyOnWriteArrayList<>();

    private final Map<Object, Job> jobs = new LinkedHashMap<>();

    public static void register(MultiblockAdapter adapter) {
        ADAPTERS.add(adapter);
    }

    /** Đăng ký {@link NetworkAdapter} dùng chung phase/barrier với multiblock (0 thêm barrier). */
    public static void register(NetworkAdapter adapter) {
        ADAPTERS.add(new NetworkBridge(adapter));
    }

    public static boolean hasAdapters() {
        return !ADAPTERS.isEmpty();
    }

    /**
     * Lọc nhanh theo {@code ticker.getType()} trước khi gọi {@code level.getBlockEntity(pos)}.
     * Trả {@code false} nếu chắc chắn không có adapter nào quản lý mod của BE này.
     */
    public static boolean mayMatchType(String typeId) {
        int n = ADAPTERS.size();
        if (n == 0 || typeId == null) {
            return false;
        }
        int colon = typeId.indexOf(':');
        String modId = colon > 0 ? typeId.substring(0, colon) : null;
        for (int i = 0; i < n; i++) {
            String amod = ADAPTERS.get(i).modId();
            if (amod == null || amod.equals(modId)) {
                return true;
            }
        }
        return false;
    }

    /** @return true nếu ticker đã được nhận vào phase multiblock/mạng. */
    public boolean offer(BlockEntity be, TickingBlockEntity ticker) {
        if (be == null) {
            return false;
        }
        for (int i = 0, n = ADAPTERS.size(); i < n; i++) {
            MultiblockAdapter adapter = ADAPTERS.get(i);
            Object group = adapter.groupOf(be);
            if (group != null) {
                jobs.computeIfAbsent(group, g -> new Job(adapter)).tickers.add(ticker);
                return true;
            }
        }
        return false;
    }

    /** Gọi sau khi barrier STAGE_POST đã xong. */
    public void run(RegionDriver driver, RegionEngine engine) {
        if (jobs.isEmpty()) {
            return;
        }
        List<Job> main = new ArrayList<>();
        List<Job> merged = new ArrayList<>();
        // Ánh xạ chunkKey -> Job đại diện để gộp các cụm/mạng đè footprint trong O(số chunk) thay vì quét đôi O(K^2).
        Long2ObjectOpenHashMap<Job> chunkOwner = new Long2ObjectOpenHashMap<>();
        for (Map.Entry<Object, Job> entry : jobs.entrySet()) {
            Job job = entry.getValue();
            Object group = entry.getKey();
            if (driver == null || !engine.isLive() || !RegionEngine.MULTI_THREAD_ENABLED
                    || job.adapter.unstable(group)) {
                main.add(job);
                continue;
            }
            int halo = (job.adapter instanceof NetworkBridge nb) ? nb.halo : 1;
            LongSet fp = job.adapter.footprint(group);
            if (fp.isEmpty()) {
                main.add(job);
                continue;
            }
            // Nới theo halo để máy kề ống / vỏ multiblock nằm trong cùng vùng mượn.
            LongIterator it = fp.iterator();
            while (it.hasNext()) {
                long key = it.nextLong();
                int cx = ChunkPos.getX(key);
                int cz = ChunkPos.getZ(key);
                for (int dx = -halo; dx <= halo; dx++) {
                    for (int dz = -halo; dz <= halo; dz++) {
                        job.chunks.add(ChunkPos.asLong(cx + dx, cz + dz));
                    }
                }
            }
            // Gộp mọi job đã có chung chunk với job hiện tại về cùng 1 đại diện.
            Job target = job;
            LongIterator cit = job.chunks.iterator();
            while (cit.hasNext()) {
                long ck = cit.nextLong();
                Job existing = chunkOwner.get(ck);
                if (existing == null) {
                    continue;
                }
                while (existing.parent != null) {
                    existing = existing.parent;
                }
                if (existing != target) {
                    if (existing.chunks.size() >= target.chunks.size()) {
                        absorb(existing, target);
                        target = existing;
                    } else {
                        absorb(target, existing);
                    }
                }
            }
            LongIterator regIt = target.chunks.iterator();
            while (regIt.hasNext()) {
                chunkOwner.put(regIt.nextLong(), target);
            }
            if (!target.listed) {
                target.listed = true;
                merged.add(target);
            }
        }
        Map<Region, List<Job>> byAnchor = new LinkedHashMap<>();
        for (int i = 0, n = merged.size(); i < n; i++) {
            Job job = merged.get(i);
            if (job.parent != null) {
                continue;
            }
            Region anchor = engine.chunkIndex.regionOf(ChunkPos.asLong(job.tickers.get(0).getPos()));
            if (anchor == null || anchor.closed || anchor.state != RegionState.ACTIVE
                    || anchor.pendingForward.get() != null) {
                main.add(job);
            } else {
                byAnchor.computeIfAbsent(anchor, r -> new ArrayList<>()).add(job);
            }
        }
        // Dưới 2 region neo độc lập thì chạy thẳng trên Main để tránh phí đánh thức barrier.
        if (byAnchor.size() >= 2) {
            driver.runMultiblockBatch(new ArrayList<>(byAnchor.keySet()), region -> {
                List<Job> list = byAnchor.get(region);
                for (int i = 0, n = list.size(); i < n; i++) {
                    Job job = list.get(i);
                    region.borrowed = job.chunks;
                    try {
                        tick(job);
                    } finally {
                        region.borrowed = null;
                    }
                }
            });
        } else if (byAnchor.size() == 1) {
            for (List<Job> list : byAnchor.values()) {
                main.addAll(list);
            }
        }
        for (int i = 0, n = main.size(); i < n; i++) {
            tick(main.get(i));
        }
        jobs.clear();
    }

    private static void absorb(Job keep, Job drop) {
        drop.parent = keep;
        keep.chunks.addAll(drop.chunks);
        keep.tickers.addAll(drop.tickers);
    }

    private static void tick(Job job) {
        List<TickingBlockEntity> tickers = job.tickers;
        for (int i = 0, n = tickers.size(); i < n; i++) {
            TickingBlockEntity ticker = tickers.get(i);
            if (ticker.isRemoved()) {
                continue;
            }
            try {
                ticker.tick();
            } catch (Throwable t) {
                LOGGER.error("[MT_Region] multiblock/network tick lỗi tại {}", ticker.getPos(), t);
            }
        }
    }

    private static final class NetworkBridge implements MultiblockAdapter {
        final NetworkAdapter delegate;
        final int halo;

        NetworkBridge(NetworkAdapter delegate) {
            this.delegate = delegate;
            this.halo = Math.max(0, delegate.haloChunks());
        }

        @Override
        public String modId() {
            return delegate.modId();
        }

        @Override
        public Object groupOf(BlockEntity be) {
            return delegate.networkOf(be);
        }

        @Override
        public LongSet footprint(Object group) {
            return delegate.footprint(group);
        }

        @Override
        public boolean unstable(Object group) {
            return delegate.unstable(group);
        }
    }

    private static final class Job {
        final MultiblockAdapter adapter;
        final List<TickingBlockEntity> tickers = new ArrayList<>();
        final LongSet chunks = new LongOpenHashSet();
        Job parent;
        boolean listed;

        Job(MultiblockAdapter adapter) {
            this.adapter = adapter;
        }
    }
}
