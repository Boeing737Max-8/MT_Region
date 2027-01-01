package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.util.SafeDistanceSort;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.sensing.NearestItemSensor;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Comparator;
import java.util.List;

/**
 * Snapshot khoảng cách trước khi sort trong {@link NearestItemSensor#doTick} để tránh
 * lỗi TimSort khi item entity ở region khác di chuyển đồng thời dưới chế độ {@code -Dmt_region.entityRead=live}.
 */
@Mixin(NearestItemSensor.class)
public abstract class NearestItemSensorMixin {

    @Redirect(
            method = "doTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Mob;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/List;sort(Ljava/util/Comparator;)V"
            )
    )
    private void mt_region$safeSort(List<ItemEntity> list, Comparator<ItemEntity> comparator,
                                    ServerLevel level, Mob entity) {
        SafeDistanceSort.sortByDistance(list, entity, comparator);
    }
}
