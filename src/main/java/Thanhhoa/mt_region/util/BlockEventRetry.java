package Thanhhoa.mt_region.util;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

/**
 * Đẩy lại một block event (piston) ở tick sau. Nằm ngoài package mixin vì package mixin chỉ được chứa mixin.
 */
public final class BlockEventRetry implements Runnable {
    private final Level level;
    private final BlockPos pos;
    private final Block block;
    private final int id;
    private final int param;

    public BlockEventRetry(Level level, BlockPos pos, Block block, int id, int param) {
        this.level = level;
        this.pos = pos.immutable();
        this.block = block;
        this.id = id;
        this.param = param;
    }

    @Override
    public void run() {
        level.blockEvent(pos, block, id, param);
    }
}
