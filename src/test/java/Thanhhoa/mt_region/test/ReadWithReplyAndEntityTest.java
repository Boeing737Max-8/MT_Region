package Thanhhoa.mt_region.test;

import Thanhhoa.mt_region.core.gate.Handoff;
import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.link.EdgeLevel;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionDiagnostics;
import Thanhhoa.mt_region.core.region.RegionDriver;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.core.region.RegionSplit;
import net.minecraft.world.level.ChunkPos;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Kiểm thử các tính năng bổ sung Mục 15.3 & 15.4:
 * 1) Read-with-reply Handoff xuyên biên (trễ 2 tick, Main-thread & Multi-thread).
 * 2) Entity transfer Handoff + phân phối entityChunks qua merge, split, unload & bất biến I12/I13.
 */
public final class ReadWithReplyAndEntityTest {
    private ReadWithReplyAndEntityTest() {}

    public static void main(String[] args) {
        testReadWithReply(false);
        testReadWithReply(true);
        testCrossLinkedChunkInboxAndMicroDrain();
        testEntityTransferMergeSplitUnload();
        System.out.println("[PASS] ReadWithReplyAndEntityTest: all cases passed (0 violations).");
    }

    private static void testCrossLinkedChunkInboxAndMicroDrain() {
        RegionEngine engine = new RegionEngine();
        RegionGate gate = new RegionGate(engine);
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});

        long cA = ChunkPos.asLong(0, 0);
        long cB = ChunkPos.asLong(5, 5);
        engine.registerChunk(cA);
        engine.registerChunk(cB);
        driver.tick(1L); // live

        Region regA = engine.chunkIndex.regionOf(cA);
        Region regB = engine.chunkIndex.regionOf(cB);
        regA.crossLinked = true;
        regB.crossLinked = true;
        regA.bridgeChunks.add(cA);
        regA.bridgeChunks.add(cB);
        regB.bridgeChunks.add(cA);
        regB.bridgeChunks.add(cB);

        AtomicReference<String> reply = new AtomicReference<>(null);
        gate.post(new Handoff() {
            @Override
            public long chunkKey() {
                return cA;
            }

            @Override
            public void run(Region ownerA) {
                gate.requestRead(cB, cA, ownerB -> "PING_PONG@" + ownerB.id, reply::set);
            }
        });

        // Kiểm tra đã đi qua ChunkInbox cấp phát lười trên ChunkEntry của cA
        if (engine.chunkIndex.getEntry(cA).bridgeInbox == null) {
            throw new AssertionError("Expected lazy ChunkInbox on cross-linked cA");
        }

        // Micro-drain giữa tick (2 stage) -> hoàn tất cả 2 chiều trong cùng 1 tick mà chưa cần tăng ticks
        long beforeTicks = driver.ticks;
        driver.runStage(RegionDriver.STAGE_PRE);
        driver.runStage(RegionDriver.STAGE_POST);
        if (driver.ticks != beforeTicks) {
            throw new AssertionError("runStage must not increment ticks");
        }
        String expected = "PING_PONG@" + regB.id;
        if (!expected.equals(reply.get())) {
            throw new AssertionError("Expected '" + expected + "' via micro-drain, got '" + reply.get() + "'");
        }
        assertNoViolations(engine, "testCrossLinkedChunkInboxAndMicroDrain");
    }

    private static void testReadWithReply(boolean multiThread) {
        boolean prev = RegionEngine.MULTI_THREAD_ENABLED;
        RegionEngine.MULTI_THREAD_ENABLED = multiThread;
        try {
            RegionEngine engine = new RegionEngine();
            RegionGate gate = new RegionGate(engine);
            RegionSplit split = new RegionSplit(engine);
            RegionDriver driver = new RegionDriver(engine, split, pos -> {});

            long cA = ChunkPos.asLong(0, 0);
            long cB = ChunkPos.asLong(10, 10);
            engine.registerChunk(cA);
            engine.registerChunk(cB);
            Region regB = engine.chunkIndex.regionOf(cB);

            AtomicReference<String> reply = new AtomicReference<>(null);
            long[] ticks = {1L};

            // Tick 1: từ cA gửi ReadWithReply sang cB
            gate.post(new Handoff() {
                @Override
                public long chunkKey() {
                    return cA;
                }

                @Override
                public void run(Region ownerA) {
                    boolean ok = gate.requestRead(
                            cB,
                            cA,
                            ownerB -> "BE_SNAPSHOT@region=" + ownerB.id,
                            reply::set
                    );
                    if (!ok) {
                        throw new AssertionError("requestRead returned false");
                    }
                }
            });

            driver.tick(ticks[0]++);
            driver.tick(ticks[0]++);

            String expected = "BE_SNAPSHOT@region=" + regB.id;
            if (!expected.equals(reply.get())) {
                throw new AssertionError("Expected '" + expected + "', got '" + reply.get() + "' (multiThread=" + multiThread + ")");
            }
            assertNoViolations(engine, "testReadWithReply(mt=" + multiThread + ")");
        } finally {
            RegionEngine.MULTI_THREAD_ENABLED = prev;
        }
    }

    private static void testEntityTransferMergeSplitUnload() {
        RegionEngine engine = new RegionEngine();
        RegionGate gate = new RegionGate(engine);
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});

        long cA = ChunkPos.asLong(0, 0);
        long cB = ChunkPos.asLong(1, 0);
        long cC = ChunkPos.asLong(2, 0);
        engine.registerChunk(cA);
        engine.registerChunk(cB);
        engine.registerChunk(cC);

        long now = 1L;
        // 1) Theo dõi entity 101 ở cA, rồi chuyển sang cB qua gate.transferEntity
        gate.post(new Handoff() {
            @Override
            public long chunkKey() {
                return cA;
            }

            @Override
            public void run(Region ownerA) {
                ownerA.trackEntity(101, cA);
                gate.transferEntity(101, cB, null);
            }
        });
        driver.tick(now++);
        driver.tick(now++);

        Region regA = engine.chunkIndex.regionOf(cA);
        Region regB = engine.chunkIndex.regionOf(cB);
        if (regA.entityChunks.containsKey(101)) {
            throw new AssertionError("Entity 101 still tracked in Region A after transfer");
        }
        if (regB.entityChunks.get(101) != cB) {
            throw new AssertionError("Entity 101 not tracked at cB in Region B");
        }
        assertNoViolations(engine, "after transfer");

        // 2) Merge cB và cC -> kiểm tra entity 101 vẫn còn trong region đã gộp
        engine.requestLink(cB, cC, EdgeLevel.NEAR);
        driver.tick(now++);
        Region merged = engine.chunkIndex.regionOf(cB);
        if (merged.entityChunks.get(101) != cB) {
            throw new AssertionError("Entity 101 lost after merge");
        }
        assertNoViolations(engine, "after merge");

        // 3) Tách đôi region (splitIntoTwoRegions) -> entity 101 đi theo kid giữ cB + kiểm tra I12 & I13
        now += RegionSplit.MIN_REGION_AGE_TICKS + 5;
        boolean didSplit = split.splitIntoTwoRegions(merged, now);
        if (!didSplit) {
            throw new AssertionError("Expected splitIntoTwoRegions to succeed");
        }
        Region ownerAfterSplit = engine.chunkIndex.regionOf(cB);
        if (ownerAfterSplit.entityChunks.get(101) != cB) {
            throw new AssertionError("Entity 101 not distributed to child region owning cB");
        }
        assertNoViolations(engine, "after splitIntoTwoRegions");

        // 4) Unload cB -> entity 101 được dọn sạch khỏi entityChunks
        engine.requestUnload(cB);
        driver.tick(now++);
        if (ownerAfterSplit.entityChunks.containsKey(101)) {
            throw new AssertionError("Entity 101 still tracked after cB unload");
        }
        assertNoViolations(engine, "after unload");
    }

    private static void assertNoViolations(RegionEngine engine, String phase) {
        List<String> v = RegionDiagnostics.verify(engine);
        if (!v.isEmpty()) {
            throw new AssertionError("Violations at " + phase + ": " + v);
        }
    }
}
