package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.SharedAccessTripwire;
import net.minecraft.world.level.gameevent.GameEventDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameEventDispatcher.class)
public abstract class GameEventDispatcherTripwireMixin {
    @Inject(method = "post", at = @At("HEAD"))
    private void mt_region$twPost(CallbackInfo ci) {
        SharedAccessTripwire.hit("GameEventDispatcher.post");
    }
}
