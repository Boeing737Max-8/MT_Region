package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.region.RegionEngine;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Cổng truy vấn entity theo vùng. Mọi getEntities / getEntitiesOfClass / getEntityCollisions đều đi qua hai hàm này.
 * Worker chỉ được đọc section entity nằm trong region của mình (chỉ chủ ghi trong barrier, nên không có race, không cần
 * khóa). Vùng truy vấn chạm chunk của region khác thì trả kết quả rỗng và nhờ RegionGate tính gợi ý gộp.
 */
@Mixin(Level.class)
public abstract class EntityQueryGuardMixin {
    /** Bán kính tối đa của entity mà EntitySectionStorage cộng thêm khi tìm section. */
    @Unique
    private static final double MAX_ENTITY_RADIUS = 2.0;

    /** Công tắc Bước 1: -Dmt_region.entityRead=live|empty (mặc định live). */
    @Unique
    private static final boolean ENTITY_READ_LIVE =
            !"empty".equalsIgnoreCase(System.getProperty("mt_region.entityRead", "live"));

    @Unique
    private boolean mt_region$mayQuery(AABB bounds) {
        if (ENTITY_READ_LIVE || !RegionEngine.isRegionWorker() || !(this instanceof RegionGateProvider provider)) {
            return true;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null || !gate.engine().isLive()) {
            return true;
        }
        boolean owned = gate.ownsFootprint(
                Mth.floor(bounds.minX - MAX_ENTITY_RADIUS) >> 4,
                Mth.floor(bounds.maxX + MAX_ENTITY_RADIUS) >> 4,
                Mth.floor(bounds.minZ - MAX_ENTITY_RADIUS) >> 4,
                Mth.floor(bounds.maxZ + MAX_ENTITY_RADIUS) >> 4
        );
        if (!owned) {
            gate.engine().metrics.entityQueryEmpty.increment();
        }
        return owned;
    }

    @Inject(
            method = "getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;",
            at = @At("HEAD"),
            cancellable = true
    )
    private void mt_region$guardEntityList(Entity except, AABB bounds, Predicate<? super Entity> predicate,
                                           CallbackInfoReturnable<List<Entity>> cir) {
        if (!mt_region$mayQuery(bounds)) {
            cir.setReturnValue(new ArrayList<>());
        }
    }

    @Inject(
            method = "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;Ljava/util/List;I)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private <T extends Entity> void mt_region$guardEntityTyped(EntityTypeTest<Entity, T> test, AABB bounds,
                                                               Predicate<? super T> predicate, List<? super T> output,
                                                               int maxResults, CallbackInfo ci) {
        if (!mt_region$mayQuery(bounds)) {
            ci.cancel();
        }
    }
}
