package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.util.ContainerTransferHelper;
import Thanhhoa.mt_region.util.HopperWaitState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.Hopper;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Giao tiếp xuyên chunk cho HopperBlockEntity trên worker (KHÔNG đẩy về Main, KHÔNG gộp chunk):
 * - ejectItems chĩa sang chunk khác: gửi 1 item qua ContainerTransferHelper + trạng thái chờ reply.
 * - suckInItems dưới rương đôi vắt biên chunk: rút nửa cùng chunk trước, nửa khác chunk đi qua Handoff.
 */
@Mixin(HopperBlockEntity.class)
public abstract class HopperCrossRegionMixin implements HopperWaitState {
    @Unique
    private boolean mt_region$ejectWaiting;
    @Unique
    private boolean mt_region$suckWaiting;

    @Override
    public boolean mt_region$isEjectWaiting() {
        return mt_region$ejectWaiting;
    }

    @Override
    public void mt_region$setEjectWaiting(boolean waiting) {
        this.mt_region$ejectWaiting = waiting;
    }

    @Override
    public boolean mt_region$isSuckWaiting() {
        return mt_region$suckWaiting;
    }

    @Override
    public void mt_region$setSuckWaiting(boolean waiting) {
        this.mt_region$suckWaiting = waiting;
    }

    @Inject(method = "ejectItems", at = @At("HEAD"), cancellable = true)
    private static void mt_region$guardEjectItems(Level level, BlockPos pos, HopperBlockEntity hopper,
                                                   CallbackInfoReturnable<Boolean> cir) {
        if (level.isClientSide || !RegionEngine.isRegionWorker() || !(level instanceof RegionGateProvider provider)) {
            return;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null || !gate.engine().isLive()) {
            return;
        }
        Direction facing = hopper.getBlockState().getValue(HopperBlock.FACING);
        BlockPos targetPos = pos.relative(facing);
        long targetChunk = ChunkPos.asLong(targetPos);
        if (gate.owns(targetChunk)) {
            return;
        }
        cir.setReturnValue(false);
        HopperWaitState state = (HopperWaitState) hopper;
        if (state.mt_region$isEjectWaiting()) {
            return;
        }
        for (int slot = 0; slot < hopper.getContainerSize(); slot++) {
            ItemStack s = hopper.getItem(slot);
            if (!s.isEmpty()) {
                ItemStack payload = hopper.removeItem(slot, 1);
                if (!payload.isEmpty()) {
                    hopper.setChanged();
                    state.mt_region$setEjectWaiting(true);
                    ContainerTransferHelper.sendContainerItem(
                            gate, level, ChunkPos.asLong(pos), pos, hopper,
                            targetChunk, targetPos, facing.getOpposite(), payload,
                            () -> {
                                hopper.setCooldown(8);
                                hopper.setChanged();
                            },
                            () -> state.mt_region$setEjectWaiting(false)
                    );
                    return;
                }
            }
        }
    }

    @Inject(method = "suckInItems", at = @At("HEAD"), cancellable = true)
    private static void mt_region$guardSuckDoubleChest(Level level, Hopper hopper,
                                                        CallbackInfoReturnable<Boolean> cir) {
        if (level.isClientSide || !RegionEngine.isRegionWorker()
                || !(hopper instanceof HopperBlockEntity hbe)
                || !(level instanceof RegionGateProvider provider)) {
            return;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null || !gate.engine().isLive()) {
            return;
        }
        BlockPos abovePos = BlockPos.containing(hopper.getLevelX(), hopper.getLevelY() + 1.0, hopper.getLevelZ());
        BlockState aboveState = level.getBlockState(abovePos);
        if (!(aboveState.getBlock() instanceof ChestBlock)
                || !aboveState.hasProperty(ChestBlock.TYPE)
                || aboveState.getValue(ChestBlock.TYPE) == ChestType.SINGLE) {
            return;
        }
        BlockPos otherPos = abovePos.relative(ChestBlock.getConnectedDirection(aboveState));
        long otherChunk = ChunkPos.asLong(otherPos);
        if (gate.owns(otherChunk)) {
            return;
        }
        // Rương đôi vắt qua biên chunk: tự rút nửa trong chunk mình trước; nếu rỗng thì gửi Handoff sang nửa bên kia.
        cir.setReturnValue(false);
        if (level.getBlockEntity(abovePos) instanceof Container ownHalf) {
            for (int i = 0; i < ownHalf.getContainerSize(); i++) {
                ItemStack s = ownHalf.getItem(i);
                if (!s.isEmpty()) {
                    ItemStack taken = ownHalf.removeItem(i, 1);
                    if (!taken.isEmpty()) {
                        ItemStack rest = HopperBlockEntity.addItem(null, hbe, taken, null);
                        if (!rest.isEmpty()) {
                            HopperBlockEntity.addItem(null, ownHalf, rest, null);
                            return;
                        }
                        ownHalf.setChanged();
                        hbe.setChanged();
                        cir.setReturnValue(true);
                        return;
                    }
                }
            }
        }
        HopperWaitState state = (HopperWaitState) hbe;
        if (state.mt_region$isSuckWaiting()) {
            return;
        }
        state.mt_region$setSuckWaiting(true);
        ContainerTransferHelper.pullFromForeignHalfChest(
                gate, level, ChunkPos.asLong(hbe.getBlockPos()), hbe.getBlockPos(), hbe,
                otherChunk, otherPos, () -> state.mt_region$setSuckWaiting(false)
        );
    }
}
