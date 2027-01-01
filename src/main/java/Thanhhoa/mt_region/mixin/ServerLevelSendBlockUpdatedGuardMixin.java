package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.LevelWriteBuffer;
import Thanhhoa.mt_region.core.region.RegionEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@link ServerLevel#sendBlockUpdated} sửa {@code isUpdatingNavigations} và duyệt {@code navigatingMobs} toàn level,
 * không thread-safe (gây {@code IllegalStateException: recursive call to sendBlockUpdated} khi nhiều worker cùng
 * gọi {@code setBlock}). Khi gọi trên worker, đẩy qua {@link LevelWriteBuffer} để Main chạy ngay sau barrier.
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelSendBlockUpdatedGuardMixin {

    @Inject(method = "sendBlockUpdated", at = @At("HEAD"), cancellable = true)
    private void mt_region$bufferSendBlockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags, CallbackInfo ci) {
        if (!RegionEngine.isRegionWorker()) {
            return;
        }
        BlockPos immutablePos = pos.immutable();
        ServerLevel self = (ServerLevel) (Object) this;
        if (LevelWriteBuffer.tryBuffer(() -> self.sendBlockUpdated(immutablePos, oldState, newState, flags))) {
            ci.cancel();
        }
    }
}
