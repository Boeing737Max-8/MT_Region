package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.NetworkPhase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "mekanism.common.lib.transmitter.TransmitterNetworkRegistry", remap = false)
public abstract class MekanismNetworkMixin {

    @Redirect(method = "onTick", remap = false,
            at = @At(value = "INVOKE", target = "Lmekanism/common/lib/transmitter/DynamicNetwork;onUpdate()V", remap = false))
    private static void mt_region$collect(@Coerce Object network) {
        NetworkPhase.offer(network);
    }

    @Inject(method = "onTick", at = @At("TAIL"), remap = false)
    private static void mt_region$runNetworks(CallbackInfo ci) {
        NetworkPhase.run();
    }
}
