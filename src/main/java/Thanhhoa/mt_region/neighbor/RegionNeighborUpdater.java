package Thanhhoa.mt_region.neighbor;

import Thanhhoa.mt_region.core.gate.Handoff;

import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.core.gate.RegionGate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.redstone.CollectingNeighborUpdater;
import net.minecraft.world.level.redstone.NeighborUpdater;
import org.jetbrains.annotations.Nullable;

/**
 * Mục 6.1: Bộ định tuyến neighbor update theo region qua RegionGate.post với Handoff.
 * Khác chủ (hoặc chunk chưa ready) -> post sang chủ của target và đọc lại BlockState khi chạy.
 * Vượt MAX_HOPS (8) hoặc MAX_PENDING (200000) -> không bỏ task, ghi vào DirtySet.
 */
public final class RegionNeighborUpdater implements NeighborUpdater {
    public static final int MAX_HOPS = 8;
    public static final int MAX_PENDING = 200_000;

    private final Level level;
    private final RegionGate gate;
    private final NeighborUpdater fallback;
    /**
     * CollectingNeighborUpdater của vanilla giữ trạng thái chuỗi update (stack, addedThisLayer, count) nên KHÔNG thread-safe.
     * Main dùng bản vanilla (fallback); mỗi worker một bản riêng, an toàn vì một worker chạy tuần tự từng task
     * và chuỗi update lồng nhau luôn nằm trọn trong cùng một thread.
     */
    private final ThreadLocal<NeighborUpdater> workerUpdater = new ThreadLocal<>();

    public RegionNeighborUpdater(Level level, RegionGate gate, NeighborUpdater fallback) {
        this.level = level;
        this.gate = gate;
        this.fallback = fallback;
        gate.engine().setBorderRunner(this::runBorderRecord);
    }

    // ---- bản ghi chéo biên gọn: meta = kind (2 bit) | hướng (3 bit) | flags (12 bit) | recursionLeft (12 bit) ----
    private static final int META_NEIGHBOR = 0;
    private static final int META_SHAPE = 1;
    private static final Direction[] DIRECTIONS = Direction.values();

    private static boolean fitsShapeMeta(int flags, int recursionLeft) {
        return flags >= 0 && flags < 4096 && recursionLeft >= 0 && recursionLeft < 4096;
    }

    private static int packShape(Direction dir, int flags, int recursionLeft) {
        return META_SHAPE | (dir.ordinal() << 2) | (flags << 5) | (recursionLeft << 17);
    }

    /**
     * Chạy một bản ghi chéo biên trên worker của region chủ chunk đích (đầu stage).
     * Đọc lại BlockState nguồn lúc chạy, giống đường Handoff cũ.
     */
    public void runBorderRecord(long targetLong, long sourceLong, int meta) {
        BlockPos target = BlockPos.of(targetLong);
        BlockPos source = BlockPos.of(sourceLong);
        gate.touchChunk(ChunkPos.asLong(target));
        BlockState sourceState = level.getBlockState(source);
        if ((meta & 3) == META_SHAPE) {
            delegate().shapeUpdate(DIRECTIONS[(meta >>> 2) & 7], sourceState, target, source,
                    (meta >>> 5) & 0xFFF, (meta >>> 17) & 0xFFF);
        } else {
            delegate().neighborChanged(target, sourceState.getBlock(), source);
        }
    }

    private NeighborUpdater delegate() {
        if (!RegionEngine.isRegionWorker()) {
            return fallback;
        }
        NeighborUpdater u = workerUpdater.get();
        if (u == null) {
            u = (level instanceof ServerLevel sl)
                    ? new CollectingNeighborUpdater(level, sl.getServer().getMaxChainedNeighborUpdates())
                    : fallback;
            workerUpdater.set(u);
        }
        return u;
    }

