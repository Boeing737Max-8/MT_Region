package Thanhhoa.mt_region.core.gate;

import Thanhhoa.mt_region.core.link.EdgeLevel;
import Thanhhoa.mt_region.core.link.LinkKind;
import Thanhhoa.mt_region.core.region.ChunkIndex;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionEngine;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import net.minecraft.world.level.ChunkPos;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Tầng 2: Cổng RegionGate (Mục 3 & 5). Mọi điểm móc ở Tầng 3 chỉ khai báo footprint và gọi qua cổng này.
 */
public final class RegionGate {
    public static final int MAX_ATOMIC_RETRIES = 40;
    public static final int MAX_RETRY_ENTRIES = 65536;

    /** Gợi ý gộp (Mục 5): quá ngưỡng trong một cửa sổ thì requestLink NEAR một lần. */
    public static final int HINT_THRESHOLD = 64;
    public static final int HINT_WINDOW_TICKS = 200;
    public static final int HINT_MAX_ENTRIES = 1024;

    public enum AtomicStatus {
        RUN,
        RETRY_LATER,
        REFUSE
    }

    public enum DeclareStatus {
        OK,
        OK_SOFT,
        REFUSED,
        RETRY_LATER
    }

    private static final class HintState {
        final Long2LongOpenHashMap counts = new Long2LongOpenHashMap(); // key=(min<<32|max), val=(hinted<<32|count)
        long windowStart = Long.MIN_VALUE;
    }

    private final RegionEngine engine;
    private final ConcurrentHashMap<Long, AtomicInteger> atomicRetries = new ConcurrentHashMap<>();
    private final HintState hints = new HintState();

    public RegionGate(RegionEngine engine) {
        this.engine = engine;
    }

    public RegionEngine engine() {
        return engine;
    }

    public boolean owns(long chunkKey) {
        return engine.owns(chunkKey);
    }

    /** Neighbor update nguồn -> đích có phải đi qua inbox không. */
    public boolean mustPost(long sourceChunk, long targetChunk) {
        return engine.mustPost(sourceChunk, targetChunk);
    }

    /** Gửi task sang chủ của task.chunkKey(). Trả false nếu chunk không còn đăng ký (task bị bỏ). */
    public boolean post(Handoff task) {
        return engine.send(task);
    }

    /** Mục 15.3: Yêu cầu đọc xuyên biên từ replyChunk sang targetChunk và nhận kết quả qua onReply (trễ 2 tick). */
    public <T> boolean requestRead(
            long targetChunk,
            long replyChunk,
            Function<Region, T> reader,
            Consumer<T> onReply
    ) {
        return ReadWithReply.request(this, targetChunk, replyChunk, reader, onReply);
    }

    /**
     * Mục 15.4: Chuyển quyền sở hữu entity (entityId) sang region chủ của {@code toChunk}
     * và tùy chọn chạy {@code onTransferred} trên region đích.
     */
    public boolean transferEntity(int entityId, long toChunk, Runnable onTransferred) {
        Region acting = engine.acting();
        if (acting != null) {
            acting.untrackEntity(entityId);
        }
        return post(new Handoff() {
            @Override
            public long chunkKey() {
                return toChunk;
            }

            @Override
            public void run(Region owner) {
                owner.trackEntity(entityId, toChunk);
                if (onTransferred != null) {
                    onTransferred.run();
                }
            }
        });
    }

    /** Giữ chữ ký cũ: chunkKey phải trùng task.chunkKey(). */
    public boolean post(long chunkKey, Handoff task) {
        return engine.send(task);
    }

    /** Gợi ý gộp khi worker hiện tại chạm tới một chunk ngoài region. */
    public void hintCrossRegion(long targetChunk, int weight) {
        Region acting = engine.acting();
        if (acting == null || acting.chunks.isEmpty()) {
            return;
        }
        long ownChunk = acting.chunks.iterator().nextLong();
        noteCrossRegion(ownChunk, targetChunk, weight);
    }

    /** Gửi task nguồn -> đích, kèm gợi ý gộp có giới hạn. Trả false nếu task bị bỏ. */
    public boolean postWithHint(long sourceChunk, long targetChunk, Handoff task) {
        boolean accepted = engine.send(task);
        noteCrossRegion(sourceChunk, targetChunk, 1);
        return accepted;
    }

