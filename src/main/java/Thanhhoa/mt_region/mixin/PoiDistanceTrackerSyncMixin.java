package Thanhhoa.mt_region.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Đồng bộ hóa PoiManager$DistanceTracker trên chính PoiManager cha (this$0) để tránh race trên
 * LongLinkedOpenHashSet / Long2ByteMap và không bao giờ khóa chéo với PoiManagerSyncMixin.
 */
@Mixin(targets = "net.minecraft.world.entity.ai.village.poi.PoiManager$DistanceTracker")
public abstract class PoiDistanceTrackerSyncMixin {
    @Shadow
    @Final
    PoiManager this$0;

    @WrapMethod(method = "runAllUpdates")
    private void mt_region$syncRunAllUpdates(Operation<Void> original) {
        synchronized (this.this$0) {
            original.call();
        }
    }

    @WrapMethod(method = "getLevel")
    private int mt_region$syncGetLevel(long sectionPos, Operation<Integer> original) {
        synchronized (this.this$0) {
            return original.call(sectionPos);
        }
    }

    @WrapMethod(method = "setLevel")
    private void mt_region$syncSetLevel(long sectionPos, int level, Operation<Void> original) {
        synchronized (this.this$0) {
            original.call(sectionPos, level);
        }
    }
}
