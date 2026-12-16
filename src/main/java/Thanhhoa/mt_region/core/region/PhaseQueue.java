package Thanhhoa.mt_region.core.region;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Region có việc trong từng pha tick (chỉ Main thêm/xóa). Tách nguyên logic từ RegionEngine. */
final class PhaseQueue {
    private final List<Set<Region>> pending;

    PhaseQueue(int phaseCount) {
        List<Set<Region>> sets = new ArrayList<>(phaseCount);
        for (int i = 0; i < phaseCount; i++) {
            sets.add(ConcurrentHashMap.<Region>newKeySet());
        }
        this.pending = List.copyOf(sets);
    }

    void mark(int phase, Region r) {
        // Chỉ Main gọi (qua claim) và chỉ Main lấy (take): bit trong Region là đủ, khỏi băm vào tập concurrent
        // cho từng entity / block entity / chunk mỗi tick.
        int bit = 1 << phase;
        if ((r.phaseMask & bit) != 0) {
            return;
        }
        r.phaseMask |= bit;
        pending.get(phase).add(r);
    }

    void take(int phase, List<Region> out) {
        out.clear();
        Set<Region> set = pending.get(phase);
        if (set.isEmpty()) {
            return;
        }
        out.addAll(set);
        set.clear();
        int clear = ~(1 << phase);
        for (int i = 0; i < out.size(); i++) {
            out.get(i).phaseMask &= clear;
        }
    }

    void clear() {
        for (Set<Region> set : pending) {
            set.clear();
        }
    }
}