    /**
     * Gợi ý gộp (Mục 5): đếm số lần region của sourceChunk phải với sang region của targetChunk; quá ngưỡng trong một
     * cửa sổ thì requestLink NEAR một lần để hai bên về chung một chủ. Dùng chung cho post và cho truy vấn entity.
     */
    private void noteCrossRegion(long sourceChunk, long targetChunk, int weight) {
        if (sourceChunk == targetChunk) {
            return;
        }
        ChunkIndex.ChunkEntry es = engine.chunkIndex.getEntry(sourceChunk);
        ChunkIndex.ChunkEntry ed = engine.chunkIndex.getEntry(targetChunk);
        if (es == null || ed == null) {
            return;
        }
        Region rs = es.state.region.resolve();
        Region rd = ed.state.region.resolve();
        if (rs == rd) {
            return;
        }
        long now = engine.tick();
        long minId = Math.min(rs.id, rd.id);
        long maxId = Math.max(rs.id, rd.id);
        long key = (minId << 32) | (maxId & 0xFFFFFFFFL);
        boolean shouldLink = false;
        synchronized (hints) {
            if (now - hints.windowStart >= HINT_WINDOW_TICKS) {
                hints.counts.clear();
                hints.windowStart = now;
            }
            long packed = hints.counts.get(key);
            if (packed == 0L && hints.counts.size() >= HINT_MAX_ENTRIES) {
                return;
            }
            long count = (packed & 0xFFFFFFFFL) + weight;
            boolean hinted = (packed >>> 32) != 0L;
            if (count > HINT_THRESHOLD && !hinted) {
                hinted = true;
                shouldLink = true;
            }
            hints.counts.put(key, (hinted ? 0x1_0000_0000L : 0L) | (count & 0xFFFFFFFFL));
        }
        if (shouldLink) {
            engine.metrics.hintMerges.increment();
            engine.requestLink(sourceChunk, targetChunk, EdgeLevel.NEAR);
        }
    }

    /**
     * Truy vấn entity trên worker. Trả true khi MỌI chunk của footprint thuộc region đang chạy.
     * Không gọi noteCrossRegion/gợi ý gộp từ truy vấn đọc (mục tiêu là không gộp).
     * Ngoài worker (Main, engine chưa chạy) luôn trả true.
     */
    public boolean ownsFootprint(int minChunkX, int maxChunkX, int minChunkZ, int maxChunkZ) {
        Region acting = engine.acting();
        if (acting == null) {
            return true;
        }
        for (int x = minChunkX; x <= maxChunkX; x++) {
            for (int z = minChunkZ; z <= maxChunkZ; z++) {
                if (!engine.ownsAs(acting, ChunkPos.asLong(x, z))) {
                    return false;
                }
            }
        }
        return true;
    }

    public void touchEdge(long a, long b) {
        engine.touchEdge(a, b);
    }

    public void touchChunk(long chunkKey) {
        engine.touchChunk(chunkKey);
    }

    public void markDirty(long blockPosLong) {
        engine.markDirty(blockPosLong);
    }

    public void defer(int ticks, Runnable task) {
        engine.defer(ticks, task);
    }

    private static final class Scan {
        Region base;
        long baseChunk;
        long mismatchChunk;
        boolean mismatch;
        boolean notReady;
    }

    private Scan scan(long[] footprintChunks) {
        Scan s = new Scan();
        for (long ck : footprintChunks) {
            ChunkIndex.ChunkEntry e = engine.chunkIndex.getEntry(ck);
            if (e == null) {
                continue; // chunk chưa đăng ký (chưa load) không thuộc footprint
            }
            ChunkIndex.State st = e.state;
            if (!st.ready) {
                s.notReady = true;
                continue;
            }
            Region r = st.region.resolve();
            if (s.base == null) {
                s.base = r;
                s.baseChunk = ck;
            } else if (r != s.base && !s.mismatch) {
                s.mismatch = true;
                s.mismatchChunk = ck;
            }
        }
        return s;
    }

