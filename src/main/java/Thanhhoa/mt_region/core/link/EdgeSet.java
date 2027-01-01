package Thanhhoa.mt_region.core.link;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

/**
 * Tập cạnh liên kết (NEAR / FAR) lưu theo region/chunk (Mục 4.4.2 & 13.2).
 * Chỉ thread chủ được phép đọc/ghi trực tiếp. Cấp phát lười để region lẻ (0 cạnh) không tốn RAM.
 */
public final class EdgeSet {
    public static final long NEAR_IDLE_TICKS = 40L;
    public static final long NEAR_MIN_AGE_TICKS = 100L;
    public static final long FAR_WARN_IDLE_TICKS = 12000L;

    public static final class Edge {
        public final long chunkA;
        public final long chunkB;
        public final EdgeLevel level;
        public final long createdTick;
        public long lastActiveTick;
        public final Object owner; // null nếu NEAR
        public boolean warned;

        public Edge(long chunkA, long chunkB, EdgeLevel level, long nowTick, Object owner) {
            this.chunkA = Math.min(chunkA, chunkB);
            this.chunkB = Math.max(chunkA, chunkB);
            this.level = level;
            this.createdTick = nowTick;
            this.lastActiveTick = nowTick;
            this.owner = owner;
        }

        public boolean matches(long a, long b, EdgeLevel lvl, Object own) {
            long min = Math.min(a, b);
            long max = Math.max(a, b);
            if (this.chunkA != min || this.chunkB != max || this.level != lvl) {
                return false;
            }
            return lvl == EdgeLevel.NEAR || Objects.equals(this.owner, own);
        }

        public boolean touches(long chunkKey) {
            return chunkA == chunkKey || chunkB == chunkKey;
        }
    }

    private List<Edge> edges;
    private Long2ObjectOpenHashMap<ObjectArrayList<Edge>> adj;

    private void ensureInit() {
        if (edges == null) {
            edges = new ArrayList<>(2);
            adj = new Long2ObjectOpenHashMap<>(2);
        }
    }

    private void index(Edge e) {
        ensureInit();
        adj.computeIfAbsent(e.chunkA, k -> new ObjectArrayList<>()).add(e);
        if (e.chunkB != e.chunkA) {
            adj.computeIfAbsent(e.chunkB, k -> new ObjectArrayList<>()).add(e);
        }
    }

    private void drop(long ck, Edge e) {
        if (adj == null) {
            return;
        }
        ObjectArrayList<Edge> l = adj.get(ck);
        if (l == null) {
            return;
        }
        l.remove(e); // Edge không override equals nên là so sánh tham chiếu
        if (l.isEmpty()) {
            adj.remove(ck);
        }
    }

    private void unindex(Edge e) {
        drop(e.chunkA, e);
        if (e.chunkB != e.chunkA) {
            drop(e.chunkB, e);
        }
    }

    private Edge find(long a, long b, EdgeLevel lvl, Object own) {
        if (adj == null) {
            return null;
        }
        ObjectArrayList<Edge> l = adj.get(Math.min(a, b));
        if (l == null) {
            return null;
        }
        for (int i = 0; i < l.size(); i++) {
            Edge e = l.get(i);
            if (e.matches(a, b, lvl, own)) {
                return e;
            }
        }
        return null;
    }

    public void addOrTouch(long chunkA, long chunkB, EdgeLevel level, long nowTick, Object owner) {
        Edge e = find(chunkA, chunkB, level, owner);
        if (e != null) {
            e.lastActiveTick = nowTick;
            return;
        }
        ensureInit();
        e = new Edge(chunkA, chunkB, level, nowTick, owner);
        edges.add(e);
        index(e);
    }

    public boolean remove(long chunkA, long chunkB, EdgeLevel level, Object owner) {
        Edge e = find(chunkA, chunkB, level, owner);
        if (e == null) {
            return false;
        }
        edges.remove(e);
        unindex(e);
        return true;
    }

    public void removeAllTouching(long chunkKey) {
        if (adj == null || edges == null) {
            return;
        }
        ObjectArrayList<Edge> l = adj.get(chunkKey);
        if (l == null) {
            return; // phần lớn chunk unload không có cạnh nào: thoát ngay O(1)
        }
        for (Edge e : new ArrayList<>(l)) {
            unindex(e);
        }
        edges.removeIf(e -> e.touches(chunkKey));
    }

    public List<Edge> all() {
        return edges == null ? Collections.emptyList() : edges;
    }

    public void absorbFrom(EdgeSet other) {
        if (other.edges == null || other.edges.isEmpty()) {
            return;
        }
        ensureInit();
        for (Edge e : other.edges) {
            index(e);
        }
        this.edges.addAll(other.edges);
        other.edges.clear();
        other.adj.clear();
    }

    public int size() {
        return edges == null ? 0 : edges.size();
    }

    public int nearCount() {
        if (edges == null) {
            return 0;
        }
        int c = 0;
        for (Edge e : edges) {
            if (e.level == EdgeLevel.NEAR) {
                c++;
            }
        }
        return c;
    }

    public int farCount() {
        if (edges == null) {
            return 0;
        }
        int c = 0;
        for (Edge e : edges) {
            if (e.level == EdgeLevel.FAR) {
                c++;
            }
        }
        return c;
    }

    public void adopt(Edge e) {
        ensureInit();
        edges.add(e);
        index(e);
    }

    public void touchIfPresent(long a, long b, long nowTick) {
        if (adj == null) {
            return;
        }
        long min = Math.min(a, b);
        long max = Math.max(a, b);
        ObjectArrayList<Edge> l = adj.get(min);
        if (l == null) {
            return;
        }
        for (int i = 0; i < l.size(); i++) {
            Edge e = l.get(i);
            if (e.chunkB == max && e.lastActiveTick != nowTick) {
                e.lastActiveTick = nowTick;
            }
        }
    }

    public void touchWithin(LongOpenHashSet footprint, long nowTick) {
        if (edges == null) {
            return;
        }
        for (Edge e : edges) {
            if (footprint.contains(e.chunkA) && footprint.contains(e.chunkB)) {
                e.lastActiveTick = nowTick;
            }
        }
    }

    /** Phiên bản không cấp phát Set khi footprint nhỏ (piston/explosion). */
    public void touchWithin(long[] footprintChunks, long nowTick) {
        if (edges == null || edges.isEmpty()) {
            return;
        }
        int len = footprintChunks.length;
        if (len <= 16) {
            for (int i = 0; i < edges.size(); i++) {
                Edge e = edges.get(i);
                if (contains(footprintChunks, len, e.chunkA) && contains(footprintChunks, len, e.chunkB)) {
                    e.lastActiveTick = nowTick;
                }
            }
            return;
        }
        touchWithin(new LongOpenHashSet(footprintChunks), nowTick);
    }

    private static boolean contains(long[] arr, int len, long val) {
        for (int i = 0; i < len; i++) {
            if (arr[i] == val) {
                return true;
            }
        }
        return false;
    }

    public int expireNear(long nowTick, List<Edge> expiredOut) {
        if (edges == null || edges.isEmpty()) {
            return 0;
        }
        int count = 0;
        Iterator<Edge> it = edges.iterator();
        while (it.hasNext()) {
            Edge e = it.next();
            if (e.level == EdgeLevel.NEAR
                    && (nowTick - e.createdTick >= NEAR_MIN_AGE_TICKS)
                    && (nowTick - e.lastActiveTick >= NEAR_IDLE_TICKS)) {
                it.remove();
                unindex(e);
                expiredOut.add(e);
                count++;
            }
        }
        return count;
    }
}
