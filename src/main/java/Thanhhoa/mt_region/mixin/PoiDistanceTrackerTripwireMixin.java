package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.SharedAccessTripwire;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "net.minecraft.world.entity.ai.village.poi.PoiManager$DistanceTracker")
public abstract class PoiDistanceTrackerTripwireMixin {
    @Inject(method = "runAllUpdates", at = @At("HEAD"))
    private void mt_region$twRunAllUpdates(CallbackInfo ci) {
        SharedAccessTripwire.hit("PoiDistanceTracker.runAllUpdates");
    }

    @Inject(method = "getLevel", at = @At("HEAD"))
    private void mt_region$twGetLevel(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiDistanceTracker.getLevel");
    }

    @Inject(method = "setLevel", at = @At("HEAD"))
    private void mt_region$twSetLevel(CallbackInfo ci) {
        SharedAccessTripwire.hit("PoiDistanceTracker.setLevel");
    }
}
