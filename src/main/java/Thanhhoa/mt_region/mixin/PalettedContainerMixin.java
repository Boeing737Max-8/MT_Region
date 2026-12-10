package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.RegionEngine;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mục 6.2 (#6): Chỉ tắt ThreadingDetector trong PalettedContainer.acquire/release
 * cho thread worker của RegionEngine (để đọc lock-free); giữ nguyên detector cho các sai phạm thật.
 */
@Mixin(PalettedContainer.class)
public abstract class PalettedContainerMixin {
    @Inject(method = "acquire", at = @At("HEAD"), cancellable = true)
    private void mt_region$skipAcquire(CallbackInfo ci) {
        if (RegionEngine.isRegionWorker()) {
            ci.cancel();
        }
    }

    @Inject(method = "release", at = @At("HEAD"), cancellable = true)
    private void mt_region$skipRelease(CallbackInfo ci) {
        if (RegionEngine.isRegionWorker()) {
            ci.cancel();
        }
    }
}
