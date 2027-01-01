package Thanhhoa.mt_region.core.region;

import Thanhhoa.mt_region.core.link.EdgeSet;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;

/**
 * endOfTick của một region (Mục 4.5): nhả cạnh NEAR hết hạn, tìm thành phần liên thông, tách region.
 * Chỉ được gọi từ vòng lặp driver (không từ trong task).
 */
public final class RegionSplit {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Tuổi tối thiểu của region trước khi được tách (tránh tách ngay sau khi vừa gộp). */
    public static final long MIN_REGION_AGE_TICKS = 100L;

    private final RegionEngine eng;

    public RegionSplit(RegionEngine eng) {
        this.eng = eng;
    }

    public void endOfTick(Region r, long now) {
        if (r.closed || r.state != RegionState.ACTIVE) {
            eng.watch.remove(r);
            return;
        }
        if (r.chunks.isEmpty()) {
            eng.retireEmpty(r); // rỗng: đóng nếu không ai gộp vào/ra; nếu không thì để lượt sau
            if (r.closed) {
                return;
            }
        }

        // 1. Nhả cạnh NEAR hết hạn. Điều kiện: inbox rỗng, không có DIRTY, và region không có bất kỳ update nào trong NEAR_IDLE_TICKS.
        boolean idle = r.inbox.isEmpty() && r.dirty.isEmpty() && (now - r.lastUpdateTick >= EdgeSet.NEAR_IDLE_TICKS);
        if (idle && r.edges.nearCount() > 0) {
            List<EdgeSet.Edge> expired = new ArrayList<>();
            int n = r.edges.expireNear(now, expired);
            if (n > 0) {
                for (EdgeSet.Edge e : expired) {
                    eng.markReleased(e.chunkA, e.chunkB, now);
                }
                eng.metrics.edgesExpired.add(n);
                r.splitCheck = true;
            }
        }
        // Xóa cross-link khi region đã idle hoàn toàn (không còn hoạt động biên nào)
        if (idle && r.crossLinked) {
            r.crossLinked = false;
            r.bridgeChunks.clear();
        }
        // 2. Cảnh báo FAR idle quá lâu (tripwire, không tự nhả).
        if (r.edges.farCount() > 0) {
            for (EdgeSet.Edge e : r.edges.all()) {
                if (e.level == Thanhhoa.mt_region.core.link.EdgeLevel.FAR && !e.warned
                        && now - e.lastActiveTick >= EdgeSet.FAR_WARN_IDLE_TICKS) {
                    e.warned = true;
                    LOGGER.warn("[MT_Region] cạnh FAR idle >= {} tick: region {} chunks {}-{} owner={}",
                            EdgeSet.FAR_WARN_IDLE_TICKS, r.id, e.chunkA, e.chunkB, e.owner);
                }
            }
        }

        if (r.chunks.size() > 1 && r.edges.size() == 0) {
            r.splitCheck = true; // nhiều chunk mà không còn cạnh nào: chắc chắn rời rạc
        }
        if (!r.splitCheck) {
            if (r.edges.size() == 0 && !r.crossLinked) {
                eng.watch.remove(r);
            }
            return;
        }
        if (r.chunks.size() <= 1) {
            r.splitCheck = false;
            if (r.edges.size() == 0 && !r.crossLinked) {
                eng.watch.remove(r);
            }
            return;
        }

        // 3. Thành phần liên thông trên (chunks, edges).
        List<LongArrayList> comps = components(r);
        if (comps.size() <= 1) {
            r.splitCheck = false;
            return;
        }
        if (now - r.createdTick < MIN_REGION_AGE_TICKS) {
            return; // giữ splitCheck, thử lại sau
        }

        // 4. Tách: đóng gate (có sentinel), tạo con, repoint, đóng inbox, trả task.
        if (!r.tryRetire()) {
            eng.metrics.splitDeferred.increment();
            return;
        }
        Region[] kids = new Region[comps.size()];
        Long2IntOpenHashMap compOf = new Long2IntOpenHashMap();
        compOf.defaultReturnValue(-1);
        for (int i = 0; i < comps.size(); i++) {
            Region kid = eng.newRegion();
            kids[i] = kid;
            for (long ck : comps.get(i)) {
                kid.chunks.add(ck);
                compOf.put(ck, i);
            }
            kid.committed = kid.chunks.size();
            kid.lastUpdateTick = r.lastUpdateTick;
        }
        for (EdgeSet.Edge e : r.edges.all()) {
            int i = compOf.get(e.chunkA);
            if (i >= 0) {
                kids[i].edges.adopt(e);
            }
        }
        LongIterator it = r.dirty.iterator();
        while (it.hasNext()) {
            long pos = it.nextLong();
            int i = compOf.get(ChunkPos.asLong(BlockPos.getX(pos) >> 4, BlockPos.getZ(pos) >> 4));
            if (i >= 0) {
                kids[i].dirty.add(pos);
            }
        }
        distributeEntities(r, compOf, kids);
        for (Region kid : kids) {
            eng.table.put(kid.id, kid);
            for (long ck : kid.chunks) {
                eng.chunkIndex.repoint(ck, kid, true);
            }
        }
        r.edges = new EdgeSet();
        r.dirty.clear();
        r.chunks.clear();
        r.bridgeChunks.clear();
        eng.finishRetire(r);
        for (Region kid : kids) {
            if (kid.edges.size() > 0) {
                eng.watch.add(kid);
            }
            if (!kid.dirty.isEmpty()) {
                eng.active.add(kid);
            }
        }
        eng.metrics.splits.increment();
    }

