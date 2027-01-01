package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.util.CachedDirections;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.RedStoneWireBlock;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * RedStoneWireBlock là singleton với trường mutable {@code shouldSignal}.
 * Khi nhiều worker cùng chạy {@code calculateTargetStrength}, ghi đè {@code shouldSignal} lẫn nhau gây sai tín hiệu
 * và làm {@code CollectingNeighborUpdater} lặp 1.000.000 lần. Chuyển sang {@link ThreadLocal} để mỗi thread độc lập.
 */
@Mixin(RedStoneWireBlock.class)
public abstract class RedStoneWireBlockMixin {
    @Unique
    private final ThreadLocal<Boolean> mt_region$shouldSignal = ThreadLocal.withInitial(() -> Boolean.TRUE);

    @Redirect(
            method = "calculateTargetStrength",
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/world/level/block/RedStoneWireBlock;shouldSignal:Z",
                    opcode = Opcodes.PUTFIELD
            )
    )
    private void mt_region$setShouldSignal(RedStoneWireBlock instance, boolean value) {
        this.mt_region$shouldSignal.set(value ? Boolean.TRUE : Boolean.FALSE);
    }

    @Redirect(
            method = {"getDirectSignal", "getSignal", "isSignalSource"},
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/world/level/block/RedStoneWireBlock;shouldSignal:Z",
                    opcode = Opcodes.GETFIELD
            )
    )
    private boolean mt_region$getShouldSignal(RedStoneWireBlock instance) {
        return this.mt_region$shouldSignal.get();
    }

    @Redirect(
            method = {"updatePowerStrength", "checkCornerChangeAt", "onRemove"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/core/Direction;values()[Lnet/minecraft/core/Direction;"
            )
    )
    private Direction[] mt_region$cachedDirections() {
        return CachedDirections.ALL;
    }
}