    @Override
    public void shapeUpdate(Direction direction, BlockState neighborState, BlockPos pos, BlockPos neighborPos, int flags, int recursionLeft) {
        long targetChunk = ChunkPos.asLong(pos);
        if (gate.owns(targetChunk)) {
            gate.touchChunk(targetChunk);
            delegate().shapeUpdate(direction, neighborState, pos, neighborPos, flags, recursionLeft);
            return;
        }
        routeShapeUpdate(pos.immutable(), neighborPos.immutable(), direction, flags, recursionLeft, 0);
    }

    @Override
    public void neighborChanged(BlockPos pos, Block neighborBlock, BlockPos neighborPos) {
        long targetChunk = ChunkPos.asLong(pos);
        if (gate.owns(targetChunk)) {
            gate.touchChunk(targetChunk);
            delegate().neighborChanged(pos, neighborBlock, neighborPos);
            return;
        }
        routeNeighborChanged(pos.immutable(), neighborPos.immutable(), 0);
    }

    @Override
    public void neighborChanged(BlockState state, BlockPos pos, Block neighborBlock, BlockPos neighborPos, boolean movedByPiston) {
        long targetChunk = ChunkPos.asLong(pos);
        if (gate.owns(targetChunk)) {
            gate.touchChunk(targetChunk);
            delegate().neighborChanged(state, pos, neighborBlock, neighborPos, movedByPiston);
            return;
        }
        routeNeighborChanged(pos.immutable(), neighborPos.immutable(), 0);
    }

    @Override
    public void updateNeighborsAtExceptFromFacing(BlockPos pos, Block sourceBlock, @Nullable Direction except) {
        // Bung thành 6 hướng để mỗi hướng route theo chủ riêng (Mục 6.1)
        for (Direction dir : UPDATE_ORDER) {
            if (dir != except) {
                BlockPos target = pos.relative(dir);
                neighborChanged(target, sourceBlock, pos);
            }
        }
    }

    private void routeNeighborChanged(BlockPos target, BlockPos source, int hop) {
        if (hop >= MAX_HOPS || gate.engine().pendingNeighbor.get() >= MAX_PENDING) {
            gate.markDirty(target.asLong());
            return;
        }
        gate.engine().pendingNeighbor.incrementAndGet();
        // Đường chính: bảng đệm gọn, tráo ở barrier, không đếm gợi ý gộp
        if (gate.engine().enqueueBorder(target.asLong(), source.asLong(), META_NEIGHBOR)) {
            return;
        }
        long targetChunk = ChunkPos.asLong(target);
        long sourceChunk = ChunkPos.asLong(source);
        boolean sent = gate.postWithHint(sourceChunk, targetChunk, new Handoff() {
            @Override
            public long chunkKey() {
                return targetChunk;
            }

            @Override
            public void run(Region owner) {
                gate.engine().pendingNeighbor.decrementAndGet();
                BlockState sourceState = level.getBlockState(source);
                delegate().neighborChanged(target, sourceState.getBlock(), source);
            }
        });
        if (!sent) {
            gate.engine().pendingNeighbor.decrementAndGet();
        }
    }

    private void routeShapeUpdate(BlockPos target, BlockPos source, Direction dir, int flags, int recursionLeft, int hop) {
        if (hop >= MAX_HOPS || gate.engine().pendingNeighbor.get() >= MAX_PENDING) {
            gate.markDirty(target.asLong());
            return;
        }
        gate.engine().pendingNeighbor.incrementAndGet();
        if (fitsShapeMeta(flags, recursionLeft)
                && gate.engine().enqueueBorder(target.asLong(), source.asLong(), packShape(dir, flags, recursionLeft))) {
            return;
        }
        long targetChunk = ChunkPos.asLong(target);
        long sourceChunk = ChunkPos.asLong(source);
        boolean sent = gate.postWithHint(sourceChunk, targetChunk, new Handoff() {
            @Override
            public long chunkKey() {
                return targetChunk;
            }

            @Override
            public void run(Region owner) {
                gate.engine().pendingNeighbor.decrementAndGet();
                BlockState neighborState = level.getBlockState(source);
                delegate().shapeUpdate(dir, neighborState, target, source, flags, recursionLeft);
            }
        });
        if (!sent) {
            gate.engine().pendingNeighbor.decrementAndGet();
        }
    }
}
