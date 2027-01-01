package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.util.CachedDirections;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Tránh clone mảng {@code Direction.values()} trong {@link Level#updateNeighbourForOutputSignal}
 * (tương đương {@code alloc.enum_values} của Lithium).
 */
@Mixin(Level.class)
public abstract class LevelDirectionCacheMixin {

    @Redirect(
            method = "updateNeighbourForOutputSignal",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/core/Direction;values()[Lnet/minecraft/core/Direction;"
            )
    )
    private Direction[] mt_region$cachedDirections() {
        return CachedDirections.ALL;
    }
}
