package Thanhhoa.mt_region.core.region;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;

/** Việc chạy lại sau n tick. Tách nguyên logic từ RegionEngine. */
final class DeferredQueue {
    private static final Logger LOGGER = LogUtils.getLogger();

    private record Delayed(long due, Runnable task) {}

    private final RegionEngine engine;
    private final ArrayList<Delayed> items = new ArrayList<>();

    DeferredQueue(RegionEngine engine) {
        this.engine = engine;
    }

    void add(int ticks, Runnable task) {
        synchronized (items) {
            items.add(new Delayed(engine.tick() + Math.max(1, ticks), task));
        }
    }

    void runDue() {
        List<Runnable> due = null;
        long now = engine.tick();
        synchronized (items) {
            for (int i = items.size() - 1; i >= 0; i--) {
                if (items.get(i).due() <= now) {
                    if (due == null) {
                        due = new ArrayList<>();
                    }
                    due.add(0, items.remove(i).task());
                }
            }
        }
        if (due != null) {
            for (Runnable r : due) {
                try {
                    r.run();
                } catch (Throwable t) {
                    engine.metrics.taskFailed.increment();
                    LOGGER.error("[MT_Region] deferred lỗi", t);
                }
            }
        }
    }

    void clear() {
        synchronized (items) {
            items.clear();
        }
    }
}
