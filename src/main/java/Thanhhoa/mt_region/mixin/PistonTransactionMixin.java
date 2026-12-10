package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.region.LevelWriteBuffer;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.util.BlockEventRetry;
import Thanhhoa.mt_region.util.ChunkKeyUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mục 6.4: bọc PistonBaseBlock.triggerEvent theo RegionGate.atomic.
 * Footprint = hộp bao của piston, đầu piston, các block bị đẩy (kèm ô đích) và bị phá, mở rộng 2 block.
 */
@Mixin(PistonBaseBlock.class)
public abstract class PistonTransactionMixin {
    private static final int FOOTPRINT_EXPAND_BLOCKS = 2;

    @Inject(method = "triggerEvent", at = @At("HEAD"), cancellable = true)
    private void mt_region$guardTriggerEvent(BlockState state, Level level, BlockPos pos, int id, int param, CallbackInfoReturnable<Boolean> cir) {
        if (level.isClientSide || !(level instanceof RegionGateProvider provider)) {
            return;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null) {
            return;
        }
        // runBlockEvents() chạy trên Server thread giữa 2 barrier (không có worker nào chạy song song):
        // có toàn quyền ghi xuyên biên chunk mà không cần gộp region hay atomic (vốn bị REFUSE khi MAX_NEAR_CHUNKS=1).
        if (!RegionEngine.isRegionWorker() && gate.engine().acting() == null) {
            return;
        }

        Direction dir = state.getValue(PistonBaseBlock.FACING);
        boolean extending = (id == 0);
        PistonStructureResolver resolver = new PistonStructureResolver(level, pos, dir, extending);

        ChunkKeyUtil.Box box = new ChunkKeyUtil.Box();
        box.include(pos);
        box.include(pos.relative(dir));
        if (resolver.resolve()) {
            for (BlockPos p : resolver.getToPush()) {
                box.include(p);
                box.include(p.relative(dir));
            }
            for (BlockPos p : resolver.getToDestroy()) {
                box.include(p);
            }
        }

        RegionGate.AtomicStatus status = gate.atomic(pos.asLong(), box.chunks(FOOTPRINT_EXPAND_BLOCKS));
        if (status == RegionGate.AtomicStatus.RUN) {
            return;
        }
        if (status == RegionGate.AtomicStatus.RETRY_LATER) {
            // Không gọi level.blockEvent ngay: vanilla xử lý hàng đợi bằng vòng while nên sự kiện chạy lại trong
            // CÙNG tick, 40 lần thử cạn trước khi driver kịp gộp region. Hoãn sang tick sau qua driver.
            gate.defer(1, new BlockEventRetry(level, pos, state.getBlock(), id, param));
        } else if (status == RegionGate.AtomicStatus.REFUSE) {
            // Khi MAX_NEAR_CHUNKS=1 hoặc qua biên cross-link, chuyển về Main chạy sau barrier thay vì bỏ piston.
            BlockPos immutablePos = pos.immutable();
            if (!LevelWriteBuffer.tryBuffer(() -> level.blockEvent(immutablePos, state.getBlock(), id, param))) {
                gate.defer(1, new BlockEventRetry(level, immutablePos, state.getBlock(), id, param));
            }
        }
        cir.setReturnValue(false);
    }
}
