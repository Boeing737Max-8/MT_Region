package Thanhhoa.mt_region.core.region;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;

import java.util.ArrayList;
import java.util.List;

/** Hòm DIRTY chờ gửi sang region khác, gom theo chunk. Tách nguyên logic từ RegionEngine. */
final class DirtyOutbox {
    record Batch(long chunk, long[] positions) {}

    private final Long2ObjectOpenHashMap<LongArrayList> byChunk = new Long2ObjectOpenHashMap<>();

    void add(long chunk, long pos) {
        synchronized (byChunk) {
            LongArrayList list = byChunk.get(chunk);
            if (list == null) {
                list = new LongArrayList();
                byChunk.put(chunk, list);
            }
            list.add(pos);
        }
    }

    /** Lấy hết và xóa. null nếu rỗng. */
    List<Batch> drain() {
        synchronized (byChunk) {
            if (byChunk.isEmpty()) {
                return null;
            }
            List<Batch> out = new ArrayList<>(byChunk.size());
            for (Long2ObjectMap.Entry<LongArrayList> en : byChunk.long2ObjectEntrySet()) {
                out.add(new Batch(en.getLongKey(), en.getValue().toLongArray()));
            }
            byChunk.clear();
            return out;
        }
    }

    void clear() {
        synchronized (byChunk) {
            byChunk.clear();
        }
    }
}
