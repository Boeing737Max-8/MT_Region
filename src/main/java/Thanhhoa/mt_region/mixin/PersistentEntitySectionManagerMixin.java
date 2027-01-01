package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.region.LevelWriteBuffer;
import Thanhhoa.mt_region.core.region.Region;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * startTicking/stopTicking/startTracking/stopTracking sửa các cấu trúc dùng chung toàn level
 * (EntityTickList, ChunkMap.entityMap, ServerLevel.navigatingMobs). Đẩy qua LevelWriteBuffer khi gọi trên worker
 * để tránh race condition khi nhiều entity sinh/chết cùng lúc (ví dụ /kill @e).
 * Đồng thời gỡ entity khỏi {@code Region.entityChunks} khi {@code stopTicking} để chặn rò rỉ bộ nhớ.
 */
@Mixin(PersistentEntitySectionManager.class)
public abstract class PersistentEntitySectionManagerMixin<T extends EntityAccess> {

    @Shadow
    abstract void startTicking(T entity);

    @Shadow
    abstract void stopTicking(T entity);

    @Shadow
    abstract void startTracking(T entity);

    @Shadow
    abstract void stopTracking(T entity);

    @Unique
    private static void mt_region$untrackEntity(EntityAccess entityAccess) {
        if (!(entityAccess instanceof Entity entity)) {
            return;
        }
        if (!(entity.level() instanceof RegionGateProvider provider)) {
            return;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null) {
            return;
        }
        Region r = gate.engine().chunkIndex.regionOf(ChunkPos.asLong(entity.blockPosition()));
        if (r != null) {
            r.untrackEntity(entity.getId());
        }
    }

@Inject(method = "startTicking", at = @At("HEAD"), cancellable = true)
private void mt_region$bufferStartTicking(T entity, CallbackInfo ci) {
    if (LevelWriteBuffer.tryBuffer(() -> {
        if (entity instanceof Entity e && e.isRemoved()) return;
        this.startTicking(entity);
    })) {
        ci.cancel();
    }
}


    @Inject(method = "stopTicking", at = @At("HEAD"), cancellable = true)
    private void mt_region$bufferStopTicking(T entity, CallbackInfo ci) {
        if (LevelWriteBuffer.tryBuffer(() -> this.stopTicking(entity))) {
            ci.cancel();
            return;
        }
        mt_region$untrackEntity(entity);
    }

@Inject(method = "startTracking", at = @At("HEAD"), cancellable = true)
private void mt_region$bufferStartTracking(T entity, CallbackInfo ci) {
    if (LevelWriteBuffer.tryBuffer(() -> {
        if (entity instanceof Entity e && e.isRemoved()) return;
        this.startTracking(entity);
    })) {
        ci.cancel();
    }
}

    @Inject(method = "stopTracking", at = @At("HEAD"), cancellable = true)
    private void mt_region$bufferStopTracking(T entity, CallbackInfo ci) {
        if (LevelWriteBuffer.tryBuffer(() -> this.stopTracking(entity))) {
            ci.cancel();
            return;
        }
        mt_region$untrackEntity(entity);
    }
}
