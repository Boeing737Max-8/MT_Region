package Thanhhoa.mt_region.test;

import Thanhhoa.mt_region.core.gate.Handoff;
import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.link.EdgeLevel;
import Thanhhoa.mt_region.core.link.EdgeSet;
import Thanhhoa.mt_region.core.link.LinkKind;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionDiagnostics;
import Thanhhoa.mt_region.core.region.RegionDriver;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.core.region.RegionSplit;
import Thanhhoa.mt_region.core.region.RegionState;
import net.minecraft.world.level.ChunkPos;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Test cho 3 hành vi mới ở cả 2 chế độ Main-thread (MULTI_THREAD_ENABLED=false)
 * và Multi-thread/Halo (MULTI_THREAD_ENABLED=true):
 * 1. Vượt trần cap -> BRIDGE_LINKED, giữ 2 region, gắn cờ crossLinked + bridgeChunks.
 * 2. Giao tiếp qua biên cross-link đi qua inbox (trễ 1 tick).
 * 3. RegionSplit.splitIntoTwoRegions rã 1 region thành 2 region con đều có crossLinked.
 */
public final class RegionCrossLinkTest {
    public static void main(String[] args) {
        try {
            runAll(false);
            runAll(true);
            System.out.println("[PASS] All RegionCrossLinkTest cases passed (Main-thread & Multi-thread).");
        } finally {
            RegionEngine.MULTI_THREAD_ENABLED = false;
        }
    }

    private static void runAll(boolean multiThread) {
        RegionEngine.MULTI_THREAD_ENABLED = multiThread;
        String mode = multiThread ? "MULTI_THREAD" : "MAIN_THREAD";
        System.out.println("=== Running suite in " + mode + " mode ===");

        testCapTriggersBridgeLinkedAndInbox(mode);
        testSplitIntoTwoRegions(mode);
        testIdleClearsCrossLink(mode);
        testReleaseNoBlocked(mode);
    }

    private static void testCapTriggersBridgeLinkedAndInbox(String mode) {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        RegionGate gate = new RegionGate(engine);

        long tick = 1L;
        driver.tick(tick++);

        // Tạo region A và B sao cho mỗi bên <= MAX_NEAR_CHUNKS nhưng tổng > MAX_NEAR_CHUNKS
        int sizeA = RegionEngine.MAX_NEAR_CHUNKS - 48;
        int sizeB = 100;
        long anchorA = ChunkPos.asLong(0, 0);
        engine.registerChunk(anchorA);
        for (int i = 1; i < sizeA; i++) {
            long ck = ChunkPos.asLong(i, 0);
            engine.registerChunk(ck);
            RegionEngine.LinkResult lr = engine.requestLink(anchorA, ck, EdgeLevel.NEAR);
            check(lr == RegionEngine.LinkResult.MERGING || lr == RegionEngine.LinkResult.SAME_REGION,
                    mode + ": expected MERGING building A, got " + lr);
        }

        long anchorB = ChunkPos.asLong(0, 100);
        engine.registerChunk(anchorB);
        for (int i = 1; i < sizeB; i++) {
            long ck = ChunkPos.asLong(i, 100);
            engine.registerChunk(ck);
            RegionEngine.LinkResult lr = engine.requestLink(anchorB, ck, EdgeLevel.NEAR);
            check(lr == RegionEngine.LinkResult.MERGING || lr == RegionEngine.LinkResult.SAME_REGION,
                    mode + ": expected MERGING building B, got " + lr);
        }

        // Chạy driver để hoàn tất gộp nội bộ A và B
        for (int t = 0; t < 4; t++) {
            driver.tick(tick++);
        }

        Region regA = engine.chunkIndex.regionOf(anchorA);
        Region regB = engine.chunkIndex.regionOf(anchorB);
        check(regA != null && regB != null && regA != regB, mode + ": A and B must be separate");
        check(regA.chunks.size() == sizeA, mode + ": A size=" + regA.chunks.size());
        check(regB.chunks.size() == sizeB, mode + ": B size=" + regB.chunks.size());

        // Liên kết thêm khi tổng > cap -> phải ra BRIDGE_LINKED
        long edgeA = ChunkPos.asLong(sizeA - 1, 0);
        long edgeB = ChunkPos.asLong(sizeB - 1, 100);
        RegionEngine.LinkResult capRes = engine.requestLink(edgeA, edgeB, EdgeLevel.NEAR);
        check(capRes == RegionEngine.LinkResult.BRIDGE_LINKED, mode + ": expected BRIDGE_LINKED, got " + capRes);
        check(regA.crossLinked && regB.crossLinked, mode + ": both regions must be crossLinked");
        check(regA.bridgeChunks.contains(edgeA) && regA.bridgeChunks.contains(edgeB), mode + ": regA bridgeChunks missing");
        check(regB.bridgeChunks.contains(edgeA) && regB.bridgeChunks.contains(edgeB), mode + ": regB bridgeChunks missing");

        // declareLink FAR vượt cap -> OK_SOFT
        RegionGate.DeclareStatus ds = gate.declareLink(edgeA, edgeB, LinkKind.SAME_REGION);
        check(ds == RegionGate.DeclareStatus.OK_SOFT, mode + ": expected OK_SOFT, got " + ds);

        // atomic vượt biên cross-link không được gộp vượt cap -> REFUSE
        RegionGate.AtomicStatus as = gate.atomic(12345L, new long[]{edgeA, edgeB});
        check(as == RegionGate.AtomicStatus.REFUSE, mode + ": expected REFUSE on cross-linked atomic, got " + as);

        // Giao tiếp qua biên phải đi qua inbox (mustPost == true) và chấp nhận trễ 1 tick
        check(gate.mustPost(edgeA, edgeB), mode + ": mustPost must be true across cross-linked regions");
        AtomicBoolean ran = new AtomicBoolean(false);
        AtomicReference<Region> ownerRef = new AtomicReference<>();
        boolean sent = gate.post(new Handoff() {
            @Override
            public long chunkKey() {
                return edgeB;
            }

            @Override
            public void run(Region owner) {
                ran.set(true);
                ownerRef.set(owner);
            }
        });
        check(sent, mode + ": post must succeed");
        check(!ran.get(), mode + ": cross-link handoff must wait in inbox (1-tick latency)");

        driver.tick(tick++);
        check(ran.get(), mode + ": cross-link handoff must execute on next tick");
        check(ownerRef.get() == regB, mode + ": handoff must run in regB");

        assertNoViolations(engine, mode + " (cap)");
        System.out.println("  [OK] " + mode + " cap -> BRIDGE_LINKED + inbox latency");
    }

