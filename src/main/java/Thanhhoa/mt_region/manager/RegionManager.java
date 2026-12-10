package Thanhhoa.mt_region.manager;

import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.region.RegionDriver;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.core.region.RegionSplit;

import java.util.function.LongConsumer;

/**
 * Quản lý tập trung RegionEngine, RegionGate, RegionSplit và RegionDriver cho một Level.
 */
public final class RegionManager {
    private final RegionEngine engine;
    private final RegionGate gate;
    private final RegionSplit split;
    private volatile RegionDriver driver;

    public RegionManager() {
        this.engine = new RegionEngine();
        this.gate = new RegionGate(this.engine);
        this.split = new RegionSplit(this.engine);
    }

    public RegionEngine engine() {
        return engine;
    }

    public RegionGate gate() {
        return gate;
    }

    public RegionSplit split() {
        return split;
    }

    public RegionDriver driver() {
        return driver;
    }

    public RegionDriver getOrCreateDriver(LongConsumer dirtyRunner) {
        RegionDriver d = this.driver;
        if (d == null) {
            d = new RegionDriver(this.engine, this.split, dirtyRunner);
            this.driver = d;
        }
        return d;
    }
}
