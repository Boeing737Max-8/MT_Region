package Thanhhoa.mt_region.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.ArrayList;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.LongStream;
import java.util.stream.Stream;

/**
 * Dùng ReentrantReadWriteLock để các worker đọc song song không chặn nhau (tối ưu cho -Dmt_region.entityRead=live).
 * Riêng {@code forEachAccessibleNonEmptySection} chỉ giữ readLock trong lúc snapshot danh sách EntitySection,
 * rồi NHẢ khóa trước khi gọi consumer -> hết hẳn deadlock nâng cấp readLock -> writeLock và không giữ khóa khi duyệt predicate.
 * {@code getEntities} (cả 2 overload) của vanilla chỉ delegate vào {@code forEachAccessibleNonEmptySection} nên không bọc thêm khóa thừa.
 */
@Mixin(EntitySectionStorage.class)
public abstract class EntitySectionStorageMixin<T extends EntityAccess> {
    @Unique
    private final ReentrantReadWriteLock mt_region$rwLock = new ReentrantReadWriteLock();

    /** Scratch buffer tái sử dụng cho mỗi thread (depth 0), tránh cấp phát ArrayList mỗi lần getEntities(). */
    @Unique
    private static final ThreadLocal<ArrayList<Object>> mt_region$snapshotBuf = ThreadLocal.withInitial(() -> new ArrayList<>(8));
    @Unique
    private static final ThreadLocal<Boolean> mt_region$snapshotInUse = ThreadLocal.withInitial(() -> Boolean.FALSE);

    @Shadow
    public abstract EntitySection<T> getSection(long sectionPos);

    @SuppressWarnings("unchecked")
    @WrapMethod(method = "forEachAccessibleNonEmptySection")
    private void mt_region$syncForEach(AABB boundingBox, AbortableIterationConsumer<EntitySection<T>> consumer,
                                       Operation<Void> original) {
        boolean reuse = !mt_region$snapshotInUse.get();
        ArrayList<EntitySection<T>> snapshot;
        if (reuse) {
            mt_region$snapshotInUse.set(Boolean.TRUE);
            snapshot = (ArrayList<EntitySection<T>>) (ArrayList<?>) mt_region$snapshotBuf.get();
            snapshot.clear();
        } else {
            snapshot = new ArrayList<>(4);
        }
        try {
            var rLock = mt_region$rwLock.readLock();
            rLock.lock();
            try {
                original.call(boundingBox, (AbortableIterationConsumer<EntitySection<T>>) section -> {
                    snapshot.add(section);
                    return AbortableIterationConsumer.Continuation.CONTINUE;
                });
            } finally {
                rLock.unlock();
            }
            for (int i = 0, n = snapshot.size(); i < n; i++) {
                if (consumer.accept(snapshot.get(i)).shouldAbort()) {
                    break;
                }
            }
        } finally {
            if (reuse) {
                snapshot.clear();
                mt_region$snapshotInUse.set(Boolean.FALSE);
            }
        }
    }

    @WrapMethod(method = "getExistingSectionPositionsInChunk")
    private LongStream mt_region$syncGetExistingPositions(long pos, Operation<LongStream> original) {
        var rLock = mt_region$rwLock.readLock();
        rLock.lock();
        try {
            long[] snapshot = original.call(pos).toArray();
            return LongStream.of(snapshot);
        } finally {
            rLock.unlock();
        }
    }

    @WrapMethod(method = "getExistingSectionsInChunk")
    private Stream<EntitySection<T>> mt_region$syncGetExistingSections(long pos, Operation<Stream<EntitySection<T>>> original) {
        var rLock = mt_region$rwLock.readLock();
        rLock.lock();
        try {
            return original.call(pos).toList().stream();
        } finally {
            rLock.unlock();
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
        var rLock = mt_region$rwLock.readLock();
        rLock.lock();
        try {
            return original.call(sectionPos);
        } finally {
            rLock.unlock();
        }
    }

    @WrapMethod(method = "getAllChunksWithExistingSections")
    private LongSet mt_region$syncGetAllChunks(Operation<LongSet> original) {
        var rLock = mt_region$rwLock.readLock();
        rLock.lock();
        try {
            // Vanilla đã tạo LongOpenHashSet mới và trả về.
            return original.call();
        } finally {
            rLock.unlock();
        }
    }

    @WrapMethod(method = "remove")
    private void mt_region$syncRemove(long sectionPos, Operation<Void> original) {
        var wLock = mt_region$rwLock.writeLock();
        wLock.lock();
        try {
            original.call(sectionPos);
        } finally {
            wLock.unlock();
        }
    }

    @WrapMethod(method = "count")
    private int mt_region$syncCount(Operation<Integer> original) {
        var rLock = mt_region$rwLock.readLock();
        rLock.lock();
        try {
            return original.call();
        } finally {
            rLock.unlock();
        }
    }
}
