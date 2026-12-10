package Thanhhoa.mt_region.core.region;

import com.mojang.logging.LogUtils;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Cổng cho dữ liệu CẤP LEVEL (ServerLevel.blockEvents, LevelTicks...): cấu trúc của cả level, không thuộc chunk nào,
 * nên "khóa vùng" không che được. Quy tắc:
 * <ul>
 *   <li>Worker KHÔNG ghi thẳng: tryBuffer() xếp việc vào Region.levelWrites của region đang chạy.</li>
 *   <li>Sau mỗi barrier (không còn worker nào chạy), Main gọi flush(): áp lần lượt theo region id tăng dần,
 *       trên Main nên đi qua code vanilla bình thường. Thứ tự cố định nên kết quả ổn định giữa các lần chạy.</li>
 * </ul>
 */
public final class LevelWriteBuffer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Comparator<Region> BY_ID = Comparator.comparingLong(r -> r.id);
    private static final ThreadLocal<ArrayList<Region>> PENDING_BUF = ThreadLocal.withInitial(ArrayList::new);

    private LevelWriteBuffer() {}

    /** true nếu đã xếp vào buffer (caller phải hủy lời gọi vanilla); false nếu không phải worker (cứ chạy vanilla). */
    public static boolean tryBuffer(Runnable task) {
        if (!RegionEngine.isRegionWorker()) {
            return false;
        }
        Region r = RegionEngine.currentWorkerRegion();
        if (r == null) {
            return false;
        }
        r.levelWrites.add(task);
        return true;
    }

    /** Phiên bản không cấp phát lambda cho LevelTicks.schedule(). */
    public static <T> boolean tryBufferSchedule(LevelTicks<T> list, ScheduledTick<T> tick) {
        if (!RegionEngine.isRegionWorker()) {
            return false;
        }
        Region r = RegionEngine.currentWorkerRegion();
        if (r == null) {
            return false;
        }
        r.bufferedTickLists.add(list);
        r.bufferedTickItems.add(tick);
        return true;
    }

    /** Chỉ gọi trên Main, ngay sau barrier. Chạy ngoài worker nên tryBuffer() trả false và vanilla chạy thẳng. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void flush(RegionEngine engine) {
        ArrayList<Region> pending = PENDING_BUF.get();
        pending.clear();
        for (Region r : engine.table.values()) {
            if (!r.levelWrites.isEmpty() || !r.bufferedTickItems.isEmpty()) {
                pending.add(r);
            }
        }
        if (pending.isEmpty()) {
            return;
        }
        pending.sort(BY_ID);
        engine.resetActing();
        for (int i = 0; i < pending.size(); i++) {
            Region r = pending.get(i);
            Runnable t;
            while ((t = r.levelWrites.poll()) != null) {
                try {
                    t.run();
                } catch (Throwable ex) {
                    engine.metrics.taskFailed.increment();
                    LOGGER.error("[MT_Region] levelWrite lỗi (region {})", r.id, ex);
                }
            }
            int n = r.bufferedTickItems.size();
            if (n > 0) {
                for (int j = 0; j < n; j++) {
                    try {
                        ((LevelTicks) r.bufferedTickLists.get(j)).schedule(r.bufferedTickItems.get(j));
                    } catch (Throwable ex) {
                        engine.metrics.taskFailed.increment();
                        LOGGER.error("[MT_Region] bufferedSchedule lỗi (region {})", r.id, ex);
                    }
                }
                r.bufferedTickLists.clear();
                r.bufferedTickItems.clear();
            }
        }
        pending.clear();
    }
}
