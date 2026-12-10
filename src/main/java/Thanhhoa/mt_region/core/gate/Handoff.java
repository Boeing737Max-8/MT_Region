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
}
