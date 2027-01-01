package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.LevelSnapshotLocal;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.ArrayList;

/**
 * Cô lập {@code Level.captureBlockSnapshots}, {@code capturedBlockSnapshots} và {@code restoringBlockSnapshots}
 * trong {@link CommonHooks#onPlaceItemIntoWorld}.
 */
@Mixin(value = CommonHooks.class, remap = false)
public abstract class CommonHooksSnapshotMixin {

    @Redirect(
            method = "onPlaceItemIntoWorld",
            at = @At(
                    value = "FIELD",
                    opcode = Opcodes.PUTFIELD,
                    target = "Lnet/minecraft/world/level/Level;captureBlockSnapshots:Z"
            ),
            remap = false
    )
    private static void mt_region$setCaptureBlockSnapshots(Level instance, boolean value) {
        LevelSnapshotLocal.setCapturing(instance, value);
    }

    @Redirect(
            method = "onPlaceItemIntoWorld",
            at = @At(
                    value = "FIELD",
                    opcode = Opcodes.GETFIELD,
                    target = "Lnet/minecraft/world/level/Level;capturedBlockSnapshots:Ljava/util/ArrayList;"
            ),
            remap = false
    )
    private static ArrayList<BlockSnapshot> mt_region$getCapturedBlockSnapshots(Level instance) {
        return LevelSnapshotLocal.getCaptured(instance);
    }

    @Redirect(
            method = "onPlaceItemIntoWorld",
            at = @At(
                    value = "FIELD",
                    opcode = Opcodes.PUTFIELD,
                    target = "Lnet/minecraft/world/level/Level;restoringBlockSnapshots:Z"
            ),
            remap = false
    )
    private static void mt_region$setRestoringBlockSnapshots(Level instance, boolean value) {
        LevelSnapshotLocal.setRestoring(instance, value);
    }
}
