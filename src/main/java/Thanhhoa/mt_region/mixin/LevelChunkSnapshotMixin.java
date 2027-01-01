package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.LevelSnapshotLocal;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Cô lập việc đọc {@code Level.captureBlockSnapshots} trong {@link LevelChunk#setBlockState}.
 */
@Mixin(LevelChunk.class)
public abstract class LevelChunkSnapshotMixin {

    @Redirect(
            method = "setBlockState",
            at = @At(
                    value = "FIELD",
                    opcode = Opcodes.GETFIELD,
                    target = "Lnet/minecraft/world/level/Level;captureBlockSnapshots:Z"
            )
    )
    private boolean mt_region$getCaptureBlockSnapshots(Level instance) {
        return LevelSnapshotLocal.isCapturing(instance);
    }
}
