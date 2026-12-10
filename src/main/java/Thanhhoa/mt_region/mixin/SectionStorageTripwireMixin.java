package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.SharedAccessTripwire;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SectionStorage.class)
public abstract class SectionStorageTripwireMixin {
    @Inject(method = "get", at = @At("HEAD"))
    private void mt_region$twGet(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("SectionStorage.get");
    }

    @Inject(method = "getOrLoad", at = @At("HEAD"))
    private void mt_region$twGetOrLoad(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("SectionStorage.getOrLoad");
    }

    @Inject(method = "getOrCreate", at = @At("HEAD"))
    private void mt_region$twGetOrCreate(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("SectionStorage.getOrCreate");
    }
}
