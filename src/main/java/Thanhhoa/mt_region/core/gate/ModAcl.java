package Thanhhoa.mt_region.core.gate;

import com.mojang.logging.LogUtils;
import Thanhhoa.mt_region.api.MtRegionApi;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.material.Fluid;
import org.slf4j.Logger;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Anti-Corruption Layer: chỗ duy nhất quyết định code ngoài vanilla có được vào engine không.
 * Mặc định: auto-blacklist toàn bộ mod lạ (chỉ có "minecraft" chạy song song).
 * Blacklist tường minh (-Dmt_region.blacklistMods=... hoặc {@link #blacklist(String)}) luôn thắng allowlist.
 * Cầu chì (circuit breaker): mod ngoài chạy trên worker lỗi đủ {@link #FUSE_THRESHOLD} lần sẽ tự ngắt về Main.
 */
public final class ModAcl {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String VANILLA = "minecraft";
    /** Số lỗi trên worker trước khi tự ngắt cầu chì đẩy mod về Main (<= 0 để tắt). */
    public static final int FUSE_THRESHOLD = Integer.getInteger("mt_region.fuseThreshold", 3);
    private static final Set<String> PARALLEL = ConcurrentHashMap.newKeySet();
    private static final Set<String> BLACKLIST = ConcurrentHashMap.newKeySet();
    private static final Set<String> FUSE_TRIPPED = ConcurrentHashMap.newKeySet();
    private static final ConcurrentHashMap<String, AtomicInteger> FUSE_COUNTS = new ConcurrentHashMap<>();

    static {
        PARALLEL.add(VANILLA);
        // Chủ server tự khai thay cho mod chưa gọi API: -Dmt_region.parallelMods=modA,modB
        for (String id : System.getProperty("mt_region.parallelMods", "").split(",")) {
            if (!id.isBlank()) {
                PARALLEL.add(id.trim());
            }
        }
        // Blacklist tường minh luôn thắng allowlist: -Dmt_region.blacklistMods=modX,modY
        for (String id : System.getProperty("mt_region.blacklistMods", "").split(",")) {
            if (!id.isBlank()) {
                blacklist(id.trim());
            }
        }
    }

    private ModAcl() {}

    public static void allowParallel(String modId) {
        if (modId == null || modId.isBlank()) {
            return;
        }
        String normalized = modId.trim();
        if (BLACKLIST.contains(normalized)) {
            return;
        }
        PARALLEL.add(normalized);
    }

    /** Chặn hẳn mod chạy song song (luôn ép về Main, thắng cả allowParallel / -Dmt_region.parallelMods). Không chặn minecraft. */
    public static void blacklist(String modId) {
        if (modId == null || modId.isBlank()) {
            return;
        }
        String normalized = modId.trim();
        if (VANILLA.equals(normalized)) {
            return;
        }
        BLACKLIST.add(normalized);
        PARALLEL.remove(normalized);
    }

    /** @return true nếu mod đang bị blacklist tường minh hoặc chưa được cấp phép song song (auto-blacklist). */
    public static boolean isBlacklisted(String modId) {
        if (modId == null || modId.isBlank()) {
            return true;
        }
        String normalized = modId.trim();
        return BLACKLIST.contains(normalized) || !PARALLEL.contains(normalized);
    }

    /** @return true nếu mod được phép chạy song song trên worker. */
    public static boolean isParallelAllowed(String modId) {
        return !isBlacklisted(modId);
    }

    /**
     * Ghi nhận 1 lỗi của {@code modId} khi chạy trên worker (cầu chì / circuit breaker).
     * Đủ {@link #FUSE_THRESHOLD} lỗi -> tự ngắt mod đó về Main vĩnh viễn cho phiên chạy (không ngắt {@code minecraft}).
     *
     * @return {@code true} nếu cầu chì vừa ngắt ở lần gọi này.
     */
    public static boolean recordWorkerFailure(String modId, Throwable cause) {
        if (FUSE_THRESHOLD <= 0 || modId == null || modId.isBlank() || VANILLA.equals(modId)) {
            return false;
        }
        String normalized = modId.trim();
        if (VANILLA.equals(normalized) || BLACKLIST.contains(normalized) || !PARALLEL.contains(normalized)) {
            return false;
        }
        int count = FUSE_COUNTS.computeIfAbsent(normalized, k -> new AtomicInteger()).incrementAndGet();
        if (count >= FUSE_THRESHOLD && FUSE_TRIPPED.add(normalized)) {
            blacklist(normalized);
            LOGGER.warn("[MT_Region] CẦU CHÌ ĐÃ NGẮT: mod '{}' lỗi {} lần trên worker -> tự chuyển toàn bộ về Main ({})",
                    normalized, count, cause != null ? cause.getClass().getSimpleName() + ": " + cause.getMessage() : "unknown");
            return true;
        }
        return false;
    }

    /** Tách modId từ ResourceLocation dạng {@code "modid:name"}. Trả {@code null} nếu không hợp lệ. */
    public static String modIdOf(String resourceId) {
        if (resourceId == null) {
            return null;
        }
        int colon = resourceId.indexOf(':');
        return colon > 0 ? resourceId.substring(0, colon) : null;
    }

    public static boolean isFuseTripped(String modId) {
        return modId != null && FUSE_TRIPPED.contains(modId.trim());
    }

    /** Gỡ trạng thái cầu chì (dùng cho test hoặc lệnh admin reset). */
    public static void resetFuse(String modId) {
        if (modId == null || modId.isBlank()) {
            return;
        }
        String normalized = modId.trim();
        FUSE_COUNTS.remove(normalized);
        if (FUSE_TRIPPED.remove(normalized)) {
            BLACKLIST.remove(normalized);
        }
    }

    public static boolean blockEntityOnMain(Level level, TickingBlockEntity ticker) {
        String id = ticker.getType();
        if (!allowed(id)) {
            return true;
        }
        // Vanilla BE không bao giờ nằm trong danh sách giữ trên Main -> khỏi gọi level.getBlockEntity(pos).
        if (id.startsWith("minecraft:")) {
            return false;
        }
        // Luật riêng theo lớp (keepBlockEntityOnMain) vẫn có hiệu lực cho mod ngoài.
        return MtRegionApi.hasMainThreadBlockEntities()
                && MtRegionApi.isMainThreadBlockEntity(level.getBlockEntity(ticker.getPos()));
    }

    public static boolean entityOnMain(Entity entity) {
        return !allowed(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
    }

    public static boolean blockOnMain(Block block) {
        return !allowed(BuiltInRegistries.BLOCK.getKey(block).toString());
    }

    public static boolean fluidOnMain(Fluid fluid) {
        return !allowed(BuiltInRegistries.FLUID.getKey(fluid).toString());
    }

    private static boolean allowed(String id) {
        int colon = id.indexOf(':');
        if (colon <= 0) {
            return false;
        }
        String modId = id.substring(0, colon);
        return !BLACKLIST.contains(modId) && PARALLEL.contains(modId);
    }
}
