package Thanhhoa.mt_region.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.entity.Visibility;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import java.util.ArrayList;
import java.util.stream.Stream;

/**
 * Đồng bộ hóa EntitySection (ClassInstanceMultiMap bên trong không thread-safe khi vừa đọc vừa thêm/xóa entity).
 * Các hàm duyệt {@code getEntities} snapshot phần tử matching vào scratch buffer rồi NHẢ khóa trước khi gọi
 * {@code consumer}, triệt tiêu nguy cơ AB-BA deadlock và giảm tranh chấp khóa khi predicate chạy nặng / đệ quy.
 */
@Mixin(EntitySection.class)
public abstract class EntitySectionMixin<T extends EntityAccess> {
    @Unique
    private static final ThreadLocal<ArrayList<Object>> mt_region$snapshotBuf = ThreadLocal.withInitial(() -> new ArrayList<>(16));
    @Unique
    private static final ThreadLocal<Boolean> mt_region$snapshotInUse = ThreadLocal.withInitial(() -> Boolean.FALSE);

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

    @SuppressWarnings("unchecked")
    @WrapMethod(method = "getEntities(Lnet/minecraft/world/phys/AABB;Lnet/minecraft/util/AbortableIterationConsumer;)Lnet/minecraft/util/AbortableIterationConsumer$Continuation;")
    private AbortableIterationConsumer.Continuation mt_region$syncGetEntities(AABB bounds,
                                                                               AbortableIterationConsumer<T> consumer,
                                                                               Operation<AbortableIterationConsumer.Continuation> original) {
        boolean reuse = !mt_region$snapshotInUse.get();
        ArrayList<T> snapshot;
        if (reuse) {
            mt_region$snapshotInUse.set(Boolean.TRUE);
            snapshot = (ArrayList<T>) (ArrayList<?>) mt_region$snapshotBuf.get();
            snapshot.clear();
        } else {
            snapshot = new ArrayList<>(8);
        }
        try {
            synchronized (mt_region$lock) {
                original.call(bounds, (AbortableIterationConsumer<T>) entity -> {
                    snapshot.add(entity);
                    return AbortableIterationConsumer.Continuation.CONTINUE;
                });
            }
            for (int i = 0, n = snapshot.size(); i < n; i++) {
                if (consumer.accept(snapshot.get(i)).shouldAbort()) {
                    return AbortableIterationConsumer.Continuation.ABORT;
                }
            }
            return AbortableIterationConsumer.Continuation.CONTINUE;
        } finally {
            if (reuse) {
                snapshot.clear();
                mt_region$snapshotInUse.set(Boolean.FALSE);
            }
        }
    }

    @SuppressWarnings("unchecked")
    @WrapMethod(method = "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/util/AbortableIterationConsumer;)Lnet/minecraft/util/AbortableIterationConsumer$Continuation;")
    private <U extends T> AbortableIterationConsumer.Continuation mt_region$syncGetEntitiesTyped(
            EntityTypeTest<T, U> test, AABB bounds, AbortableIterationConsumer<? super U> consumer,
            Operation<AbortableIterationConsumer.Continuation> original) {
        boolean reuse = !mt_region$snapshotInUse.get();
        ArrayList<U> snapshot;
        if (reuse) {
            mt_region$snapshotInUse.set(Boolean.TRUE);
            snapshot = (ArrayList<U>) (ArrayList<?>) mt_region$snapshotBuf.get();
            snapshot.clear();
        } else {
            snapshot = new ArrayList<>(8);
        }
        try {
            synchronized (mt_region$lock) {
                original.call(test, bounds, (AbortableIterationConsumer<U>) entity -> {
                    snapshot.add(entity);
                    return AbortableIterationConsumer.Continuation.CONTINUE;
                });
            }
            for (int i = 0, n = snapshot.size(); i < n; i++) {
                if (consumer.accept(snapshot.get(i)).shouldAbort()) {
                    return AbortableIterationConsumer.Continuation.ABORT;
                }
            }
            return AbortableIterationConsumer.Continuation.CONTINUE;
        } finally {
            if (reuse) {
                snapshot.clear();
                mt_region$snapshotInUse.set(Boolean.FALSE);
            }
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
            return original.call().toList().stream();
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
