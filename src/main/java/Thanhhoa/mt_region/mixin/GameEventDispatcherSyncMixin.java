package Thanhhoa.mt_region.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.Holder;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.GameEventDispatcher;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(GameEventDispatcher.class)
public abstract class GameEventDispatcherSyncMixin {
    @WrapMethod(method = "post")
    private void mt_region$syncPost(Holder<GameEvent> gameEvent, Vec3 pos, GameEvent.Context context,
                                    Operation<Void> original) {
        synchronized (this) {
            original.call(gameEvent, pos, context);
        }
    }
}
