package Thanhhoa.mt_region.core.region;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Bảng đệm chéo biên, tráo ở barrier. Tách nguyên logic từ RegionEngine. */
final class BorderExchange {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Comparator<Region> BY_ID = (a, b) -> Long.compare(a.id, b.id);

    private final RegionEngine engine;

    BorderExchange(RegionEngine engine) {
        this.engine = engine;
    }

    private volatile RegionEngine.BorderRunner borderRunner;
    /** Region có bản ghi trong borderOut / borderIn (chỉ Main đọc và xóa; worker chỉ thêm chính region mình vào out). */
    private final Set<Region> borderOutPending = ConcurrentHashMap.newKeySet();
    private final Set<Region> borderInPending = ConcurrentHashMap.newKeySet();
    private final ArrayList<Region> borderScratch = new ArrayList<>();

    boolean hasPending() {
        return !borderOutPending.isEmpty() || !borderInPending.isEmpty();
    }

    void clear() {
        borderOutPending.clear();
        borderInPending.clear();
        borderScratch.clear();
    }

    void setRunner(RegionEngine.BorderRunner runner) {
        this.borderRunner = runner;
    }

    /**
     * Worker xếp một bản ghi chéo biên vào bảng gửi đi của CHÍNH region mình đang chạy (một bên ghi, không khóa).
     * Không tạo Handoff, không đếm gợi ý gộp, nên neighbor update chéo biên không còn là lý do để gộp region.
     * Bản ghi tới tay region đích ở stage kế tiếp (exchangeBorders chạy trên Main giữa hai barrier).
     * Trả false khi không dùng được (không phải worker, tắt tính năng, engine chưa chạy): caller dùng đường cũ.
     */
    boolean enqueue(long target, long source, int meta) {
        if (!RegionEngine.BUFFERED_BORDER || !RegionEngine.MULTI_THREAD_ENABLED || !engine.isLive() || borderRunner == null) {
            return false;
        }
        Region a = engine.acting();
        if (a == null) {
            return false;
        }
        BorderBuffer out = a.borderOut();
        if (out.size() == 0) {
            borderOutPending.add(a);
        }
        out.add(target, source, meta);
        engine.metrics.borderQueued.increment();
        return true;
    }

    /**
     * Main, giữa hai barrier: chuyển bản ghi từ bảng gửi đi sang bảng nhận của region chủ chunk đích HIỆN TẠI
     * (định tuyến theo chunk, nên gộp/tách region không làm lạc tin), theo thứ tự id region nguồn để kết quả
     * không phụ thuộc lịch chạy của worker. Sau đó rà bảng nhận xem chủ chunk có đổi (gộp/tách/đóng) không.
     */
    void exchange() {
        if (borderOutPending.isEmpty() && borderInPending.isEmpty()) {
            return;
        }
        final long exchangeStart = System.nanoTime();
        if (!borderOutPending.isEmpty()) {
            borderScratch.clear();
            borderScratch.addAll(borderOutPending);
            borderOutPending.clear();
            borderScratch.sort(BY_ID);
            long lastChunkKey = Long.MIN_VALUE;
            Region lastDest = null;
            for (int i = 0; i < borderScratch.size(); i++) {
                BorderBuffer out = borderScratch.get(i).borderOutOrNull();
                if (out == null) {
                    continue;
                }
                int n = out.size();
                for (int j = 0; j < n; j++) {
                    long t = out.target(j);
                    long ck = ChunkPos.asLong(BlockPos.getX(t) >> 4, BlockPos.getZ(t) >> 4);
                    Region dest;
                    if (ck == lastChunkKey && lastDest != null) {
                        dest = lastDest;
                    } else {
                        dest = engine.chunkIndex.regionOf(ck);
                        lastChunkKey = ck;
                        lastDest = dest;
                    }
                    routeBorderRecord(dest, t, out.source(j), out.meta(j));
                }
                out.clear();
            }
            borderScratch.clear();
        }
        settleBorderIn();
        engine.metrics.borderExchangeNanos.add(System.nanoTime() - exchangeStart);
        engine.metrics.borderExchanges.increment();
    }

    private void routeBorderRecord(Region dest, long target, long source, int meta) {
        if (dest == null) {
            engine.metrics.borderDropped.increment();
            engine.pendingNeighbor.decrementAndGet();
            return;
        }
        BorderBuffer in = dest.borderIn();
        if (in.size() == 0) {
            borderInPending.add(dest);
        }
        in.add(target, source, meta);
    }

    /** Bản ghi nằm ở bảng nhận của region đã đổi chủ (gộp/tách/đóng) thì chuyển sang chủ mới. */
    private void settleBorderIn() {
        if (borderInPending.isEmpty()) {
            return;
        }
        borderScratch.clear();
        borderScratch.addAll(borderInPending);
        for (int i = 0; i < borderScratch.size(); i++) {
            Region r = borderScratch.get(i);
            BorderBuffer in = r.borderInOrNull();
            if (in == null || in.size() == 0) {
                borderInPending.remove(r);
                continue;
            }
            int n = in.size();
            int keep = 0;
            long lastChunkKey = Long.MIN_VALUE;
            Region lastOwner = null;
            for (int j = 0; j < n; j++) {
                long t = in.target(j);
                long s = in.source(j);
                int m = in.meta(j);
                long ck = ChunkPos.asLong(BlockPos.getX(t) >> 4, BlockPos.getZ(t) >> 4);
                Region owner;
                if (ck == lastChunkKey) {
                    owner = lastOwner;
                } else {
                    owner = engine.chunkIndex.regionOf(ck);
                    lastChunkKey = ck;
                    lastOwner = owner;
                }
                if (owner == r && !r.closed) {
                    in.set(keep++, t, s, m);
                } else if (owner == null) {
                    engine.metrics.borderDropped.increment();
                    engine.pendingNeighbor.decrementAndGet();
                } else {
                    BorderBuffer ownerIn = owner.borderIn();
                    if (ownerIn.size() == 0) {
                        borderInPending.add(owner);
                    }
                    ownerIn.add(t, s, m);
                }
            }
            in.truncate(keep);
            if (keep == 0) {
                borderInPending.remove(r);
            }
        }
        borderScratch.clear();
    }

    /** Lấy (và xóa khỏi tập chờ) các region đang có bản ghi trong bảng nhận. Chỉ gọi trên Main. */
    void takeRegions(List<Region> out) {
        out.clear();
        if (borderInPending.isEmpty()) {
            return;
        }
        out.addAll(borderInPending);
        borderInPending.clear();
    }

    /** Giữ region trong tập chờ khi stage này chưa chạy được nó (đang chờ gộp...). */
    void keepPending(Region r) {
        borderInPending.add(r);
    }

    /** Worker của region r rút hết bảng nhận ở đầu stage. Chỉ Main ghi vào bảng này, và không trong lúc barrier chạy. */
    void drainIn(Region r) {
        BorderBuffer in = r.borderInOrNull();
        if (in == null || in.size() == 0) {
            return;
        }
        RegionEngine.BorderRunner runner = borderRunner;
        int n = in.size();
        engine.pendingNeighbor.addAndGet(-n);
        for (int i = 0; i < n; i++) {
            try {
                if (runner != null) {
                    runner.run(in.target(i), in.source(i), in.meta(i));
                }
            } catch (Throwable t) {
                engine.metrics.taskFailed.increment();
                LOGGER.error("[MT_Region] bản ghi chéo biên lỗi trong region {}", r.id, t);
            }
        }
        in.clear();
        engine.metrics.borderDrained.add(n);
    }
}
