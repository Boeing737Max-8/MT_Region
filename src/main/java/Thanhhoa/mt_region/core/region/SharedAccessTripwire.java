package Thanhhoa.mt_region.core.region;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Helper tạm thời cho các mixin tripwire đo cấu trúc dùng chung bị worker chạm tới.
 */
public final class SharedAccessTripwire {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();

    private SharedAccessTripwire() {}

    public static void hit(String method) {
        RegionEngine engine = RegionEngine.currentActingEngine();
        if (engine == null || !engine.isLive()) {
            return;
        }
        engine.metrics.recordSharedAccess(method);
        if (SEEN.add(method)) {
            LOGGER.info("[MT_Region] Shared tripwire lần đầu: {} (thread={})",
                    method, Thread.currentThread().getName());
        }
    }
}
