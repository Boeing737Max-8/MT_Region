package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.util.ContainerTransferHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.DropperBlock;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Giao tiếp xuyên chunk cho DropperBlock trên worker (KHÔNG đẩy về Main, KHÔNG gộp chunk):
 * khi nhả vật phẩm trực tiếp vào Container ở chunk khác, gửi qua ContainerTransferHelper.
 */
@Mixin(DropperBlock.class)
public abstract class DropperCrossRegionMixin {

    @Inject(method = "dispenseFrom", at = @At("HEAD"), cancellable = true)
    private void mt_region$guardCrossChunkDispense(ServerLevel level, BlockState state, BlockPos pos, CallbackInfo ci) {
        if (!RegionEngine.isRegionWorker() || !(level instanceof RegionGateProvider provider)) {
            return;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null || !gate.engine().isLive()) {
            return;
        }
        Direction facing = state.getValue(DispenserBlock.FACING);
        BlockPos targetPos = pos.relative(facing);
        long targetChunk = ChunkPos.asLong(targetPos);
        if (gate.owns(targetChunk)) {
            return;
        }
        // Chỉ chặn khi bên kia biên là Container; nếu bắn ra không khí thì ServerLevelEntityMixin tự route entity.
        if (!(level.getBlockEntity(targetPos) instanceof Container)) {
            return;
        }
        if (!(level.getBlockEntity(pos) instanceof DispenserBlockEntity dispenser)) {
            return;
        }
        int slot = dispenser.getRandomSlot(level.random);
        if (slot < 0) {
            return;
        }
        ItemStack payload = dispenser.removeItem(slot, 1);
        if (payload.isEmpty()) {
            return;
        }
        dispenser.setChanged();
        ci.cancel();
        ContainerTransferHelper.sendContainerItem(
                gate, level, ChunkPos.asLong(pos), pos, dispenser,
                targetChunk, targetPos, facing.getOpposite(), payload,
                null, null
        );
    }
}
