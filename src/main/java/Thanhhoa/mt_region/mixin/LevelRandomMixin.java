package Thanhhoa.mt_region.mixin;

import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Level.random là LegacyRandomSource dùng chung cả level, ném ThreadingDetector khi nhiều worker gọi cùng lúc.
 * Thay bằng bản thread-safe (CAS retry) để random tick chạy song song được.
 */
@Mixin(Level.class)
public abstract class LevelRandomMixin {
    @Shadow
    @Final
    @Mutable
    public RandomSource random;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void mt_region$threadSafeRandom(CallbackInfo ci) {
        this.random = RandomSource.createThreadSafe();
    }
}
