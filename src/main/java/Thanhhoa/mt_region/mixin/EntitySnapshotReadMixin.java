package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.EntitySnapshotTable;
import Thanhhoa.mt_region.core.region.RegionScheduler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Đọc chéo {@link Entity} thẳng từ các cột SoA / ECS của {@link EntitySnapshotTable} (không đuổi con trỏ object Snapshot).
 * Chỉ đọc thẳng các field trên {@link RegionScheduler.RegionWorkerThread}.
 */
@Mixin(Entity.class)
public abstract class EntitySnapshotReadMixin {
    @Shadow
    private int id;

    @Unique
    private EntitySnapshotTable mt_region$table() {
        if (!EntitySnapshotTable.ENABLED) {
            return null;
        }
        Thread cur = Thread.currentThread();
        if (!(cur instanceof RegionScheduler.RegionWorkerThread w)) {
            return null;
        }
        if (w.currentTickingEntity == (Object) this) {
            return null;
        }
        return w.actingSnapshots;
    }

    @Unique
    private int mt_region$visibleRow(EntitySnapshotTable snap) {
        RegionScheduler.RegionWorkerThread w = (RegionScheduler.RegionWorkerThread) Thread.currentThread();
        return snap.findVisibleRow(w.actingRegionId, w.actingEntitySharded, this.id);
    }

    @Inject(method = "getX()D", at = @At("HEAD"), cancellable = true)
    private void mt_region$snapX(CallbackInfoReturnable<Double> cir) {
        EntitySnapshotTable snap = mt_region$table();
        if (snap != null) {
            int row = mt_region$visibleRow(snap);
            if (row >= 0) {
                cir.setReturnValue(snap.x(row));
            }
        }
    }

    @Inject(method = "getY()D", at = @At("HEAD"), cancellable = true)
    private void mt_region$snapY(CallbackInfoReturnable<Double> cir) {
        EntitySnapshotTable snap = mt_region$table();
        if (snap != null) {
            int row = mt_region$visibleRow(snap);
            if (row >= 0) {
                cir.setReturnValue(snap.y(row));
            }
        }
    }

    @Inject(method = "getZ()D", at = @At("HEAD"), cancellable = true)
    private void mt_region$snapZ(CallbackInfoReturnable<Double> cir) {
        EntitySnapshotTable snap = mt_region$table();
        if (snap != null) {
            int row = mt_region$visibleRow(snap);
            if (row >= 0) {
                cir.setReturnValue(snap.z(row));
            }
        }
    }

    @Inject(method = "position()Lnet/minecraft/world/phys/Vec3;", at = @At("HEAD"), cancellable = true)
    private void mt_region$snapPosition(CallbackInfoReturnable<Vec3> cir) {
        EntitySnapshotTable snap = mt_region$table();
        if (snap != null) {
            int row = mt_region$visibleRow(snap);
            if (row >= 0) {
                cir.setReturnValue(snap.position(row));
            }
        }
    }

    @Inject(method = "getBoundingBox()Lnet/minecraft/world/phys/AABB;", at = @At("HEAD"), cancellable = true)
    private void mt_region$snapBoundingBox(CallbackInfoReturnable<AABB> cir) {
        EntitySnapshotTable snap = mt_region$table();
        if (snap != null) {
            int row = mt_region$visibleRow(snap);
            if (row >= 0) {
                cir.setReturnValue(snap.boundingBox(row));
            }
        }
    }

    @Inject(method = "blockPosition()Lnet/minecraft/core/BlockPos;", at = @At("HEAD"), cancellable = true)
    private void mt_region$snapBlockPosition(CallbackInfoReturnable<BlockPos> cir) {
        EntitySnapshotTable snap = mt_region$table();
        if (snap != null) {
            int row = mt_region$visibleRow(snap);
            if (row >= 0) {
                BlockPos bp = snap.blockPos(row);
                if (bp != null) {
                    cir.setReturnValue(bp);
                }
            }
        }
    }

    @Inject(method = "chunkPosition()Lnet/minecraft/world/level/ChunkPos;", at = @At("HEAD"), cancellable = true)
    private void mt_region$snapChunkPosition(CallbackInfoReturnable<ChunkPos> cir) {
        EntitySnapshotTable snap = mt_region$table();
        if (snap != null) {
            int row = mt_region$visibleRow(snap);
            if (row >= 0) {
                ChunkPos cp = snap.chunkPos(row);
                if (cp != null) {
                    cir.setReturnValue(cp);
                }
            }
        }
    }

    @Inject(method = "isAlive()Z", at = @At("HEAD"), cancellable = true)
    private void mt_region$snapIsAlive(CallbackInfoReturnable<Boolean> cir) {
        EntitySnapshotTable snap = mt_region$table();
        if (snap != null) {
            int row = mt_region$visibleRow(snap);
            if (row >= 0) {
                cir.setReturnValue(snap.isAlive(row));
            }
        }
    }

    @Inject(method = "isRemoved()Z", at = @At("HEAD"), cancellable = true)
    private void mt_region$snapIsRemoved(CallbackInfoReturnable<Boolean> cir) {
        EntitySnapshotTable snap = mt_region$table();
        if (snap != null) {
            int row = mt_region$visibleRow(snap);
            if (row >= 0) {
                cir.setReturnValue(snap.isRemoved(row));
            }
        }
    }
}
