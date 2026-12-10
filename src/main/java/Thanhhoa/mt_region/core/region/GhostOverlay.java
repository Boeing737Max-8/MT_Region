package Thanhhoa.mt_region.core.region;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Ghost Overlay (tick N-1) cho chunk biên trong mô hình Halo exchange 1 tick.
 * Khi region chủ ghi vào block trong tick N, giá trị cũ trước lần ghi đầu tiên của tick được giữ ở đây
 * để các region khác đọc vượt biên thấy nhất quán trạng thái cuối tick N-1. Cuối tick thì clear().
 *
 * <p>Gần như mọi lần đọc và mọi lần clear (mỗi tick, mỗi region) rơi vào lúc overlay đang trống, nên {@code count}
 * (volatile) cho phép trả về ngay mà không giành khóa.
 */
public final class GhostOverlay {
    private final Long2ObjectOpenHashMap<BlockState> oldStates = new Long2ObjectOpenHashMap<>();
    private volatile int count;

    public void recordIfAbsent(long packedBlockPos, BlockState oldState) {
        synchronized (this) {
            if (!oldStates.containsKey(packedBlockPos)) {
                oldStates.put(packedBlockPos, oldState);
                count = oldStates.size();
            }
        }
    }

    public BlockState get(long packedBlockPos) {
        if (count == 0) {
            return null;
        }
        synchronized (this) {
            return oldStates.get(packedBlockPos);
        }
    }

    public void clear() {
        if (count == 0) {
            return;
        }
        synchronized (this) {
            oldStates.clear();
            count = 0;
        }
    }

    public int size() {
        return count;
    }
}
