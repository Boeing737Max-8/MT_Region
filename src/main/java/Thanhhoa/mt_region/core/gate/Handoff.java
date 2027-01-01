package Thanhhoa.mt_region.core.gate;

import Thanhhoa.mt_region.core.link.EdgeLevel;
import Thanhhoa.mt_region.core.link.LinkKind;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionEngine;

/**
 * Task gửi qua biên region. Luôn địa chỉ hóa theo chunkKey (long), không theo id hay object Region.
 */
public interface Handoff {
    long chunkKey();

    void run(Region owner);

    /** true nếu tin nhắn được phép đánh thức region đích ngay trong cùng stage (chỉ dùng cho đọc/trả lời). */
    default boolean inStage() {
        return false;
    }

    /** Số hop hiện tại của chuỗi tin nhắn trong stage. */
    default int hop() {
        return 0;
    }
}
