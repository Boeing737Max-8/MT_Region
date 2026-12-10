package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.LevelWriteBuffer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ServerLevel.blockEvents là một ObjectLinkedOpenHashSet duy nhất của cả level, không thread-safe.
 * Worker không được add thẳng: xếp vào buffer của region, Main áp sau barrier (LevelWriteBuffer.flush).
 */
@Mixin(ServerLevel.class)
public abstract class BlockEventGuardMixin {

    @Inject(method = "blockEvent", at = @At("HEAD"), cancellable = true)
    private void mt_region$bufferBlockEvent(BlockPos pos, Block block, int eventId, int eventParam, CallbackInfo ci) {
        BlockPos immutable = pos.immutable();
        ServerLevel self = (ServerLevel) (Object) this;
        if (LevelWriteBuffer.tryBuffer(() -> self.blockEvent(immutable, block, eventId, eventParam))) {
            ci.cancel();
        }
    }
}