    /**
     * Rã một region thành 2 region con và đánh dấu cross-link trên cả hai.
     * Giao tiếp tại biên giữa 2 region con sẽ đi qua inbox (chấp nhận trễ 1 tick).
     */
    public boolean splitIntoTwoRegions(Region r, long now) {
        if (r.closed || r.state != RegionState.ACTIVE || r.chunks.size() < 2) {
            return false;
        }
        if (now - r.createdTick < MIN_REGION_AGE_TICKS) {
            return false;
        }
        long[] all = r.chunks.toLongArray();
        java.util.Arrays.sort(all);
        int half = all.length / 2;

        LongArrayList groupA = new LongArrayList(half);
        LongArrayList groupB = new LongArrayList(all.length - half);
        for (int i = 0; i < all.length; i++) {
            if (i < half) {
                groupA.add(all[i]);
            } else {
                groupB.add(all[i]);
            }
        }

        if (!r.tryRetire()) {
            eng.metrics.splitDeferred.increment();
            return false;
        }

        Region kidA = eng.newRegion();
        Region kidB = eng.newRegion();
        Long2IntOpenHashMap compOf = new Long2IntOpenHashMap();
        compOf.defaultReturnValue(-1);
        for (long ck : groupA) {
            kidA.chunks.add(ck);
            compOf.put(ck, 0);
        }
        for (long ck : groupB) {
            kidB.chunks.add(ck);
            compOf.put(ck, 1);
        }
        kidA.committed = kidA.chunks.size();
        kidB.committed = kidB.chunks.size();

        // Phân phối cạnh nội bộ; cạnh vượt biên thì ghi nhận bridgeChunks để giao tiếp qua inbox
        for (EdgeSet.Edge e : r.edges.all()) {
            int ia = compOf.get(e.chunkA);
            int ib = compOf.get(e.chunkB);
            if (ia == 0 && ib == 0) {
                kidA.edges.adopt(e);
            } else if (ia == 1 && ib == 1) {
                kidB.edges.adopt(e);
            } else if (ia >= 0 && ib >= 0) {
                kidA.bridgeChunks.add(ia == 0 ? e.chunkA : e.chunkB);
                kidB.bridgeChunks.add(ib == 1 ? e.chunkB : e.chunkA);
            }
        }
        if (kidA.bridgeChunks.isEmpty() && !groupA.isEmpty() && !groupB.isEmpty()) {
            kidA.bridgeChunks.add(groupA.getLong(groupA.size() - 1));
            kidB.bridgeChunks.add(groupB.getLong(0));
        }

        LongIterator dit = r.dirty.iterator();
        while (dit.hasNext()) {
            long pos = dit.nextLong();
            int i = compOf.get(ChunkPos.asLong(BlockPos.getX(pos) >> 4, BlockPos.getZ(pos) >> 4));
            if (i == 0) {
                kidA.dirty.add(pos);
            } else if (i == 1) {
                kidB.dirty.add(pos);
            }
        }

        kidA.crossLinked = true;
        kidB.crossLinked = true;
        kidA.lastUpdateTick = now;
        kidB.lastUpdateTick = now;
        kidA.splitCheck = kidA.chunks.size() > 1;
        kidB.splitCheck = kidB.chunks.size() > 1;

        distributeEntities(r, compOf, kidA, kidB);

        eng.table.put(kidA.id, kidA);
        eng.table.put(kidB.id, kidB);
        for (long ck : kidA.chunks) {
            eng.chunkIndex.repoint(ck, kidA, true);
        }
        for (long ck : kidB.chunks) {
            eng.chunkIndex.repoint(ck, kidB, true);
        }

        r.edges = new EdgeSet();
        r.dirty.clear();
        r.chunks.clear();
        r.bridgeChunks.clear();
        eng.finishRetire(r);

        if (kidA.edges.size() > 0 || kidA.crossLinked) {
            eng.watch.add(kidA);
        }
        if (!kidA.dirty.isEmpty()) {
            eng.active.add(kidA);
        }
        if (kidB.edges.size() > 0 || kidB.crossLinked) {
            eng.watch.add(kidB);
        }
        if (!kidB.dirty.isEmpty()) {
            eng.active.add(kidB);
        }

        eng.metrics.splits.increment();
        return true;
    }

