package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.LevelSnapshotLocal;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.ArrayList;

/**
 * Cô lập việc đọc {@code captureBlockSnapshots} / {@code capturedBlockSnapshots} trong {@link Level#setBlock}.
 */
@Mixin(Level.class)
public abstract class LevelSnapshotCaptureMixin {

    @Redirect(
            method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At(
                    value = "FIELD",
                    opcode = Opcodes.GETFIELD,
                    target = "Lnet/minecraft/world/level/Level;captureBlockSnapshots:Z"
            )
    )
    private boolean mt_region$getCaptureBlockSnapshots(Level instance) {
        return LevelSnapshotLocal.isCapturing(instance);
    }

    @Redirect(
            method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At(
                    value = "FIELD",
                    opcode = Opcodes.GETFIELD,
                    target = "Lnet/minecraft/world/level/Level;capturedBlockSnapshots:Ljava/util/ArrayList;"
            )
    )
    private ArrayList<BlockSnapshot> mt_region$getCapturedBlockSnapshots(Level instance) {
        return LevelSnapshotLocal.getCaptured(instance);
    }
}
