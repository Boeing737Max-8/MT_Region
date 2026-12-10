package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.Handoff;
import Thanhhoa.mt_region.core.region.LevelWriteBuffer;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionEngine;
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
        LevelChunk chunk = self.getChunkAt(pos);
        if (chunk == null) {
            cir.setReturnValue(null);
            return;
        }
        long chunkKey = ChunkPos.asLong(pos);
        if (gate.owns(chunkKey)) {
            cir.setReturnValue(chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.IMMEDIATE));
        } else {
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
        if (gate.owns(chunkKey)) {
            // Chỉ worker mới cần ghost. Main ghi giữa hai barrier lúc không còn worker nào đọc song song, và ghost của
            // Main sẽ che mất thay đổi đó khỏi worker ở barrier kế tiếp.
            if (RegionEngine.MULTI_THREAD_ENABLED && gate.engine().isLive() && gate.engine().acting() != null) {
                Level selfLevel = (Level) (Object) this;
                if (!selfLevel.isOutsideBuildHeight(pos)) {
                    // Đọc thẳng chunk (không đi qua hook getBlockState nên không cần cờ ThreadLocal) để giữ trạng thái cũ cho ghost
                    BlockState oldState = selfLevel.getChunk(pos.getX() >> 4, pos.getZ() >> 4).getBlockState(pos);
                    gate.engine().recordGhost(chunkKey, pos.asLong(), oldState);
                }
            }
            gate.touchChunk(chunkKey);
            return;
        }
        if (RegionEngine.isRegionWorker()) {
            LOGGER.debug("[MT_Region] Write tripwire: worker ghi chéo setBlock tới chunk {}", chunkKey);
        }
        BlockPos immutablePos = pos.immutable();
        Level self = (Level) (Object) this;
        gate.post(chunkKey, new Handoff() {
            @Override
            public long chunkKey() {
                return chunkKey;
            }

            @Override
            public void run(Region owner) {
                self.setBlock(immutablePos, state, flags, recursionLeft);
            }
        });
        cir.setReturnValue(false);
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
        gate.post(chunkKey, new Handoff() {
            @Override
            public long chunkKey() {
                return chunkKey;
            }

            @Override
            public void run(Region owner) {
                self.setBlockEntity(blockEntity);
            }
        });
        ci.cancel();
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
        BlockPos immutablePos = pos.immutable();
        Level self = (Level) (Object) this;
        gate.post(chunkKey, new Handoff() {
            @Override
            public long chunkKey() {
                return chunkKey;
            }

            @Override
            public void run(Region owner) {
                self.removeBlockEntity(immutablePos);
            }
        });
        ci.cancel();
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
        gate.post(chunkKey, new Handoff() {
            @Override
            public long chunkKey() {
                return chunkKey;
            }

            @Override
            public void run(Region owner) {
                self.addBlockEntityTicker(ticker);
            }
        });
        ci.cancel();
    }
}
