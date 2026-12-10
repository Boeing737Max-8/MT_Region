package Thanhhoa.mt_region.core.gate;

import Thanhhoa.mt_region.manager.RegionManager;

/**
 * Cung cấp RegionGate và RegionManager gắn với mỗi Level instance.
 */
public interface RegionGateProvider {
    RegionGate mt_region$getGate();

    RegionManager mt_region$getManager();
}
