package Thanhhoa.mt_region.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.RedstoneTorchBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * RedstoneTorchBlock.RECENT_TOGGLES là WeakHashMap + ArrayList dùng chung, không thread-safe khi nhiều worker
 * cùng tick đuốc redstone. Đồng bộ hóa isToggledTooFrequently để tránh race/ConcurrentModificationException.
 */
@Mixin(RedstoneTorchBlock.class)
public abstract class RedstoneTorchBlockMixin {
    @Unique
    private static final Object mt_region$lock = new Object();

    @WrapMethod(method = "isToggledTooFrequently")
    private static boolean mt_region$syncToggled(Level level, BlockPos pos, boolean logToggle,
                                                 Operation<Boolean> original) {
        synchronized (mt_region$lock) {
            return original.call(level, pos, logToggle);
        }
    }
}
