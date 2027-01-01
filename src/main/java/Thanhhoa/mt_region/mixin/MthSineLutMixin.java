package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.util.CompactSineLUT;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Thay bảng tra {@code Mth.SIN} (256 KB) bằng {@link CompactSineLUT} (64 KB, 1/4 chu kỳ) —
 * tương đương {@code math.sine_lut} của Lithium, bất biến và 100% thread-safe cho nhiều worker.
 */
@Mixin(Mth.class)
public abstract class MthSineLutMixin {

    @Inject(method = "sin(F)F", at = @At("HEAD"), cancellable = true)
    private static void mt_region$fastSin(float value, CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(CompactSineLUT.sin(value));
    }

    @Inject(method = "cos(F)F", at = @At("HEAD"), cancellable = true)
    private static void mt_region$fastCos(float value, CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(CompactSineLUT.cos(value));
    }
}
