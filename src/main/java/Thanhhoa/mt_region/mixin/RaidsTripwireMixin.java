package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.SharedAccessTripwire;
import net.minecraft.world.entity.raid.Raids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Raids.class)
public abstract class RaidsTripwireMixin {
    @Inject(method = "getNearbyRaid", at = @At("HEAD"))
    private void mt_region$twGetNearbyRaid(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("Raids.getNearbyRaid");
    }

    @Inject(method = "createOrExtendRaid", at = @At("HEAD"))
    private void mt_region$twCreateOrExtendRaid(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("Raids.createOrExtendRaid");
    }

    @Inject(method = "get", at = @At("HEAD"))
    private void mt_region$twGet(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("Raids.get");
    }
}
