package Thanhhoa.mt_region.core.region;

import Thanhhoa.mt_region.core.gate.Handoff;
import Thanhhoa.mt_region.core.link.EdgeLevel;

/**
 * Trạng thái vòng đời của một Region (dùng cho tripwire và kiểm soát đóng/mở).
 */
public enum RegionState {
    ACTIVE,
    CLOSING,
    DEAD
}
