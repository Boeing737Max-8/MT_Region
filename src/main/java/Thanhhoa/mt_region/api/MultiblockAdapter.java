package Thanhhoa.mt_region.api;

import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Mỗi mod một adapter, đăng ký qua MultiblockCore.register. */
public interface MultiblockAdapter {
    /** modId mà adapter này quản lý (null nếu adapter áp cho nhiều mod / chưa khai). */
    default String modId() {
        return null;
    }

    /** BE này thuộc cụm nào? null nếu adapter không quản. */
    Object groupOf(BlockEntity be);

    /** Chunk mà cụm đang chạm. Dùng để xếp job song song ở bước 2. */
    LongSet footprint(Object group);

    /** true nếu cụm đang hình thành, chưa rõ footprint. */
    boolean unstable(Object group);
}
