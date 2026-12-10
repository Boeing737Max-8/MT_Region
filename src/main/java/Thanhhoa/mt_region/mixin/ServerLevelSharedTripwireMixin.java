package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.SharedAccessTripwire;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerLevel.class)
public abstract class ServerLevelSharedTripwireMixin {
    @Inject(method = "gameEvent", at = @At("HEAD"))
    private void mt_region$twGameEvent(CallbackInfo ci) {
        SharedAccessTripwire.hit("ServerLevel.gameEvent");
    }

    @Inject(method = "sendBlockUpdated", at = @At("HEAD"))
    private void mt_region$twSendBlockUpdated(CallbackInfo ci) {
        SharedAccessTripwire.hit("ServerLevel.sendBlockUpdated");
    }

    @Inject(method = "getRaids", at = @At("HEAD"))
    private void mt_region$twGetRaids(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("ServerLevel.getRaids");
    }
}
