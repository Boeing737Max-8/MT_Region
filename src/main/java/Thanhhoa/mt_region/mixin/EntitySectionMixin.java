package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.RegionEngine;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.logging.LogUtils;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.entity.Visibility;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import java.util.stream.Stream;

/**
 * Đồng bộ hóa EntitySection (ClassInstanceMultiMap bên trong không thread-safe khi vừa đọc vừa thêm/xóa entity).
 */
@Mixin(EntitySection.class)
public abstract class EntitySectionMixin<T extends EntityAccess> {
    @Unique
    private static final Logger mt_region$LOGGER = LogUtils.getLogger();
    @Unique
    private static final ThreadLocal<Integer> mt_region$scanDepth = ThreadLocal.withInitial(() -> 0);

    @Unique
    private final Object mt_region$lock = new Object();

    @WrapMethod(method = "add")
    private void mt_region$syncAdd(T entity, Operation<Void> original) {
        synchronized (mt_region$lock) {
            original.call(entity);
        }
    }

    @WrapMethod(method = "remove")
    private boolean mt_region$syncRemove(T entity, Operation<Boolean> original) {
        synchronized (mt_region$lock) {
            return original.call(entity);
        }
    }

    @WrapMethod(method = "getEntities(Lnet/minecraft/world/phys/AABB;Lnet/minecraft/util/AbortableIterationConsumer;)Lnet/minecraft/util/AbortableIterationConsumer$Continuation;")
    private AbortableIterationConsumer.Continuation mt_region$syncGetEntities(AABB bounds,
                                                                               AbortableIterationConsumer<T> consumer,
                                                                               Operation<AbortableIterationConsumer.Continuation> original) {
        int depth = mt_region$scanDepth.get();
        if (depth > 0 && RegionEngine.isRegionWorker()) {
            mt_region$LOGGER.error("[MT_Region] Nested EntitySection.getEntities inside predicate (deadlock risk)",
                    new IllegalStateException("Nested entity query while holding EntitySection lock"));
        }
        mt_region$scanDepth.set(depth + 1);
        try {
            synchronized (mt_region$lock) {
                return original.call(bounds, consumer);
            }
        } finally {
            mt_region$scanDepth.set(depth);
        }
    }

    @WrapMethod(method = "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/util/AbortableIterationConsumer;)Lnet/minecraft/util/AbortableIterationConsumer$Continuation;")
    private <U extends T> AbortableIterationConsumer.Continuation mt_region$syncGetEntitiesTyped(
            EntityTypeTest<T, U> test, AABB bounds, AbortableIterationConsumer<? super U> consumer,
            Operation<AbortableIterationConsumer.Continuation> original) {
        int depth = mt_region$scanDepth.get();
        if (depth > 0 && RegionEngine.isRegionWorker()) {
            mt_region$LOGGER.error("[MT_Region] Nested EntitySection.getEntities inside predicate (deadlock risk)",
                    new IllegalStateException("Nested entity query while holding EntitySection lock"));
        }
        mt_region$scanDepth.set(depth + 1);
        try {
            synchronized (mt_region$lock) {
                return original.call(test, bounds, consumer);
            }
        } finally {
            mt_region$scanDepth.set(depth);
        }
    }

    @WrapMethod(method = "isEmpty")
    private boolean mt_region$syncIsEmpty(Operation<Boolean> original) {
        synchronized (mt_region$lock) {
            return original.call();
        }
    }

    @WrapMethod(method = "getEntities()Ljava/util/stream/Stream;")
    private Stream<T> mt_region$syncGetEntitiesStream(Operation<Stream<T>> original) {
        synchronized (mt_region$lock) {
            return original.call();
        }
    }

    @WrapMethod(method = "getStatus")
    private Visibility mt_region$syncGetStatus(Operation<Visibility> original) {
        synchronized (mt_region$lock) {
            return original.call();
        }
    }

    @WrapMethod(method = "updateChunkStatus")
    private Visibility mt_region$syncUpdateChunkStatus(Visibility chunkStatus, Operation<Visibility> original) {
        synchronized (mt_region$lock) {
            return original.call(chunkStatus);
        }
    }

    @WrapMethod(method = "size")
    private int mt_region$syncSize(Operation<Integer> original) {
        synchronized (mt_region$lock) {
            return original.call();
        }
    }
}
