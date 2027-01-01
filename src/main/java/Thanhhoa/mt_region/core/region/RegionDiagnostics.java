package Thanhhoa.mt_region.core.region;

import Thanhhoa.mt_region.core.link.EdgeSet;
import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Kiểm tra bất biến (spec 4.7) tại một thời điểm tĩnh: gọi trên Main, ngay sau driver.tick().
 * Trả danh sách vi phạm (rỗng = tốt).
 */
public final class RegionDiagnostics {
    private RegionDiagnostics() {}

    public static List<String> verify(RegionEngine e) {
        List<String> v = new ArrayList<>();
        Map<Region, Integer> incoming = new IdentityHashMap<>();
        boolean quiescent = e.active.isEmpty();

        for (Region r : e.table.values()) {
            if (r.state != RegionState.ACTIVE) {
                v.add("I3: TABLE chứa region " + r.id + " state=" + r.state);
            }
            if (r.forward != null) {
                v.add("region " + r.id + " ACTIVE nhưng có forward -> " + r.forward.id);
            }
            if (r.closed) {
                v.add("region " + r.id + " closed nhưng còn trong TABLE");
            }
            if (r.gate.get() < 0) {
                v.add("I10: region " + r.id + " gate=-1 nhưng còn trong TABLE");
            }
            Region p = r.pendingForward.get();
            if (p == Region.RETIRING) {
                v.add("I10: region " + r.id + " còn sentinel RETIRING khi đã yên");
            } else if (p != null) {
                if (p.id >= r.id) {
                    v.add("I11: region " + r.id + " pendingForward -> id " + p.id + " không nhỏ hơn");
                }
                incoming.merge(p, 1, Integer::sum);
            }
            if (r.chunks.size() > RegionEngine.MAX_NEAR_CHUNKS || r.committed > RegionEngine.MAX_NEAR_CHUNKS) {
                v.add("trần: region " + r.id + " chunks=" + r.chunks.size() + " committed=" + r.committed);
            }
            if (quiescent && r.committed != r.chunks.size()) {
                v.add("region " + r.id + " committed=" + r.committed + " khác chunks=" + r.chunks.size() + " khi đã yên");
            }

            // Cạnh: I6 (lẻ không cạnh), I7 (hai đầu cùng region), I8 (mỗi chunk của region nhiều chunk có cạnh).
            Long2IntOpenHashMap degree = new Long2IntOpenHashMap();
            for (EdgeSet.Edge ed : r.edges.all()) {
                if (!r.chunks.contains(ed.chunkA) || !r.chunks.contains(ed.chunkB)) {
                    v.add("I7: region " + r.id + " có cạnh " + ed.chunkA + "-" + ed.chunkB + " lệch khỏi chunks");
                }
                degree.addTo(ed.chunkA, 1);
                degree.addTo(ed.chunkB, 1);
            }
            if (r.chunks.size() == 1 && r.edges.size() > 0) {
                v.add("I6: region lẻ " + r.id + " có " + r.edges.size() + " cạnh");
            }
            if (quiescent && r.chunks.size() > 1 && !r.splitCheck) {
                for (long ck : r.chunks) {
                    if (degree.get(ck) == 0) {
                        v.add("I8: region " + r.id + " chunk " + ck + " không có cạnh nào mà chưa được đánh dấu tách");
                        break;
                    }
                }
            }
            if (r.chunks.size() > 0) {
                for (long ck : r.chunks) {
                    ChunkIndex.ChunkEntry entry = e.chunkIndex.getEntry(ck);
                    if (entry == null) {
                        v.add("region " + r.id + " giữ chunk " + ck + " không có entry");
                    } else if (entry.state.region.resolve() != r) {
                        v.add("I1: chunk " + ck + " trong chunks của region " + r.id
                                + " nhưng entry trỏ region " + entry.state.region.resolve().id);
                    }
                }
            }
            // I12: mỗi entity theo dõi trong region phải trỏ về chunk thuộc chính region đó.
            if (!r.entityChunks.isEmpty()) {
                for (Int2LongMap.Entry ent : r.entityChunks.int2LongEntrySet()) {
                    long eck = ent.getLongValue();
                    if (!r.chunks.contains(eck)) {
                        v.add("I12: region " + r.id + " giữ entity " + ent.getIntKey()
                                + " ở chunk " + eck + " không thuộc region");
                        break;
                    }
                }
            }
            // I13: bridgeChunks chỉ tồn tại khi crossLinked và mọi chunk biên phải còn đăng ký trong chunkIndex.
            if (!r.crossLinked && !r.bridgeChunks.isEmpty()) {
                v.add("I13: region " + r.id + " crossLinked=false nhưng còn bridgeChunks=" + r.bridgeChunks.size());
            } else if (r.crossLinked) {
                for (long bck : r.bridgeChunks.toLongArray()) {
                    if (e.chunkIndex.getEntry(bck) == null) {
                        v.add("I13: region " + r.id + " bridgeChunk " + bck + " không còn trong chunkIndex");
                        break;
                    }
                }
            }
        }

        // I10: gate == số yêu cầu gộp đang chờ vào region.
        for (Region r : e.table.values()) {
            int expect = incoming.getOrDefault(r, 0);
            int gate = r.gate.get();
            if (gate != expect) {
                v.add("I10: region " + r.id + " gate=" + gate + " nhưng có " + expect + " yêu cầu chờ");
            }
        }

        int[] unready = {0};
        for (Map.Entry<Long, ChunkIndex.ChunkEntry> en : e.chunkIndex.entries().entrySet()) {
            long ck = en.getKey();
            ChunkIndex.State s = en.getValue().state;
            Region root = s.region.resolve();
            if (root.state != RegionState.ACTIVE) {
                v.add("I3: chunk " + ck + " resolve ra region " + root.id + " state=" + root.state);
            }
            if (!s.ready) {
                unready[0]++;
            } else if (!root.chunks.contains(ck)) {
                v.add("I1: chunk " + ck + " ready nhưng không nằm trong chunks của region " + root.id);
            }
        }
        if (quiescent && unready[0] > 0) {
            v.add("I1: " + unready[0] + " chunk chưa ready nhưng không còn việc chờ (kẹt)");
        }
        return v;
    }
}