    private static void testSplitIntoTwoRegions(String mode) {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        RegionGate gate = new RegionGate(engine);

        long tick = 1L;
        driver.tick(tick++);

        long[] cks = new long[]{
                ChunkPos.asLong(0, 0),
                ChunkPos.asLong(1, 0),
                ChunkPos.asLong(2, 0),
                ChunkPos.asLong(3, 0)
        };
        for (long ck : cks) {
            engine.registerChunk(ck);
        }
        for (int i = 0; i < cks.length - 1; i++) {
            engine.requestLink(cks[i], cks[i + 1], EdgeLevel.NEAR);
        }
        for (int t = 0; t < 4; t++) {
            driver.tick(tick++);
        }

        Region merged = engine.chunkIndex.regionOf(cks[0]);
        check(merged != null && merged.chunks.size() == 4, mode + ": expected 4-chunk merged region");

        // Qua tuổi tối thiểu MIN_REGION_AGE_TICKS nhưng vẫn còn hoạt động (không bị idle expire)
        long splitTick = merged.createdTick + RegionSplit.MIN_REGION_AGE_TICKS + 1;
        merged.lastUpdateTick = splitTick - 1;
        driver.tick(splitTick);

        boolean ok = split.splitIntoTwoRegions(merged, splitTick);
        check(ok, mode + ": splitIntoTwoRegions must succeed");
        check(merged.state == RegionState.DEAD, mode + ": old region must be DEAD");

        Region r0 = engine.chunkIndex.regionOf(cks[0]);
        Region r3 = engine.chunkIndex.regionOf(cks[3]);
        check(r0 != null && r3 != null && r0 != r3, mode + ": must split into 2 distinct regions");
        check(r0.chunks.size() == 2 && r3.chunks.size() == 2, mode + ": each child must have 2 chunks");
        check(r0.crossLinked && r3.crossLinked, mode + ": both split regions must be crossLinked");
        check(!r0.bridgeChunks.isEmpty() && !r3.bridgeChunks.isEmpty(), mode + ": bridgeChunks must be populated");
        check(gate.mustPost(cks[1], cks[2]), mode + ": mustPost between split halves must be true");

        // Cho driver chạy 1 tick sau khi tách: 2 region con vẫn phải giữ nguyên (không bị hết hạn nhầm ngay tick sau)
        driver.tick(splitTick + 1);
        check(r0.chunks.size() == 2 && r3.chunks.size() == 2, mode + ": children must keep 2 chunks after next tick");
        check(r0.crossLinked && r3.crossLinked, mode + ": children must stay crossLinked right after split");
        check(r0.edges.size() == 1 && r3.edges.size() == 1, mode + ": internal edges must remain intact");
        assertNoViolations(engine, mode + " (splitIntoTwoRegions)");
        System.out.println("  [OK] " + mode + " splitIntoTwoRegions");
    }

