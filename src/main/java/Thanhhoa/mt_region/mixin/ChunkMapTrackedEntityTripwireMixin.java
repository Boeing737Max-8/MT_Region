package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.SharedAccessTripwire;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class ChunkMapTrackedEntityTripwireMixin {
    @Inject(method = "updatePlayer", at = @At("HEAD"))
    private void mt_region$twUpdatePlayer(CallbackInfo ci) {
        SharedAccessTripwire.hit("TrackedEntity.updatePlayer");
    }

    @Inject(method = "updatePlayers", at = @At("HEAD"))
    private void mt_region$twUpdatePlayers(CallbackInfo ci) {
        SharedAccessTripwire.hit("TrackedEntity.updatePlayers");
    }

    @Inject(method = "removePlayer", at = @At("HEAD"))
    private void mt_region$twRemovePlayer(CallbackInfo ci) {
        SharedAccessTripwire.hit("TrackedEntity.removePlayer");
    }

    @Inject(method = "broadcast", at = @At("HEAD"))
    private void mt_region$twBroadcast(CallbackInfo ci) {
        SharedAccessTripwire.hit("TrackedEntity.broadcast");
    }

    @Inject(method = "broadcastAndSend", at = @At("HEAD"))
    private void mt_region$twBroadcastAndSend(CallbackInfo ci) {
        SharedAccessTripwire.hit("TrackedEntity.broadcastAndSend");
    }
}
