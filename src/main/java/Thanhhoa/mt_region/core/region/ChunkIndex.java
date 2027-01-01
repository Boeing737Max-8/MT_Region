package Thanhhoa.mt_region.core.region;

import net.minecraft.world.level.chunk.LevelChunk;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Nguồn sự thật duy nhất chunkKey -> (Region, ready).
 * (region, ready) nằm trong một object bất biến State, ghi một phát: reader không thể thấy cặp lệch nhau (lỗi L1).
 */
public final class ChunkIndex {
    public static final class State {
        public final Region region;
        public final boolean ready;

        public State(Region region, boolean ready) {
            this.region = region;
            this.ready = ready;
        }
    }

    public static final class ChunkEntry {
        public volatile State state;
        public volatile LevelChunk chunk;
        /** True khi chunk này đã được tính vào loadedNeighbors của 8 chunk lân cận (chỉ sửa dưới synchronized(ChunkIndex)). */
        boolean countedLoaded;
        /** Số chunk lân cận (trong 8 ô vòng 3x3) đang có chunk != null; luôn chính xác 0..8. */
        public volatile int loadedNeighbors;
        /** Inbox 2 chiều (ping-pong) cấp phát lười cho giao tiếp chéo biên. */
        public volatile ChunkInbox bridgeInbox;
        /** Tăng mỗi lần chunk được load lại; UnloadRequest cũ bị bỏ nếu gen đã đổi. */
        public final AtomicInteger gen = new AtomicInteger(0);

        public ChunkEntry(State state) {
            this.state = state;
        }

        public ChunkInbox getOrCreateInbox() {
            ChunkInbox ci = this.bridgeInbox;
            if (ci != null) {
                return ci;
            }
            synchronized (this) {
                if (this.bridgeInbox == null) {
                    this.bridgeInbox = new ChunkInbox();
                }
                return this.bridgeInbox;
            }
        }
    }

    private final ConcurrentHashMap<Long, ChunkEntry> entries = new ConcurrentHashMap<>();

    public static final int CACHE_SIZE = 64;
    private static final int CACHE_MASK = CACHE_SIZE - 1;

    private static int cacheSlot(long chunkKey) {
        // Ánh xạ trực tiếp 8x8 chunk không đụng độ: x = low 32 bit, z = high 32 bit.
        return ((int) chunkKey & 7) | (((int) (chunkKey >>> 32) & 7) << 3);
    }

    /**
     * Tăng mỗi khi một mục bị gỡ khỏi bảng. Cache theo thread chỉ dùng được khi epoch còn nguyên; thêm mục mới không
     * cần tăng epoch vì kết quả null không bao giờ được cache. Đổi chủ chunk (repoint) cũng không cần: cache giữ
     * ChunkEntry, còn state/chunk của nó là volatile và luôn được đọc lại.
     */
    private final AtomicInteger epoch = new AtomicInteger();
    private volatile Thread mainThread;
    // Cache 16 mục cho thread Main (chỉ Main đọc/ghi), đảm bảo không đụng độ trong vùng 4x4 chunk.
    private final long[] mainKeys = new long[CACHE_SIZE];
    private final ChunkEntry[] mainEntries = new ChunkEntry[CACHE_SIZE];
    private int mainEpoch = -1;

    public void bindMainThread(Thread t) {
        this.mainThread = t;
    }

    /**
     * Tra chunkKey -> entry. Đường nóng (getBlockState, owns, touchChunk, định tuyến tick, border exchange...) tra lặp lại
     * các chunk liền kề nên cache 16 mục trực tiếp theo thread loại bỏ gần hết boxing Long và tra ConcurrentHashMap.
     */
    public ChunkEntry getEntry(long chunkKey) {
        Thread t = Thread.currentThread();
        if (t instanceof RegionScheduler.RegionWorkerThread w) {
            int ep = epoch.get(); // đọc epoch TRƯỚC khi tra bảng: gỡ mục xảy ra giữa chừng sẽ làm cache tự vô hiệu
            if (w.cacheIndex != this || w.cacheEpoch != ep) {
                java.util.Arrays.fill(w.cacheEntries, null);
                w.cacheIndex = this;
                w.cacheEpoch = ep;
            }
            int slot = cacheSlot(chunkKey) & CACHE_MASK;
            ChunkEntry cached = w.cacheEntries[slot];
            if (cached != null && w.cacheKeys[slot] == chunkKey) {
                return cached;
            }
            ChunkEntry e = entries.get(chunkKey);
            if (e != null) {
                w.cacheKeys[slot] = chunkKey;
                w.cacheEntries[slot] = e;
            }
            return e;
        }
        if (t == mainThread) {
            int ep = epoch.get();
            if (mainEpoch != ep) {
                java.util.Arrays.fill(mainEntries, null);
                mainEpoch = ep;
            }
            int slot = cacheSlot(chunkKey) & CACHE_MASK;
            ChunkEntry cached = mainEntries[slot];
            if (cached != null && mainKeys[slot] == chunkKey) {
                return cached;
            }
            ChunkEntry e = entries.get(chunkKey);
            if (e != null) {
                mainKeys[slot] = chunkKey;
                mainEntries[slot] = e;
            }
            return e;
        }
        return entries.get(chunkKey);
    }

