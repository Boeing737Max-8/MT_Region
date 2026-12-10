package Thanhhoa.mt_region.core.region;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/** Metric mục 10.5 (LongAdder). */
public final class RegionMetrics {
    public final LongAdder sameRegion = new LongAdder();
    public final LongAdder mergeReq = new LongAdder();
    public final LongAdder merged = new LongAdder();
    public final LongAdder syncMerges = new LongAdder();
    public final LongAdder deferred = new LongAdder();
    public final LongAdder refused = new LongAdder();
    public final LongAdder capped = new LongAdder();
    public final LongAdder blocked = new LongAdder();
    public final LongAdder linksNear = new LongAdder();
    public final LongAdder linksFar = new LongAdder();
    public final LongAdder splits = new LongAdder();
    public final LongAdder splitDeferred = new LongAdder();
    public final LongAdder retiredEmpty = new LongAdder();
    public final LongAdder edgesExpired = new LongAdder();
    public final LongAdder resent = new LongAdder();
    public final LongAdder staleUse = new LongAdder();
    public final LongAdder dropped = new LongAdder();
    public final LongAdder gateRetry = new LongAdder();
    public final LongAdder notReadyPost = new LongAdder();
    public final LongAdder routed = new LongAdder();
    public final LongAdder local = new LongAdder();
    public final LongAdder taskFailed = new LongAdder();
    public final LongAdder atomicRun = new LongAdder();
    public final LongAdder atomicRetry = new LongAdder();
    public final LongAdder atomicRefuse = new LongAdder();
    public final LongAdder dirtyMarked = new LongAdder();
    public final LongAdder dirtyDrained = new LongAdder();
    public final LongAdder hintMerges = new LongAdder();
    public final LongAdder unloads = new LongAdder();
    public final LongAdder drainCapHit = new LongAdder();

    // ---- đo truy vấn & ghi chéo entity (Bước 0) ----
    /** Số truy vấn entity bị trả rỗng bởi EntityQueryGuardMixin. */
    public final LongAdder entityQueryEmpty = new LongAdder();
    /** Số lần worker sửa entity không thuộc region mình, đếm theo tên phương thức. */
    public final ConcurrentHashMap<String, LongAdder> entityCrossWrites = new ConcurrentHashMap<>();

    /** Số lần worker chạm vào cấu trúc dùng chung của level, đếm theo Class.method. */
    public final ConcurrentHashMap<String, LongAdder> sharedAccess = new ConcurrentHashMap<>();

    public void recordEntityCrossWrite(String method) {
        entityCrossWrites.computeIfAbsent(method, k -> new LongAdder()).increment();
    }

    public void recordSharedAccess(String method) {
        sharedAccess.computeIfAbsent(method, k -> new LongAdder()).increment();
    }

    // ---- bảng đệm chéo biên ----
    /** Bản ghi chéo biên đã xếp vào bảng đệm gửi đi. */
    public final LongAdder borderQueued = new LongAdder();
    /** Bản ghi chéo biên đã chạy ở region đích. */
    public final LongAdder borderDrained = new LongAdder();
    /** Bản ghi bị bỏ vì chunk đích không còn đăng ký (đã unload). */
    public final LongAdder borderDropped = new LongAdder();
    /** Số lần Main tráo bảng đệm và tổng thời gian (ns): để biết phần tuần tự trên Main có thành nút thắt không. */
    public final LongAdder borderExchanges = new LongAdder();
    public final LongAdder borderExchangeNanos = new LongAdder();

    // ---- đo barrier (Main chờ worker): để phân biệt "chờ vì việc nặng" / "mất cân bằng" / "tốn đồng bộ" ----
    /** Số lần Main chờ một barrier. */
    public final LongAdder barriers = new LongAdder();
    /** Tổng thời gian Main chờ (ns), tính từ lúc giao việc tới lúc latch về 0. */
    public final LongAdder barrierWallNanos = new LongAdder();
    /** Tổng (theo barrier) thời gian bận của worker bận nhất = đường găng (ns). */
    public final LongAdder barrierCriticalNanos = new LongAdder();
    /** Tổng thời gian bận của mọi worker (ns). */
    public final LongAdder barrierBusyNanos = new LongAdder();
    /** Tổng số worker được đánh thức. */
    public final LongAdder barrierWorkers = new LongAdder();
    /** Tổng số region được xử lý trong các barrier. */
    public final LongAdder barrierRegions = new LongAdder();