    /**
     * RUN khi mọi chunk đã đăng ký của footprint đều ready và thuộc cùng một region, và caller đang ở đúng region đó
     * (hoặc ngoài driver trên Main). Khác region: requestLink(NEAR) rồi gộp ĐỒNG BỘ ngay (engine.settle) và kiểm lại
     * trong cùng lời gọi, nên piston/nổ chéo biên chạy ngay lần đầu. Gộp đồng bộ không được (đang trong task của
     * region khác, gate bận, bị chặn thrash) thì RETRY_LATER để driver gộp cuối tick; quá 40 lần thì REFUSE.
     */
    public AtomicStatus atomic(long opKey, long[] footprintChunks) {
        if (footprintChunks == null || footprintChunks.length == 0 || !engine.isLive()) {
            return AtomicStatus.RUN;
        }
        for (int round = 0; round < 8; round++) {
            Scan s = scan(footprintChunks);
            if (s.base == null) {
                return s.notReady ? retry(opKey) : AtomicStatus.RUN;
            }
            if (!s.mismatch && !s.notReady) {
                if (!engine.canRunIn(s.base)) {
                    return retry(opKey);
                }
                atomicRetries.remove(opKey);
                s.base.lastUpdateTick = engine.tick();
                s.base.edges.touchWithin(footprintChunks, engine.tick());
                engine.metrics.atomicRun.increment();
                return AtomicStatus.RUN;
            }
            if (!s.mismatch) {
                return retry(opKey); // chỉ còn chunk chưa ready: driver sẽ áp batch
            }
            RegionEngine.LinkResult res = engine.requestLink(s.baseChunk, s.mismatchChunk, EdgeLevel.NEAR);
            if (res == RegionEngine.LinkResult.REFUSED_CAP) {
                atomicRetries.remove(opKey);
                engine.metrics.atomicRefuse.increment();
                return AtomicStatus.REFUSE;
            }
            if (res == RegionEngine.LinkResult.BRIDGE_LINKED) {
                // Hai region cross-link: atomic không gộp được; trả REFUSE cho caller biết phải dùng inbox.
                // (atomic qua biên cross-link phải chuyển thành post bởi caller bên trên mixin)
                atomicRetries.remove(opKey);
                engine.metrics.atomicRefuse.increment();
                return AtomicStatus.REFUSE;
            }
            boolean linked = res == RegionEngine.LinkResult.MERGING || res == RegionEngine.LinkResult.SAME_REGION;
            if (linked && engine.settle(s.baseChunk, s.mismatchChunk)) {
                continue; // đã cùng region: quét lại footprint
            }
            return retry(opKey);
        }
        return retry(opKey);
    }

    private AtomicStatus retry(long opKey) {
        if (atomicRetries.size() >= MAX_RETRY_ENTRIES) {
            atomicRetries.clear();
        }
        int tries = atomicRetries.computeIfAbsent(opKey, k -> new AtomicInteger(0)).incrementAndGet();
        if (tries > MAX_ATOMIC_RETRIES) {
            atomicRetries.remove(opKey);
            engine.metrics.atomicRefuse.increment();
            return AtomicStatus.REFUSE;
        }
        engine.metrics.atomicRetry.increment();
        return AtomicStatus.RETRY_LATER;
    }

    // ---------------------------------------------------------------- liên kết FAR cho mod khác

    public DeclareStatus declareLink(long chunkA, long chunkB, LinkKind kind, Object owner) {
        if (kind == LinkKind.LATE_OK) {
            return DeclareStatus.OK_SOFT;
        }
        RegionEngine.LinkResult res = engine.requestLink(chunkA, chunkB, EdgeLevel.FAR, owner);
        return switch (res) {
            case SAME_REGION, MERGING -> DeclareStatus.OK;
            case BRIDGE_LINKED -> DeclareStatus.OK_SOFT; // 2 region cross-link, giao tiếp qua inbox
            case REFUSED_CAP -> DeclareStatus.REFUSED;
            case RETRY_LATER, BLOCKED -> DeclareStatus.RETRY_LATER;
        };
    }

    public DeclareStatus declareLink(long chunkA, long chunkB, LinkKind kind) {
        return declareLink(chunkA, chunkB, kind, null);
    }

    /** Gỡ liên kết FAR; không bao giờ chờ. */
    public void removeLink(long chunkA, long chunkB, Object owner) {
        engine.removeLink(chunkA, chunkB, owner);
    }

    public void removeLink(long chunkA, long chunkB) {
        engine.removeLink(chunkA, chunkB, null);
    }

    /** Làm mới lastActive của cạnh FAR (mod gọi định kỳ để không bị cảnh báo idle). */
    public void touchLink(long chunkA, long chunkB, Object owner) {
        engine.touchLink(chunkA, chunkB, owner);
    }
}
