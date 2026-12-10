package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.region.LevelWriteBuffer;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.util.ChunkKeyUtil;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;

/**
 * Bọc trọn bộ ServerLevel.explode(...) (cả explode + finalizeExplosion + gửi packet cho player).
 * - Nếu vụ nổ nằm gọn trong 1 chunk của worker đang chạy: chạy trực tiếp trên worker.
 * - Nếu vụ nổ chạm >= 2 chunk: hoãn toàn bộ sang LevelWriteBuffer để Main chạy trọn vẹn sau barrier,
 *   tránh trường hợp chỉ hoãn Explosion.explode() mà finalizeExplosion() lại chạy trước với danh sách rỗng.
 */
@Mixin(ServerLevel.class)
public abstract class ExplosionGuardMixin {

    @Inject(
            method = "explode(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;Lnet/minecraft/world/level/ExplosionDamageCalculator;DDDFZLnet/minecraft/world/level/Level$ExplosionInteraction;Lnet/minecraft/core/particles/ParticleOptions;Lnet/minecraft/core/particles/ParticleOptions;Lnet/minecraft/core/Holder;)Lnet/minecraft/world/level/Explosion;",
            at = @At("HEAD"),
            cancellable = true
    )
    private void mt_region$guardExplode(@Nullable Entity source, @Nullable DamageSource damageSource,
                                        @Nullable ExplosionDamageCalculator damageCalculator,
                                        double x, double y, double z, float radius, boolean fire,
                                        Level.ExplosionInteraction explosionInteraction,
                                        ParticleOptions smallExplosionParticles, ParticleOptions largeExplosionParticles,
                                        Holder<SoundEvent> explosionSound,
                                        CallbackInfoReturnable<Explosion> cir) {
        if (!(this instanceof RegionGateProvider provider)) {
            return;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null) {
            return;
        }
        // Main thread giữa 2 barrier: chạy thẳng xuyên biên an toàn.
        if (!RegionEngine.isRegionWorker() && gate.engine().acting() == null) {
            return;
        }
        long[] footprint = ChunkKeyUtil.explosionFootprint(x, z, radius);
        if (footprint.length == 1 && gate.owns(footprint[0])) {
            return;
        }
        ServerLevel self = (ServerLevel) (Object) this;
        Runnable deferred = () -> self.explode(source, damageSource, damageCalculator, x, y, z, radius, fire,
                explosionInteraction, smallExplosionParticles, largeExplosionParticles, explosionSound);
        if (!LevelWriteBuffer.tryBuffer(deferred)) {
            gate.defer(1, deferred);
        }
        cir.setReturnValue(new Explosion(self, source, damageSource, damageCalculator, x, y, z, radius, fire,
                Explosion.BlockInteraction.KEEP, smallExplosionParticles, largeExplosionParticles, explosionSound));
    }
}
