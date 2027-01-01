package Thanhhoa.mt_region.util;

import Thanhhoa.mt_region.core.region.EntitySnapshotTable;
import Thanhhoa.mt_region.core.region.RegionScheduler;
import net.minecraft.world.entity.Entity;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Sắp xếp danh sách entity theo khoảng cách trên mảng nguyên thủy tái sử dụng:
 * <ul>
 *   <li>Chụp khoảng cách {@code dists[]} đúng 1 lần trước khi sort -> chặn triệt để lỗi TimSort khi entity khác region di chuyển.</li>
 *   <li><b>Không boxing</b> {@code Integer[]}, không tạo lambda comparator, không cấp phát mảng sau khi ấm (tái sử dụng {@code Scratch}).</li>
 *   <li>Insertion sort cho {@code n <= 24}, quicksort trên {@code int[] order} cho {@code n > 24}.</li>
 * </ul>
 */
public final class SafeDistanceSort {
    private static final int INSERTION_SORT_THRESHOLD = 24;

    private static final class Scratch {
        double[] dists = new double[32];
        int[] order = new int[32];
        Object[] entities = new Object[32];

        void ensure(int n) {
            if (dists.length < n) {
                int cap = dists.length;
                while (cap < n) {
                    cap <<= 1;
                }
                dists = new double[cap];
                order = new int[cap];
                entities = new Object[cap];
            }
        }
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private SafeDistanceSort() {}

    @SuppressWarnings("unchecked")
    public static <T extends Entity> void sortByDistance(List<T> list, Entity origin, Comparator<T> ignored) {
        int n = list.size();
        if (n <= 1) {
            return;
        }
        EntitySnapshotTable snapshots = null;
        long actingRegionId = 0L;
        if (EntitySnapshotTable.ENABLED && Thread.currentThread() instanceof RegionScheduler.RegionWorkerThread w) {
            snapshots = w.actingSnapshots;
            actingRegionId = w.actingRegionId;
        }
        double ox = origin.getX();
        double oy = origin.getY();
        double oz = origin.getZ();
        if (n == 2) {
            T a = list.get(0);
            T b = list.get(1);
            if (distSq(ox, oy, oz, a, snapshots, actingRegionId) > distSq(ox, oy, oz, b, snapshots, actingRegionId)) {
                list.set(0, b);
                list.set(1, a);
            }
            return;
        }

        Scratch sc = SCRATCH.get();
        sc.ensure(n);
        double[] dists = sc.dists;
        int[] order = sc.order;
        Object[] entities = sc.entities;
        try {
            for (int i = 0; i < n; i++) {
                T e = list.get(i);
                entities[i] = e;
                dists[i] = distSq(ox, oy, oz, e, snapshots, actingRegionId);
                order[i] = i;
            }
            if (n <= INSERTION_SORT_THRESHOLD) {
                insertionSort(order, dists, 0, n - 1);
            } else {
                quickSort(order, dists, 0, n - 1);
            }
            for (int i = 0; i < n; i++) {
                list.set(i, (T) entities[order[i]]);
            }
        } finally {
            Arrays.fill(entities, 0, n, null);
        }
    }

    private static void insertionSort(int[] order, double[] dists, int lo, int hi) {
        for (int i = lo + 1; i <= hi; i++) {
            int keyIdx = order[i];
            double keyDist = dists[keyIdx];
            int j = i - 1;
            while (j >= lo && dists[order[j]] > keyDist) {
                order[j + 1] = order[j];
                j--;
            }
            order[j + 1] = keyIdx;
        }
    }

    private static void quickSort(int[] order, double[] dists, int lo, int hi) {
        while (hi - lo > INSERTION_SORT_THRESHOLD) {
            int mid = (lo + hi) >>> 1;
            // Median-of-three pivot
            int a = order[lo];
            int b = order[mid];
            int c = order[hi];
            double da = dists[a];
            double db = dists[b];
            double dc = dists[c];
            double pivot;
            if (da < db) {
                pivot = (db < dc) ? db : Math.max(da, dc);
            } else {
                pivot = (da < dc) ? da : Math.max(db, dc);
            }

            int i = lo;
            int j = hi;
            while (i <= j) {
                while (dists[order[i]] < pivot) i++;
                while (dists[order[j]] > pivot) j--;
                if (i <= j) {
                    int tmp = order[i];
                    order[i] = order[j];
                    order[j] = tmp;
                    i++;
                    j--;
                }
            }
            // Đệ quy vào nhánh nhỏ hơn để giữ stack O(log N)
            if (j - lo < hi - i) {
                if (lo < j) quickSort(order, dists, lo, j);
                lo = i;
            } else {
                if (i < hi) quickSort(order, dists, i, hi);
                hi = j;
            }
        }
        if (lo < hi) {
            insertionSort(order, dists, lo, hi);
        }
    }

    private static double distSq(double ox, double oy, double oz, Entity e,
                                 EntitySnapshotTable snapshots, long actingRegionId) {
        double ex;
        double ey;
        double ez;
        EntitySnapshotTable.Snapshot s = (snapshots != null) ? snapshots.getForeign(actingRegionId, e.getId()) : null;
        if (s != null) {
            ex = s.x;
            ey = s.y;
            ez = s.z;
        } else {
            ex = e.getX();
            ey = e.getY();
            ez = e.getZ();
        }
        double dx = ex - ox;
        double dy = ey - oy;
        double dz = ez - oz;
        double d = dx * dx + dy * dy + dz * dz;
        return Double.isNaN(d) ? Double.MAX_VALUE : d;
    }
}
