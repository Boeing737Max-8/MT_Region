package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.core.region.RegionScheduler;
import com.mojang.logging.LogUtils;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Đo và bảo vệ thao tác sửa Entity xuyên biên từ worker:
 * - Đếm vào RegionMetrics.entityCrossWrites (ENTITY_CROSS_WRITE).
 * - Mặc định (-Dmt_region.entityCrossWrite=queue): đẩy sang EntityCrossBuffer để Main áp tuần tự sau barrier,
 *   không sửa trực tiếp Entity của region khác và không gộp region.
 * - Có thể đặt -Dmt_region.entityCrossWrite=direct để chỉ đo không chặn (A/B test).
 */
@Mixin(Entity.class)
public abstract class EntityWriteTripwireMixin {
    @Shadow
    private EntityInLevelCallback levelCallback;

    @Unique
    private static final Logger mt_region$LOGGER = LogUtils.getLogger();

    @Unique
    private static final boolean ENTITY_CROSS_QUEUE =
            !"direct".equalsIgnoreCase(System.getProperty("mt_region.entityCrossWrite", "queue"));

    @Unique
    private RegionEngine mt_region$crossEngine(String method) {
        if (!RegionEngine.isRegionWorker()) {
            return null;
        }
        Entity self = (Entity) (Object) this;
        // Entity chưa add vào world (ví dụ đang khởi tạo trong /summon) chỉ tồn tại trên thread hiện tại.
        if (this.levelCallback == EntityInLevelCallback.NULL) {
            return null;
        }
        // Entity tự sửa chính nó trong lúc đang tick (ví dụ vừa bước qua ranh giới chunk trong move()) không phải race.
        if (Thread.currentThread() instanceof RegionScheduler.RegionWorkerThread w
                && w.currentTickingEntity == self) {
            return null;
        }
        Level level = self.level();
        if (!(level instanceof RegionGateProvider provider)) {
            return null;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null || !gate.engine().isLive()) {
            return null;
        }
        long chunkKey = ChunkPos.asLong(self.blockPosition());
        Region acting = gate.engine().acting();
        if (gate.owns(chunkKey) && (acting == null || !acting.entitySharded)) {
            return null;
        }
        RegionEngine engine = gate.engine();
        engine.metrics.recordEntityCrossWrite(method);
        // mt_region$LOGGER.debug("[MT_Region] Entity write tripwire: worker sửa chéo {} trên {} tại chunk {}",
        //         method, self.getType().getDescriptionId(), chunkKey);
        return engine;
    }

    @Inject(method = "push(DDD)V", at = @At("HEAD"), cancellable = true)
    private void mt_region$guardPush(double x, double y, double z, CallbackInfo ci) {
        RegionEngine engine = mt_region$crossEngine("push");
        if (engine != null && ENTITY_CROSS_QUEUE) {
            Entity self = (Entity) (Object) this;
            engine.entityCrossBuffer.enqueue(() -> self.push(x, y, z));
            ci.cancel();
        }
    }

    @Inject(method = "setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), cancellable = true)
    private void mt_region$guardSetDeltaMovement(Vec3 deltaMovement, CallbackInfo ci) {
        RegionEngine engine = mt_region$crossEngine("setDeltaMovement");
        if (engine != null && ENTITY_CROSS_QUEUE) {
            Entity self = (Entity) (Object) this;
            engine.entityCrossBuffer.enqueue(() -> self.setDeltaMovement(deltaMovement));
            ci.cancel();
        }
    }

    @Inject(method = "hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z", at = @At("HEAD"), cancellable = true)
    private void mt_region$guardHurt(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        RegionEngine engine = mt_region$crossEngine("hurt");
        if (engine != null && ENTITY_CROSS_QUEUE) {
            Entity self = (Entity) (Object) this;
            if (!self.isAlive() || self.isInvulnerableTo(source)) {
                cir.setReturnValue(false);
                return;
            }
            engine.entityCrossBuffer.enqueue(() -> self.hurt(source, amount));
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "discard()V", at = @At("HEAD"), cancellable = true)
    private void mt_region$guardDiscard(CallbackInfo ci) {
        RegionEngine engine = mt_region$crossEngine("discard");
        if (engine != null && ENTITY_CROSS_QUEUE) {
            Entity self = (Entity) (Object) this;
            engine.entityCrossBuffer.enqueue(self::discard);
            ci.cancel();
        }
    }

    @Inject(method = "setPos(DDD)V", at = @At("HEAD"), cancellable = true)
    private void mt_region$guardSetPos(double x, double y, double z, CallbackInfo ci) {
        RegionEngine engine = mt_region$crossEngine("setPos");
        if (engine != null && ENTITY_CROSS_QUEUE) {
            Entity self = (Entity) (Object) this;
            engine.entityCrossBuffer.enqueue(() -> self.setPos(x, y, z));
            ci.cancel();
        }
    }
}
