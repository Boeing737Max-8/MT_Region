package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.BlockWrite;
import Thanhhoa.mt_region.core.region.LevelWriteBuffer;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.core.region.SharedAccessTripwire;
import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mục 6.2 (Bước 4), #3 & #7: Cổng cho các đường ghi chéo biên trên Level:
 * setBlock (kèm recordGhost), getBlockState (readGhost cho worker), setBlockEntity, removeBlockEntity, addBlockEntityTicker.
 */
@Mixin(Level.class)
public abstract class LevelWriteGuardMixin {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** Bật bằng -Dmt_region.countForeignReads=true để đo số lần đọc thẳng chunk của region khác. */
    private static final boolean mt_region$COUNT_FOREIGN_READS = Boolean.getBoolean("mt_region.countForeignReads");

    @Inject(method = "getBlockEntity", at = @At("HEAD"), cancellable = true)
    private void mt_region$getBlockEntityOnWorker(BlockPos pos, CallbackInfoReturnable<BlockEntity> cir) {
        if (!RegionEngine.isRegionWorker() || !(this instanceof RegionGateProvider provider)) {
            return;
        }
        Level self = (Level) (Object) this;
        if (self.isClientSide || self.isOutsideBuildHeight(pos)) {
            return;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null || !gate.engine().isLive()) {
            return;
        }
        long chunkKey = ChunkPos.asLong(pos);
        var engine = gate.engine();
        var entry = engine.chunkIndex.getEntry(chunkKey);
        LevelChunk chunk = (entry != null) ? entry.chunk : self.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) {
            cir.setReturnValue(null);
            return;
        }
        boolean owned;
        if (entry == null) {
            owned = true;
        } else {
            var a = engine.acting();
            if (a == null) {
                owned = engine.isMainThread();
            } else {
                var st = entry.state;
                owned = (st.ready && st.region.resolve() == a && a.state == Thanhhoa.mt_region.core.region.RegionState.ACTIVE)
                        || gate.owns(chunkKey);
            }
        }
        if (owned) {
            cir.setReturnValue(chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.IMMEDIATE));
        } else {
            if (mt_region$COUNT_FOREIGN_READS) {
                SharedAccessTripwire.hit("foreign getBlockEntity");
            }
            cir.setReturnValue(chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK));
        }
    }

    @Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
    private void mt_region$readGhost(BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
        // Đường nóng nhất của mod: chạy cho MỌI getBlockState trên worker. Một lần tra bảng, không ThreadLocal.
        if (!RegionEngine.isRegionWorker() || !(this instanceof RegionGateProvider provider)) {
            return;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null) {
            return;
        }
        if (mt_region$COUNT_FOREIGN_READS && !gate.owns(ChunkPos.asLong(pos))) {
            SharedAccessTripwire.hit("foreign getBlockState");
        }
        BlockState ghost = gate.engine().readForeignGhost(ChunkPos.asLong(pos), pos.asLong());
        if (ghost != null) {
            cir.setReturnValue(ghost);
        }
    }

    @Inject(
        method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At("HEAD"),
        cancellable = true
    )
    private void mt_region$guardSetBlock(BlockPos pos, BlockState state, int flags, int recursionLeft, CallbackInfoReturnable<Boolean> cir) {
        if (!(this instanceof RegionGateProvider provider)) {
            return;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null) {
            return;
        }
        long chunkKey = ChunkPos.asLong(pos);
        var engine = gate.engine();
        if (!engine.isLive()) {
            return;
        }
        var entry = engine.chunkIndex.getEntry(chunkKey);
        var acting = engine.acting();
        Thanhhoa.mt_region.core.region.Region owner = null;
        boolean owned;
        if (entry == null) {
            owned = true;
        } else {
            var st = entry.state;
            owner = st.region.resolve();
            if (acting == null) {
                owned = engine.isMainThread();
            } else {
                owned = (st.ready && owner == acting && acting.state == Thanhhoa.mt_region.core.region.RegionState.ACTIVE)
                        || gate.owns(chunkKey);
            }
        }
        if (owned) {
            // Chỉ worker mới cần ghost. Main ghi giữa hai barrier lúc không còn worker nào đọc song song, và ghost của
            // Main sẽ che mất thay đổi đó khỏi worker ở barrier kế tiếp.
            if (RegionEngine.MULTI_THREAD_ENABLED && acting != null) {
                Level selfLevel = (Level) (Object) this;
                if (!selfLevel.isOutsideBuildHeight(pos)) {
                    // Đọc thẳng chunk qua cache ChunkIndex đã tra ở trên (không gọi lại ChunkIndex / ChunkSource)
                    LevelChunk lc = (entry != null && entry.chunk != null)
                            ? entry.chunk
                            : selfLevel.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
                    if (lc != null) {
                        BlockState oldState = lc.getBlockState(pos);
                        engine.recordGhost(owner, pos.asLong(), oldState);
                    }
                }
            }
            if (owner != null) {
                engine.touchChunk(owner);
            }
            return;
        }
        // if (RegionEngine.isRegionWorker()) {
        //     LOGGER.debug("[MT_Region] Write tripwire: worker ghi chéo setBlock tới chunk {}", chunkKey);
        // }
        Level self = (Level) (Object) this;
        boolean sent = gate.post(BlockWrite.set(chunkKey, self, pos, state, flags, recursionLeft));
        // Chunk đích không nhận được tin thì để vanilla chạy, không nuốt mất thao tác.
        if (sent) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "setBlockEntity", at = @At("HEAD"), cancellable = true)
    private void mt_region$guardSetBlockEntity(BlockEntity blockEntity, CallbackInfo ci) {
        if (!(this instanceof RegionGateProvider provider)) {
            return;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null) {
            return;
        }
        long chunkKey = ChunkPos.asLong(blockEntity.getBlockPos());
        if (gate.owns(chunkKey)) {
            return;
        }
        Level self = (Level) (Object) this;
        boolean sent = gate.post(BlockWrite.setEntity(chunkKey, self, blockEntity));
        // Chunk đích không nhận được tin thì để vanilla chạy, không nuốt mất thao tác.
        if (sent) {
            ci.cancel();
        }
    }

    @Inject(method = "removeBlockEntity", at = @At("HEAD"), cancellable = true)
    private void mt_region$guardRemoveBlockEntity(BlockPos pos, CallbackInfo ci) {
        if (!(this instanceof RegionGateProvider provider)) {
            return;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null) {
            return;
        }
        long chunkKey = ChunkPos.asLong(pos);
        if (gate.owns(chunkKey)) {
            gate.touchChunk(chunkKey);
            return;
        }
        Level self = (Level) (Object) this;
        boolean sent = gate.post(BlockWrite.removeEntity(chunkKey, self, pos));
        // Chunk đích không nhận được tin thì để vanilla chạy, không nuốt mất thao tác.
        if (sent) {
            ci.cancel();
        }
    }

    @Inject(method = "addBlockEntityTicker", at = @At("HEAD"), cancellable = true)
    private void mt_region$guardAddBlockEntityTicker(TickingBlockEntity ticker, CallbackInfo ci) {
        if (!(this instanceof RegionGateProvider provider)) {
            return;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null) {
            return;
        }
        long chunkKey = ChunkPos.asLong(ticker.getPos());
        if (gate.owns(chunkKey)) {
            // Nhiều worker cùng add vào pendingBlockEntityTickers (ArrayList) sẽ race: xếp vào LevelWriteBuffer,
            // Main áp ngay sau barrier (cùng cơ chế với blockEvent / LevelTicks, không trễ thêm một tick).
            Level selfLevel = (Level) (Object) this;
            if (RegionEngine.MULTI_THREAD_ENABLED
                    && LevelWriteBuffer.tryBuffer(() -> selfLevel.addBlockEntityTicker(ticker))) {
                ci.cancel();
            }
            return;
        }
        Level self = (Level) (Object) this;
        boolean sent = gate.post(BlockWrite.addTicker(chunkKey, self, ticker));
        // Chunk đích không nhận được tin thì để vanilla chạy, không nuốt mất thao tác.
        if (sent) {
            ci.cancel();
        }
    }
}
