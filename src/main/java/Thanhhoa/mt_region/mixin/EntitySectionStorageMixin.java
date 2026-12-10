package Thanhhoa.mt_region.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.LongStream;
import java.util.stream.Stream;

/**
 * Dùng ReentrantReadWriteLock cho EntitySectionStorage:
 * nhiều worker đọc song song không chặn nhau (getEntities, forEachAccessibleNonEmptySection, getSection),
 * chỉ khóa write khi tạo section mới hoặc xóa section rỗng.
 */
@Mixin(EntitySectionStorage.class)
public abstract class EntitySectionStorageMixin<T extends EntityAccess> {
    @Unique
    private final ReentrantReadWriteLock mt_region$rwLock = new ReentrantReadWriteLock();

    @Shadow
    public abstract EntitySection<T> getSection(long sectionPos);

    @WrapMethod(method = "forEachAccessibleNonEmptySection")
    private void mt_region$syncForEach(AABB boundingBox, AbortableIterationConsumer<EntitySection<T>> consumer,
                                       Operation<Void> original) {
        var lock = mt_region$rwLock.readLock();
        lock.lock();
        try {
            original.call(boundingBox, consumer);
        } finally {
            lock.unlock();
        }
    }

    @WrapMethod(method = "getExistingSectionPositionsInChunk")
    private LongStream mt_region$syncGetExistingPositions(long pos, Operation<LongStream> original) {
        var lock = mt_region$rwLock.readLock();
        lock.lock();
        try {
            return original.call(pos);
        } finally {
            lock.unlock();
        }
    }

    @WrapMethod(method = "getExistingSectionsInChunk")
    private Stream<EntitySection<T>> mt_region$syncGetExistingSections(long pos, Operation<Stream<EntitySection<T>>> original) {
        var lock = mt_region$rwLock.readLock();
        lock.lock();
        try {
            return original.call(pos);
        } finally {
            lock.unlock();
        }
    }

    @WrapMethod(method = "getOrCreateSection")
    private EntitySection<T> mt_region$syncGetOrCreateSection(long sectionPos, Operation<EntitySection<T>> original) {
        var rLock = mt_region$rwLock.readLock();
        rLock.lock();
        try {
            EntitySection<T> existing = this.getSection(sectionPos);
            if (existing != null) {
                return existing;
            }
        } finally {
            rLock.unlock();
        }
        var wLock = mt_region$rwLock.writeLock();
        wLock.lock();
        try {
            return original.call(sectionPos);
        } finally {
            wLock.unlock();
        }
    }

    @WrapMethod(method = "getSection")
    private EntitySection<T> mt_region$syncGetSection(long sectionPos, Operation<EntitySection<T>> original) {
        var lock = mt_region$rwLock.readLock();
        lock.lock();
        try {
            return original.call(sectionPos);
        } finally {
            lock.unlock();
        }
    }

    @WrapMethod(method = "getAllChunksWithExistingSections")
    private LongSet mt_region$syncGetAllChunks(Operation<LongSet> original) {
        var lock = mt_region$rwLock.readLock();
        lock.lock();
        try {
            return original.call();
        } finally {
            lock.unlock();
        }
    }

    @WrapMethod(method = "getEntities(Lnet/minecraft/world/phys/AABB;Lnet/minecraft/util/AbortableIterationConsumer;)V")
    private void mt_region$syncGetEntities(AABB bounds, AbortableIterationConsumer<T> consumer, Operation<Void> original) {
        var lock = mt_region$rwLock.readLock();
        lock.lock();
        try {
            original.call(bounds, consumer);
        } finally {
            lock.unlock();
        }
    }

    @WrapMethod(method = "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/util/AbortableIterationConsumer;)V")
    private <U extends T> void mt_region$syncGetEntitiesTyped(EntityTypeTest<T, U> test, AABB bounds,
                                                             AbortableIterationConsumer<U> consumer,
                                                             Operation<Void> original) {
        var lock = mt_region$rwLock.readLock();
        lock.lock();
        try {
            original.call(test, bounds, consumer);
        } finally {
            lock.unlock();
        }
    }

    @WrapMethod(method = "remove")
    private void mt_region$syncRemove(long sectionPos, Operation<Void> original) {
        var lock = mt_region$rwLock.writeLock();
        lock.lock();
        try {
            original.call(sectionPos);
        } finally {
            lock.unlock();
        }
    }

    @WrapMethod(method = "count")
    private int mt_region$syncCount(Operation<Integer> original) {
        var lock = mt_region$rwLock.readLock();
        lock.lock();
        try {
            return original.call();
        } finally {
            lock.unlock();
        }
    }
}
