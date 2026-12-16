package Thanhhoa.mt_region.core.gate;

import Thanhhoa.mt_region.api.MtRegionApi;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Anti-Corruption Layer: chỗ duy nhất quyết định code ngoài vanilla có được vào engine không.
 * Mặc định: mod lạ tick trên Main. Muốn cho song song thì gọi allowParallel.
 */
public final class ModAcl {
    private static final Set<String> PARALLEL = ConcurrentHashMap.newKeySet();

    static {
        PARALLEL.add("minecraft");
    }

    private ModAcl() {}

    public static void allowParallel(String modId) {
        PARALLEL.add(modId);
    }

    public static boolean blockEntityOnMain(Level level, TickingBlockEntity ticker) {
        if (!allowed(ticker.getType())) {
            return true;
        }
        // Luật riêng theo lớp (keepBlockEntityOnMain) vẫn có hiệu lực.
        return MtRegionApi.hasMainThreadBlockEntities()
                && MtRegionApi.isMainThreadBlockEntity(level.getBlockEntity(ticker.getPos()));
    }

    public static boolean entityOnMain(Entity entity) {
        return !allowed(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
    }

    private static boolean allowed(String id) {
        int colon = id.indexOf(':');
        return colon > 0 && PARALLEL.contains(id.substring(0, colon));
    }
}
