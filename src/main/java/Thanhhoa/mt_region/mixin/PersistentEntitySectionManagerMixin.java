package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.LevelWriteBuffer;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * startTicking/stopTicking/startTracking/stopTracking sửa các cấu trúc dùng chung toàn level
 * (EntityTickList, ChunkMap.entityMap, ServerLevel.navigatingMobs). Đẩy qua LevelWriteBuffer khi gọi trên worker
 * để tránh race condition khi nhiều entity sinh/chết cùng lúc (ví dụ /kill @e).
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

    @Inject(method = "startTicking", at = @At("HEAD"), cancellable = true)
    private void mt_region$bufferStartTicking(T entity, CallbackInfo ci) {
        if (LevelWriteBuffer.tryBuffer(() -> this.startTicking(entity))) {
            ci.cancel();
        }
    }

    @Inject(method = "stopTicking", at = @At("HEAD"), cancellable = true)
    private void mt_region$bufferStopTicking(T entity, CallbackInfo ci) {
        if (LevelWriteBuffer.tryBuffer(() -> this.stopTicking(entity))) {
            ci.cancel();
        }
    }

    @Inject(method = "startTracking", at = @At("HEAD"), cancellable = true)
    private void mt_region$bufferStartTracking(T entity, CallbackInfo ci) {
        if (LevelWriteBuffer.tryBuffer(() -> this.startTracking(entity))) {
            ci.cancel();
        }
    }

    @Inject(method = "stopTracking", at = @At("HEAD"), cancellable = true)
    private void mt_region$bufferStopTracking(T entity, CallbackInfo ci) {
        if (LevelWriteBuffer.tryBuffer(() -> this.stopTracking(entity))) {
            ci.cancel();
        }
    }
}
