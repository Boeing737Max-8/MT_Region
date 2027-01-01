package Thanhhoa.mt_region.mixin;

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;

/**
 * Cô lập {@code Block.capturedDrops} (biến static dùng chung trong NeoForge 1.21.1) theo từng thread.
 * Khi nhiều region worker cùng phá block (nước chảy, lá rụng, v.v.), {@code beginCapturingDrops()} /
 * {@code stopCapturingDrops()} / {@code popResource()} không còn ghi đè list của nhau hay trả {@code null}
 * gây {@code NullPointerException} ở {@code CommonHooks.handleBlockDrops}.
 */
@Mixin(Block.class)
public abstract class BlockDropCaptureMixin {
    @Unique
    private static final ThreadLocal<List<ItemEntity>> mt_region$drops = new ThreadLocal<>();

    @Redirect(
            method = {
                    "stopCapturingDrops",
                    "popResource(Lnet/minecraft/world/level/Level;Ljava/util/function/Supplier;Lnet/minecraft/world/item/ItemStack;)V"
            },
            at = @At(
                    value = "FIELD",
                    opcode = Opcodes.GETSTATIC,
                    target = "Lnet/minecraft/world/level/block/Block;capturedDrops:Ljava/util/List;"
            )
    )
    private static List<ItemEntity> mt_region$getDrops() {
        return mt_region$drops.get();
    }

    @Redirect(
            method = {"beginCapturingDrops", "stopCapturingDrops"},
            at = @At(
                    value = "FIELD",
                    opcode = Opcodes.PUTSTATIC,
                    target = "Lnet/minecraft/world/level/block/Block;capturedDrops:Ljava/util/List;"
            )
    )
    private static void mt_region$setDrops(List<ItemEntity> value) {
        if (value == null) {
            mt_region$drops.remove();
        } else {
            mt_region$drops.set(value);
        }
    }
}