    /** Tóm tắt barrier: wall = Main chờ, critical = worker bận nhất, busy = bình quân tổng việc mỗi barrier. */
    public String barrierSummary() {
        long n = barriers.sum();
        if (n == 0) {
            return "BARRIER n=0";
        }
        long wall = barrierWallNanos.sum();
        long crit = barrierCriticalNanos.sum();
        long busy = barrierBusyNanos.sum();
        long workers = barrierWorkers.sum();
        return String.format(java.util.Locale.ROOT,
                "BARRIER n=%d avgWall=%dus avgCritical=%dus overhead=%dus avgBusySum=%dus avgWorkers=%.1f avgRegions=%.1f"
                        + " utilization=%.0f%% totalWait=%dms",
                n, wall / n / 1000, crit / n / 1000, Math.max(0L, wall - crit) / n / 1000, busy / n / 1000,
                workers / (double) n, barrierRegions.sum() / (double) n,
                workers == 0 || wall == 0 ? 0.0 : 100.0 * busy / ((double) wall * workers / n),
                wall / 1_000_000L);
    }

    public String snapshot() {
        return "SAME=" + sameRegion.sum()
                + " MERGE_REQ=" + mergeReq.sum()
                + " MERGED=" + merged.sum()
                + " SYNC_MERGES=" + syncMerges.sum()
                + " DEFERRED=" + deferred.sum()
                + " REFUSED=" + refused.sum()
                + " CAPPED=" + capped.sum()
                + " BLOCKED=" + blocked.sum()
                + " LINKS_NEAR=" + linksNear.sum()
                + " LINKS_FAR=" + linksFar.sum()
                + " SPLITS=" + splits.sum()
                + " SPLIT_DEFERRED=" + splitDeferred.sum()
                + " RETIRED_EMPTY=" + retiredEmpty.sum()
                + " EDGES_EXPIRED=" + edgesExpired.sum()
                + " RESENT=" + resent.sum()
                + " STALE_USE=" + staleUse.sum()
                + " DROPPED=" + dropped.sum()
                + " GATE_RETRY=" + gateRetry.sum()
                + " NOT_READY_POST=" + notReadyPost.sum()
                + " ROUTED=" + routed.sum()
                + " LOCAL=" + local.sum()
                + " TASK_FAILED=" + taskFailed.sum()
                + " ATOMIC_RUN/RETRY/REFUSE=" + atomicRun.sum() + "/" + atomicRetry.sum() + "/" + atomicRefuse.sum()
                + " DIRTY_MARKED=" + dirtyMarked.sum()
                + " DIRTY_DRAINED=" + dirtyDrained.sum()
                + " HINT_MERGES=" + hintMerges.sum()
                + " UNLOADS=" + unloads.sum()
                + " DRAIN_CAP_HIT=" + drainCapHit.sum()
                + " ENTITY_QUERY_EMPTY=" + entityQueryEmpty.sum()
                + " ENTITY_CROSS_WRITE=" + formatCrossWrites()
                + " SHARED_ACCESS=" + formatMap(sharedAccess)
                + " BORDER_QUEUED=" + borderQueued.sum()
                + " BORDER_DRAINED=" + borderDrained.sum()
                + " BORDER_DROPPED=" + borderDropped.sum()
                + " BORDER_EXCHANGE=" + borderExchanges.sum() + "x avg="
                + (borderExchanges.sum() == 0 ? 0 : borderExchangeNanos.sum() / borderExchanges.sum() / 1000) + "us total="
                + borderExchangeNanos.sum() / 1_000_000 + "ms"
                + " | " + barrierSummary();
    }

    private String formatCrossWrites() {
        return formatMap(entityCrossWrites);
    }

    private static String formatMap(ConcurrentHashMap<String, LongAdder> map) {
        if (map.isEmpty()) {
            return "{}";
        }
        Map<String, Long> sorted = new TreeMap<>();
        map.forEach((k, v) -> sorted.put(k, v.sum()));
        return sorted.toString();
    }
}