    public ChunkEntry putIfAbsent(long chunkKey, ChunkEntry entry) {
        return entries.putIfAbsent(chunkKey, entry);
    }

    /**
     * Đánh dấu chunk đã có LevelChunk thật và cập nhật bộ đếm {@code loadedNeighbors} (0..8) cho cả nó
     * lẫn 8 chunk lân cận. Chỉ chạy khi load chunk (hiếm), giữ đường nóng tick ở O(1) không khóa.
     */
    public synchronized void markChunkLoaded(long chunkKey, ChunkEntry entry, LevelChunk levelChunk) {
        entry.chunk = levelChunk;
        if (levelChunk == null || entry.countedLoaded) {
            return;
        }
        entry.countedLoaded = true;
        int cx = (int) chunkKey;
        int cz = (int) (chunkKey >>> 32);
        int count = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                long nKey = (((long) (cz + dz)) << 32) | ((cx + dx) & 0xFFFFFFFFL);
                ChunkEntry n = entries.get(nKey);
                if (n != null && n.countedLoaded) {
                    count++;
                    n.loadedNeighbors++;
                }
            }
        }
        entry.loadedNeighbors = count;
    }

    /**
     * Xóa chunk và giảm {@code loadedNeighbors} trên 8 chunk lân cận nếu chunk này đã từng được tính.
     */
    public synchronized ChunkEntry removeLoadedChunk(long chunkKey, ChunkEntry entry) {
        if (entry != null) {
            entry.chunk = null;
            if (entry.countedLoaded) {
                entry.countedLoaded = false;
                int cx = (int) chunkKey;
                int cz = (int) (chunkKey >>> 32);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dz == 0) {
                            continue;
                        }
                        long nKey = (((long) (cz + dz)) << 32) | ((cx + dx) & 0xFFFFFFFFL);
                        ChunkEntry n = entries.get(nKey);
                        if (n != null && n.loadedNeighbors > 0) {
                            n.loadedNeighbors--;
                        }
                    }
                }
            }
        }
        return remove(chunkKey);
    }

    public ChunkEntry remove(long chunkKey) {
        ChunkEntry removed = entries.remove(chunkKey);
        if (removed != null) {
            epoch.incrementAndGet(); // sau khi gỡ: cache cũ của mọi thread hết hiệu lực
        }
        return removed;
    }

    /** Xóa toàn bộ (dừng engine). Luôn đi qua đây thay vì entries().clear() để cache theo thread hết hiệu lực. */
    public void clear() {
        entries.clear();
        epoch.incrementAndGet();
    }

    public Map<Long, ChunkEntry> entries() {
        return entries;
    }

    /** Region gốc hiện tại của chunk, hoặc null nếu chunk chưa đăng ký (chưa load hoặc đã unload). */
    public Region regionOf(long chunkKey) {
        ChunkEntry entry = getEntry(chunkKey);
        if (entry == null) {
            return null;
        }
        return entry.state.region.resolve();
    }

    public boolean isReady(long chunkKey) {
        ChunkEntry entry = entries.get(chunkKey);
        return entry != null && entry.state.ready;
    }

    public void repoint(long chunkKey, Region target, boolean ready) {
        ChunkEntry entry = entries.get(chunkKey);
        if (entry != null) {
            synchronized (entry) {
                entry.state = new State(target, ready);
            }
        }
    }

    public void markReady(long chunkKey) {
        ChunkEntry entry = entries.get(chunkKey);
        if (entry != null) {
            synchronized (entry) {
                State s = entry.state;
                if (!s.ready) {
                    entry.state = new State(s.region, true);
                }
            }
        }
    }
}