    private static void distributeEntities(Region from, Long2IntOpenHashMap compOf, Region... kids) {
        if (!from.entityChunks.isEmpty()) {
            for (Int2LongMap.Entry e : from.entityChunks.int2LongEntrySet()) {
                long ck = e.getLongValue();
                int idx = compOf.get(ck);
                if (idx >= 0 && idx < kids.length) {
                    kids[idx].entityChunks.put(e.getIntKey(), ck);
                }
            }
            from.entityChunks.clear();
        }
        if (!from.pendingChunkInboxes.isEmpty()) {
            long[] pendingKeys = from.pendingChunkInboxes.drainToLongArray();
            for (long ck : pendingKeys) {
                int idx = compOf.get(ck);
                if (idx >= 0 && idx < kids.length) {
                    kids[idx].pendingChunkInboxes.add(ck);
                }
            }
        }
        if (from.hasInTransit()) {
            for (var e : from.inTransit.long2ObjectEntrySet()) {
                int idx = compOf.get(e.getValue().chunkKey());
                if (idx >= 0 && idx < kids.length) {
                    Region kid = kids[idx];
                    if (kid.inTransit == null) {
                        kid.inTransit = new Long2ObjectOpenHashMap<>(2);
                    }
                    kid.inTransit.put(e.getLongKey(), e.getValue());
                }
            }
            from.inTransit.clear();
        }
    }

    private static List<LongArrayList> components(Region r) {
        Long2ObjectOpenHashMap<LongArrayList> adj = new Long2ObjectOpenHashMap<>();
        for (EdgeSet.Edge e : r.edges.all()) {
            if (!r.chunks.contains(e.chunkA) || !r.chunks.contains(e.chunkB)) {
                continue;
            }
            link(adj, e.chunkA, e.chunkB);
            link(adj, e.chunkB, e.chunkA);
        }
        List<LongArrayList> out = new ArrayList<>();
        LongOpenHashSet seen = new LongOpenHashSet();
        LongIterator it = r.chunks.iterator();
        while (it.hasNext()) {
            long start = it.nextLong();
            if (!seen.add(start)) {
                continue;
            }
            LongArrayList comp = new LongArrayList();
            LongArrayList stack = new LongArrayList();
            stack.add(start);
            while (!stack.isEmpty()) {
                long cur = stack.removeLong(stack.size() - 1);
                comp.add(cur);
                LongArrayList next = adj.get(cur);
                if (next != null) {
                    for (int i = 0; i < next.size(); i++) {
                        long n = next.getLong(i);
                        if (seen.add(n)) {
                            stack.add(n);
                        }
                    }
                }
            }
            out.add(comp);
        }
        return out;
    }

    private static void link(Long2ObjectOpenHashMap<LongArrayList> adj, long from, long to) {
        LongArrayList l = adj.get(from);
        if (l == null) {
            l = new LongArrayList();
            adj.put(from, l);
        }
        l.add(to);
    }
}
