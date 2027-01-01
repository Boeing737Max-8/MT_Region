package Thanhhoa.mt_region.core.region;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/**
 * Tập hợp {@code long} nguyên thủy (cấp phát lười, đồng bộ) thay cho {@code ConcurrentHashMap.newKeySet()} của {@code Long}.
 * <ul>
 *   <li>Không boxing {@code long -> Long}, không tạo {@code ConcurrentHashMap$Node}, không tạo mảng {@code Long[]}.</li>
 *   <li>Region không dùng (đa số chunk khi {@code MAX_NEAR_CHUNKS=1}) giữ {@code set == null} (~0 RAM).</li>
 *   <li>{@link #isEmpty()} và {@link #size()} chỉ đọc 1 biến {@code volatile int} (không khóa).</li>
 * </ul>
 */
public final class ConcurrentLongSet {
    private static final long[] EMPTY = new long[0];

    private LongOpenHashSet set;
    private volatile int count;

    public boolean isEmpty() {
        return count == 0;
    }

    public int size() {
        return count;
    }

    public boolean contains(long value) {
        if (count == 0) {
            return false;
        }
        synchronized (this) {
            return set != null && set.contains(value);
        }
    }

    public void add(long value) {
        synchronized (this) {
            if (set == null) {
                set = new LongOpenHashSet(4);
            }
            if (set.add(value)) {
                count = set.size();
            }
        }
    }

    public boolean remove(long value) {
        if (count == 0) {
            return false;
        }
        synchronized (this) {
            if (set != null && set.remove(value)) {
                count = set.size();
                if (count == 0) {
                    set = null;
                }
                return true;
            }
            return false;
        }
    }

    public void clear() {
        if (count == 0) {
            return;
        }
        synchronized (this) {
            set = null;
            count = 0;
        }
    }

    /** Trả bản sao mảng nguyên thủy {@code long[]} (không boxing). */
    public long[] toLongArray() {
        if (count == 0) {
            return EMPTY;
        }
        synchronized (this) {
            return (set == null || set.isEmpty()) ? EMPTY : set.toLongArray();
        }
    }

    /** Trả bản sao mảng nguyên thủy rồi xóa sạch (dùng khi chuyển giao ở activate/split). */
    public long[] drainToLongArray() {
        if (count == 0) {
            return EMPTY;
        }
        synchronized (this) {
            if (set == null || set.isEmpty()) {
                set = null;
                count = 0;
                return EMPTY;
            }
            long[] arr = set.toLongArray();
            set = null;
            count = 0;
            return arr;
        }
    }
}
