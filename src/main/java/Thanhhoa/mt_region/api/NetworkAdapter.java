package Thanhhoa.mt_region.api;

import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Giao diện tổng quát cho mạng ống dẫn / dây dẫn đa chunk (Mekanism, Pipez, Thermal, EnderIO...).
 *
 * <p>Mọi mạng đăng ký qua {@code MultiblockCore.register(NetworkAdapter)} sẽ dùng chung
 * <b>1 barrier duy nhất</b> sau {@code STAGE_POST}:
 * <ul>
 *   <li>Các mạng không đụng footprint (đã nới {@link #haloChunks()}) chạy song song trên {@code RegionScheduler}.</li>
 *   <li>Các mạng giao nhau (ví dụ điện + nước + khí cùng nối vào 1 máy) tự gộp thành 1 job chạy nối đuôi
 *       trên cùng 1 worker — không thêm barrier phụ, không cần khóa capability của mod.</li>
 *   <li>Nếu chỉ có &lt; 2 cụm độc lập, chạy thẳng trên Main (0 chi phí barrier).</li>
 *   <li>Mạng {@link #unstable(Object)} (đang tạo/tách/cập nhật) luôn chạy an toàn trên Main.</li>
 * </ul>
 */
public interface NetworkAdapter {
    /** modId mà adapter mạng này quản lý (null nếu áp cho nhiều mod / chưa khai). */
    default String modId() {
        return null;
    }

    /** Trả về object mạng mà BlockEntity này thuộc về (dùng làm khóa gom nhóm); {@code null} nếu không quản lý. */
    Object networkOf(BlockEntity be);

    /** Tập chunkKey chứa các node/ống của mạng. */
    LongSet footprint(Object network);

    /** {@code true} nếu mạng đang hình thành, tách/gộp hoặc chưa rõ footprint -> ép chạy trên Main. */
    boolean unstable(Object network);

    /** Số chunk nới thêm quanh footprint để bao gồm máy móc kề ống (mặc định 1). */
    default int haloChunks() {
        return 1;
    }
}
