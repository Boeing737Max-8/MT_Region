package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.util.SafeDistanceSort;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.sensing.NearestLivingEntitySensor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Comparator;
import java.util.List;

/**
 * Snapshot khoảng cách trước khi sort trong {@link NearestLivingEntitySensor#doTick} để tránh
 * lỗi TimSort khi entity ở region khác di chuyển đồng thời dưới chế độ {@code -Dmt_region.entityRead=live}.
 */
@Mixin(NearestLivingEntitySensor.class)
public abstract class NearestLivingEntitySensorMixin<T extends LivingEntity> {

    @Redirect(
            method = "doTick",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/List;sort(Ljava/util/Comparator;)V"
            )
    )
    private void mt_region$safeSort(List<LivingEntity> list, Comparator<LivingEntity> comparator,
                                    ServerLevel level, T entity) {
        SafeDistanceSort.sortByDistance(list, entity, comparator);
    }
}
