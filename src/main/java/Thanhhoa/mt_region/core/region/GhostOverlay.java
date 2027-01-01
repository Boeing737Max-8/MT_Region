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
    private Long2ObjectOpenHashMap<BlockState> oldStates;
    private volatile int count;

    public void recordIfAbsent(long packedBlockPos, BlockState oldState) {
        synchronized (this) {
            if (oldStates == null) {
                oldStates = new Long2ObjectOpenHashMap<>(4);
            }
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
            return oldStates == null ? null : oldStates.get(packedBlockPos);
        }
    }

    public void clear() {
        if (count == 0) {
            return;
        }
        synchronized (this) {
            if (oldStates != null) {
                oldStates.clear();
                if (oldStates.size() == 0) {
                    oldStates = null;
                }
            }
            count = 0;
        }
    }

    public int size() {
        return count;
    }
}
