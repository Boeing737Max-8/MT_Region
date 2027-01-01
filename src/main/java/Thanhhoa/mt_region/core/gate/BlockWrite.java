package Thanhhoa.mt_region.core.gate;

import Thanhhoa.mt_region.core.region.Region;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Loại message duy nhất cho thao tác ghi block xuyên biên: chạy trên region chủ chunk đích. */
public record BlockWrite(long chunkKey, Runnable write) implements Handoff {

    @Override
    public void run(Region owner) {
        write.run();
    }

    public static BlockWrite set(long chunkKey, Level level, BlockPos pos, BlockState state, int flags, int recursionLeft) {
        BlockPos p = pos.immutable();
        return new BlockWrite(chunkKey, () -> level.setBlock(p, state, flags, recursionLeft));
    }

    public static BlockWrite setEntity(long chunkKey, Level level, BlockEntity blockEntity) {
        return new BlockWrite(chunkKey, () -> level.setBlockEntity(blockEntity));
    }

    public static BlockWrite removeEntity(long chunkKey, Level level, BlockPos pos) {
        BlockPos p = pos.immutable();
        return new BlockWrite(chunkKey, () -> level.removeBlockEntity(p));
    }

    public static BlockWrite addTicker(long chunkKey, Level level, TickingBlockEntity ticker) {
        return new BlockWrite(chunkKey, () -> level.addBlockEntityTicker(ticker));
    }
}
