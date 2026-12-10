package Thanhhoa.mt_region.core.region;

import java.util.Arrays;

/**
 * Bảng đệm gọn RAM cho các bản ghi chéo biên (neighbor update / shape update).
 *
 * <p>Mỗi bản ghi chỉ là 20 byte (hai long vị trí đích/nguồn + một int meta) trong ba mảng nguyên thủy tái sử dụng,
 * thay cho một object Handoff + nút hàng đợi + hai BlockPos (ước lượng hàng trăm byte và tạo rác mỗi tin).
 * Không có khóa: mỗi bảng chỉ có một bên ghi tại một thời điểm (worker của region nguồn khi chạy barrier, hoặc Main
 * khi tráo giữa các barrier) và bên đọc chỉ đọc sau khi bên ghi đã xong (qua barrier của executor).
 */
public final class BorderBuffer {
    private static final int MIN_CAP = 32;
    private static final int SHRINK_CHECK_EVERY = 256;

    private long[] target = new long[MIN_CAP];
    private long[] source = new long[MIN_CAP];
    private int[] meta = new int[MIN_CAP];
    private int size;
    private int peak;
    private int clears;

    public void add(long t, long s, int m) {
        if (size == target.length) {
            resize(size << 1);
        }
        target[size] = t;
        source[size] = s;
        meta[size] = m;
        size++;
    }

    public int size() {
        return size;
    }

    public long target(int i) {
        return target[i];
    }

    public long source(int i) {
        return source[i];
    }

    public int meta(int i) {
        return meta[i];
    }

    public void set(int i, long t, long s, int m) {
        target[i] = t;
        source[i] = s;
        meta[i] = m;
    }

    public void truncate(int n) {
        size = n;
    }

    /** Xóa nội dung, giữ mảng để dùng lại; định kỳ co mảng nếu đỉnh dùng gần đây nhỏ hơn nhiều so với dung lượng. */
    public void clear() {
        if (size > peak) {
            peak = size;
        }
        size = 0;
        if (++clears >= SHRINK_CHECK_EVERY) {
            clears = 0;
            int cap = target.length;
            if (cap > 1024 && peak < (cap >> 3)) {
                resize(Math.max(MIN_CAP, Integer.highestOneBit(Math.max(1, peak)) << 2));
            }
            peak = 0;
        }
    }

    private void resize(int cap) {
        target = Arrays.copyOf(target, cap);
        source = Arrays.copyOf(source, cap);
        meta = Arrays.copyOf(meta, cap);
    }
}