    private static void testIdleClearsCrossLink(String mode) {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});

        long tick = 1L;
        driver.tick(tick++);

        long a = ChunkPos.asLong(10, 10);
        long b = ChunkPos.asLong(11, 10);
        engine.registerChunk(a);
        engine.registerChunk(b);
        Region ra = engine.chunkIndex.regionOf(a);
        ra.crossLinked = true;
        ra.bridgeChunks.add(a);
        ra.lastUpdateTick = tick;
        engine.watch.add(ra);

        long idleTick = tick + EdgeSet.NEAR_IDLE_TICKS + 1;
        split.endOfTick(ra, idleTick);
        check(!ra.crossLinked, mode + ": crossLinked must clear after idle");
        check(ra.bridgeChunks.isEmpty(), mode + ": bridgeChunks must clear after idle");
        assertNoViolations(engine, mode + " (idle cleanup)");
        System.out.println("  [OK] " + mode + " idle cleanup");
    }

    private static void testReleaseNoBlocked(String mode) {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        RegionGate gate = new RegionGate(engine);

        long tick = 1L;
        driver.tick(tick++);

        long c0 = ChunkPos.asLong(20, 20);
        long c1 = ChunkPos.asLong(21, 20);
        engine.registerChunk(c0);
        engine.registerChunk(c1);
        check(engine.requestLink(c0, c1, EdgeLevel.NEAR) == RegionEngine.LinkResult.MERGING,
                mode + ": initial merge must return MERGING");
        driver.tick(tick++);

        Region merged = engine.chunkIndex.regionOf(c0);
        check(merged != null && merged.chunks.size() == 2, mode + ": must merge into 1 region");

        // Cho qua cả MIN_REGION_AGE_TICKS và NEAR_IDLE_TICKS để nhả cạnh và tách
        long expireTick = merged.createdTick + Math.max(RegionSplit.MIN_REGION_AGE_TICKS, EdgeSet.NEAR_IDLE_TICKS) + 10;
        driver.tick(expireTick);

        Region after0 = engine.chunkIndex.regionOf(c0);
        Region after1 = engine.chunkIndex.regionOf(c1);
        check(after0 != null && after1 != null && after0 != after1, mode + ": must split back into 2 solo regions after release");
        check(engine.metrics.edgesExpired.sum() > 0, mode + ": edge must have expired");
        check(engine.metrics.blocked.sum() == 0, mode + ": blocked must remain 0 after release");

        // Liên kết lại ngay lập tức sau khi nhả: không được BLOCKED
        RegionEngine.LinkResult relink = engine.requestLink(c0, c1, EdgeLevel.NEAR);
        check(relink != RegionEngine.LinkResult.BLOCKED, mode + ": re-link after release must NOT be BLOCKED");
        check(relink == RegionEngine.LinkResult.MERGING, mode + ": expected MERGING on re-link, got " + relink);
        check(engine.metrics.blocked.sum() == 0, mode + ": blocked metric must stay 0");

        driver.tick(expireTick + 1);
        check(engine.chunkIndex.regionOf(c0) == engine.chunkIndex.regionOf(c1), mode + ": must re-merge cleanly");

        // Kiểm tra thêm atomic không bị BLOCKED nếu nhả rồi gọi atomic ngay
        Region merged2 = engine.chunkIndex.regionOf(c0);
        long expireTick2 = merged2.createdTick + Math.max(RegionSplit.MIN_REGION_AGE_TICKS, EdgeSet.NEAR_IDLE_TICKS) + 10;
        driver.tick(expireTick2);
        RegionGate.AtomicStatus atomicRes = gate.atomic(999L, new long[]{c0, c1});
        if (!RegionEngine.MULTI_THREAD_ENABLED) {
            check(atomicRes == RegionGate.AtomicStatus.RUN, mode + ": atomic after release must RUN synchronously on Main, got " + atomicRes);
        } else {
            check(atomicRes != RegionGate.AtomicStatus.REFUSE, mode + ": atomic after release must not REFUSE, got " + atomicRes);
            driver.tick(expireTick2 + 1);
        }
        check(engine.metrics.blocked.sum() == 0, mode + ": blocked must stay 0 after atomic re-link");
        assertNoViolations(engine, mode + " (release no blocked)");
        System.out.println("  [OK] " + mode + " release -> no BLOCKED");
    }

    private static void assertNoViolations(RegionEngine engine, String context) {
        List<String> violations = RegionDiagnostics.verify(engine);
        if (!violations.isEmpty()) {
            throw new AssertionError(context + " invariant violations: " + violations);
        }
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }
}
