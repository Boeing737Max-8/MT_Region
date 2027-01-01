package Thanhhoa.mt_region.core.region;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Bộ đệm cho thao tác sửa Entity xuyên biên từ worker (push, setDeltaMovement, hurt, discard, setPos).
 * Thay vì sửa trực tiếp Entity thuộc region khác (gây race với worker đang tick entity đó) hoặc gộp region,
 * worker đẩy thao tác vào hàng đợi không khóa này và Main áp dụng tuần tự ngay sau barrier.
 */
public final class EntityCrossBuffer {
    private static final Logger LOGGER = LogUtils.getLogger();

    private final ConcurrentLinkedQueue<Runnable> queue = new ConcurrentLinkedQueue<>();

    public void enqueue(Runnable action) {
        queue.add(action);
    }

    public void clear() {
        queue.clear();
    }

    public void flush(RegionEngine engine) {
        if (queue.isEmpty()) {
            return;
        }
        engine.resetActing();
        Runnable task;
        while ((task = queue.poll()) != null) {
            try {
                task.run();
            } catch (Throwable ex) {
                engine.metrics.taskFailed.increment();
                LOGGER.error("[MT_Region] EntityCrossBuffer flush lỗi", ex);
            }
        }
    }
}
