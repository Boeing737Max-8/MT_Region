package Thanhhoa.mt_region.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import org.spongepowered.asm.mixin.Mixin;

import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Đồng bộ hóa SectionStorage (lớp cha của PoiManager). Dùng chung monitor {@code this} với PoiManagerSyncMixin
 * và PoiDistanceTrackerSyncMixin để tránh deadlock.
 */
@Mixin(SectionStorage.class)
public abstract class SectionStorageSyncMixin<R> {
    @WrapMethod(method = "get")
    private Optional<R> mt_region$syncGet(long sectionPos, Operation<Optional<R>> original) {
        synchronized (this) {
            return original.call(sectionPos);
        }
    }

    @WrapMethod(method = "getOrLoad")
    private Optional<R> mt_region$syncGetOrLoad(long sectionPos, Operation<Optional<R>> original) {
        synchronized (this) {
            return original.call(sectionPos);
        }
    }

    @WrapMethod(method = "getOrCreate")
    private R mt_region$syncGetOrCreate(long sectionPos, Operation<R> original) {
        synchronized (this) {
            return original.call(sectionPos);
        }
    }

    @WrapMethod(method = "tick")
    private void mt_region$syncTick(BooleanSupplier aheadOfTime, Operation<Void> original) {
        synchronized (this) {
            original.call(aheadOfTime);
        }
    }

    @WrapMethod(method = "flush")
    private void mt_region$syncFlush(ChunkPos chunkPos, Operation<Void> original) {
        synchronized (this) {
            original.call(chunkPos);
        }
    }
}
