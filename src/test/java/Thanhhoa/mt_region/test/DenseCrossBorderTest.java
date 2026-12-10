package Thanhhoa.mt_region.test;

import Thanhhoa.mt_region.core.gate.Handoff;
import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.link.EdgeLevel;
import Thanhhoa.mt_region.core.link.LinkKind;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionDiagnostics;
import Thanhhoa.mt_region.core.region.RegionDriver;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.core.region.RegionSplit;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Kiểm thử các tình huống phức tạp với liên kết chéo dày đặc tại biên region (NEAR & FAR):
 * <ol>
 *   <li>Ngã tư 4 region chạm trần MAX_NEAR_CHUNKS: liên kết chéo dày đặc cả 6 cặp + atomic + ReadWithReply + Entity transfer.</li>
 *   <li>Mạng lưới FAR dày đặc vượt MAX_FAR_CHUNKS (128) xen kẽ NEAR + chuỗi ReadWithReply 3 bước (A->B->C->A) + splitIntoTwoRegions giữa luồng.</li>
 *   <li>Xé biên (Border Churn): unload/reload liên tục các chunk ngay trên đường biên BRIDGE_LINKED trong khi đang bắn Handoff/Entity/Link dày đặc.</li>
 * </ol>
 */
public final class DenseCrossBorderTest {
    private DenseCrossBorderTest() {}

    public static void main(String[] args) {
        for (boolean mt : new boolean[]{false, true}) {
            testFourRegionJunction(mt);
            testDenseFarMeshAndThreeHopRead(mt);
            testBorderChurnUnloadReload(mt);
        }
        System.out.println("[PASS] DenseCrossBorderTest: all 3 dense NEAR/FAR border scenarios passed (Main & Multi-thread, 0 violations).");
    }

    /**
     * Ca 1: 4 region (mỗi region ~300 chunk -> bất kỳ cặp nào cũng > MAX_NEAR_CHUNKS=512)
     * gặp nhau tại ngã tư dày đặc liên kết chéo NEAR & FAR.
     */
    private static void testFourRegionJunction(boolean multiThread) {
        boolean prev = RegionEngine.MULTI_THREAD_ENABLED;
        RegionEngine.MULTI_THREAD_ENABLED = multiThread;
        String mode = (multiThread ? "MT" : "MAIN") + "-Junction4";
        try {
            RegionEngine engine = new RegionEngine();
            RegionSplit split = new RegionSplit(engine);
            AtomicInteger dirtyHits = new AtomicInteger();
            RegionDriver driver = new RegionDriver(engine, split, pos -> dirtyHits.incrementAndGet());
            RegionGate gate = new RegionGate(engine);

            long tick = 1L;
            driver.tick(tick++);

            int perRegion = Math.max(RegionEngine.MAX_NEAR_CHUNKS / 2 + 44, 300); // 300+300=600 > 512
            long[][] regChunks = new long[4][perRegion];
            int[] offsets = {0, 1000, 2000, 3000};
            for (int r = 0; r < 4; r++) {
                long anchor = ChunkPos.asLong(offsets[r], 0);
                regChunks[r][0] = anchor;
                engine.registerChunk(anchor);
                for (int i = 1; i < perRegion; i++) {
                    long ck = ChunkPos.asLong(offsets[r] + i, 0);
                    regChunks[r][i] = ck;
                    engine.registerChunk(ck);
                    engine.requestLink(anchor, ck, EdgeLevel.NEAR);
                }
            }
            for (int t = 0; t < 4; t++) {
                driver.tick(tick++);
            }

            // Gắn dày đặc NEAR + FAR qua cả 6 cặp (R0..R3) trên 8 chunk biên mỗi region
            for (int a = 0; a < 4; a++) {
                for (int b = a + 1; b < 4; b++) {
                    for (int k = 0; k < 8; k++) {
                        long ckA = regChunks[a][perRegion - 1 - k];
                        long ckB = regChunks[b][perRegion - 1 - k];
                        EdgeLevel lvl = (k % 2 == 0) ? EdgeLevel.NEAR : EdgeLevel.FAR;
                        RegionEngine.LinkResult res = engine.requestLink(ckA, ckB, lvl);
                        check(res == RegionEngine.LinkResult.BRIDGE_LINKED,
                                mode + ": expected BRIDGE_LINKED between " + a + " and " + b + ", got " + res);
                    }
                }
            }

            // Atomic straddling cả 4 region tại ngã tư -> phải REFUSE (không gộp vượt trần)
            long[] quadFootprint = {
                    regChunks[0][perRegion - 1],
                    regChunks[1][perRegion - 1],
                    regChunks[2][perRegion - 1],
                    regChunks[3][perRegion - 1]
            };
            RegionGate.AtomicStatus st = gate.atomic(999L, quadFootprint);
            check(st == RegionGate.AtomicStatus.REFUSE, mode + ": expected REFUSE on cross-linked quad footprint, got " + st);

            // Bắn dày đặc 60 tick: Handoff + ReadWithReply + EntityTransfer + Dirty qua cả 6 cặp
            AtomicLong handoffsDone = new AtomicLong();
            AtomicLong readsSent = new AtomicLong();
            AtomicLong readsDone = new AtomicLong();
            int expectedHandoffs = 0;

            for (int step = 0; step < 60; step++) {
                for (int a = 0; a < 4; a++) {
                    int b = (a + 1 + (step % 3)) % 4;
                    long src = regChunks[a][perRegion - 1 - (step % 8)];
                    long dst = regChunks[b][perRegion - 1 - ((step + 3) % 8)];

                    expectedHandoffs++;
                    gate.postWithHint(src, dst, new Handoff() {
                        @Override public long chunkKey() { return dst; }
                        @Override public void run(Region owner) { handoffsDone.incrementAndGet(); }
                    });

                    final int eid = 5000 + a;
                    gate.post(new Handoff() {
                        @Override public long chunkKey() { return src; }
                        @Override public void run(Region owner) {
                            gate.transferEntity(eid, dst, null);
                        }
                    });

                    if (step % 2 == 0) {
                        gate.post(new Handoff() {
                            @Override public long chunkKey() { return src; }
                            @Override public void run(Region owner) {
                                if (gate.requestRead(dst, src, rDst -> rDst.id, id -> readsDone.incrementAndGet())) {
                                    readsSent.incrementAndGet();
                                }
                            }
                        });
                    }
                }
                if (step % 3 == 0) {
                    int x = offsets[step % 4] + perRegion - 1;
                    gate.markDirty(BlockPos.asLong((x << 4) + 15, 64, 8));
                }
                driver.runStage(RegionDriver.STAGE_PRE);
                driver.runStage(RegionDriver.STAGE_POST);
                driver.tick(tick++);
            }

            for (int t = 0; t < 4; t++) {
                driver.runStage(RegionDriver.STAGE_POST);
                driver.tick(tick++);
            }

            check(handoffsDone.get() == expectedHandoffs, mode + ": handoffs " + handoffsDone.get() + "/" + expectedHandoffs);
            check(readsDone.get() == readsSent.get(), mode + ": reads " + readsDone.get() + "/" + readsSent.get());
            check(dirtyHits.get() >= 20, mode + ": expected >=20 dirty hits, got " + dirtyHits.get());
            check(engine.metrics.taskFailed.sum() == 0, mode + ": taskFailed != 0");
            assertNoViolations(engine, mode);
        } finally {
            RegionEngine.MULTI_THREAD_ENABLED = prev;
        }
    }

    /**
     * Ca 2: 6 region cỡ trung (~140 chunk > MAX_FAR_CHUNKS=128 nhưng < MAX_NEAR_CHUNKS=512).
     * Mạng lưới FAR dày đặc all-to-all (ép BRIDGE_LINKED) + chuỗi ReadWithReply 3 bước (A->B->C->A)
     * + splitIntoTwoRegions ngay giữa luồng.
     */
    private static void testDenseFarMeshAndThreeHopRead(boolean multiThread) {
        boolean prev = RegionEngine.MULTI_THREAD_ENABLED;
        RegionEngine.MULTI_THREAD_ENABLED = multiThread;
        String mode = (multiThread ? "MT" : "MAIN") + "-FarMesh6";
        try {
            RegionEngine engine = new RegionEngine();
            RegionSplit split = new RegionSplit(engine);
            RegionDriver driver = new RegionDriver(engine, split, pos -> {});
            RegionGate gate = new RegionGate(engine);

            long tick = 1L;
            driver.tick(tick++);

            int perReg = RegionEngine.MAX_FAR_CHUNKS + 16; // 144 > 128
            long[][] regs = new long[6][perReg];
            for (int r = 0; r < 6; r++) {
                long anchor = ChunkPos.asLong(r * 500, 200);
                regs[r][0] = anchor;
                engine.registerChunk(anchor);
                for (int i = 1; i < perReg; i++) {
                    long ck = ChunkPos.asLong(r * 500 + i, 200);
                    regs[r][i] = ck;
                    engine.registerChunk(ck);
                    engine.requestLink(anchor, ck, EdgeLevel.NEAR);
                }
            }
            for (int t = 0; t < 4; t++) {
                driver.tick(tick++);
            }

            // Nối FAR dày đặc giữa cả 6 region (15 cặp x 6 chunk = 90 liên kết FAR chéo)
            for (int a = 0; a < 6; a++) {
                for (int b = a + 1; b < 6; b++) {
                    for (int k = 0; k < 6; k++) {
                        RegionEngine.LinkResult res = engine.requestLink(regs[a][k], regs[b][k], EdgeLevel.FAR);
                        check(res == RegionEngine.LinkResult.BRIDGE_LINKED, mode + ": expected FAR BRIDGE_LINKED, got " + res);
                    }
                }
            }

            AtomicLong chainSent = new AtomicLong();
            AtomicLong chainCompleted = new AtomicLong();
            for (int step = 0; step < 120; step++) {
                int a = step % 6;
                int b = (a + 2) % 6;
                int c = (a + 4) % 6;
                long cA = regs[a][step % 10];
                long cB = regs[b][(step + 1) % 10];
                long cC = regs[c][(step + 2) % 10];

                // Chuỗi đọc 3 bước: A đọc B -> trong onReply ở A lại đọc C -> xong tăng chainCompleted
                gate.post(new Handoff() {
                    @Override public long chunkKey() { return cA; }
                    @Override public void run(Region ownerA) {
                        chainSent.incrementAndGet();
                        gate.requestRead(cB, cA, ownerB -> ownerB.id, idB ->
                                gate.requestRead(cC, cA, ownerC -> idB + ":" + ownerC.id, combined ->
                                        chainCompleted.incrementAndGet()
                                )
                        );
                    }
                });

                // Xen kẽ NEAR declareLink & splitIntoTwoRegions
                if (step == 60) {
                    tick += RegionSplit.MIN_REGION_AGE_TICKS;
                    Region target = engine.chunkIndex.regionOf(regs[0][0]);
                    split.splitIntoTwoRegions(target, tick);
                }
                if (step % 5 == 0) {
                    gate.declareLink(regs[a][20], regs[b][20], LinkKind.SAME_REGION);
                }

                driver.runStage(RegionDriver.STAGE_PRE);
                driver.runStage(RegionDriver.STAGE_POST);
                driver.tick(tick++);
            }

            for (int t = 0; t < 8; t++) {
                driver.runStage(RegionDriver.STAGE_POST);
                driver.tick(tick++);
            }

            check(chainCompleted.get() == chainSent.get(), mode + ": 3-hop ReadWithReply " + chainCompleted.get() + "/" + chainSent.get());
            check(engine.metrics.taskFailed.sum() == 0, mode + ": taskFailed != 0");
            assertNoViolations(engine, mode);
        } finally {
            RegionEngine.MULTI_THREAD_ENABLED = prev;
        }
    }

    /**
     * Ca 3: Xé biên (Border Churn): vừa liên kết chéo dày đặc vừa unload/reload liên tục các chunk ngay trên đường biên.
     */
    private static void testBorderChurnUnloadReload(boolean multiThread) {
        boolean prev = RegionEngine.MULTI_THREAD_ENABLED;
        RegionEngine.MULTI_THREAD_ENABLED = multiThread;
        String mode = (multiThread ? "MT" : "MAIN") + "-BorderChurn";
        try {
            RegionEngine engine = new RegionEngine();
            RegionSplit split = new RegionSplit(engine);
            RegionDriver driver = new RegionDriver(engine, split, pos -> {});
            RegionGate gate = new RegionGate(engine);

            long tick = 1L;
            driver.tick(tick++);

            int sizeA = RegionEngine.MAX_NEAR_CHUNKS - 20;
            int sizeB = 80;
            long[] chA = new long[sizeA];
            long[] chB = new long[sizeB];
            chA[0] = ChunkPos.asLong(0, 500);
            engine.registerChunk(chA[0]);
            for (int i = 1; i < sizeA; i++) {
                chA[i] = ChunkPos.asLong(i, 500);
                engine.registerChunk(chA[i]);
                engine.requestLink(chA[0], chA[i], EdgeLevel.NEAR);
            }
            chB[0] = ChunkPos.asLong(0, 600);
            engine.registerChunk(chB[0]);
            for (int i = 1; i < sizeB; i++) {
                chB[i] = ChunkPos.asLong(i, 600);
                engine.registerChunk(chB[i]);
                engine.requestLink(chB[0], chB[i], EdgeLevel.NEAR);
            }
            for (int t = 0; t < 4; t++) {
                driver.tick(tick++);
            }

            Random rnd = new Random(777L + (multiThread ? 1 : 0));
            for (int step = 0; step < 100; step++) {
                // Liên kết chéo dày đặc ở biên
                for (int k = 0; k < 6; k++) {
                    long a = chA[sizeA - 1 - k];
                    long b = chB[sizeB - 1 - k];
                    engine.requestLink(a, b, (k % 2 == 0) ? EdgeLevel.NEAR : EdgeLevel.FAR);
                    gate.post(new Handoff() {
                        @Override public long chunkKey() { return a; }
                        @Override public void run(Region owner) { gate.touchChunk(a); }
                    });
                    final int eid = 9000 + (step % 4);
                    gate.post(new Handoff() {
                        @Override public long chunkKey() { return b; }
                        @Override public void run(Region owner) {
                            gate.transferEntity(eid, a, null);
                        }
                    });
                }

                // Mỗi 5 tick: unload 2 chunk ngay tại biên, chạy 1 tick, rồi reload & nối lại
                if (step % 5 == 0) {
                    long u1 = chA[sizeA - 1 - (rnd.nextInt(4) * 2)];
                    long u2 = chB[sizeB - 1 - (rnd.nextInt(4) * 2)];
                    engine.requestUnload(u1);
                    engine.requestUnload(u2);
                    driver.runStage(RegionDriver.STAGE_POST);
                    driver.tick(tick++);
                    engine.registerChunk(u1);
                    engine.registerChunk(u2);
                    engine.requestLink(chA[0], u1, EdgeLevel.NEAR);
                    engine.requestLink(chB[0], u2, EdgeLevel.NEAR);
                }

                driver.runStage(RegionDriver.STAGE_POST);
                driver.tick(tick++);

                if (step % 20 == 0) {
                    assertNoViolations(engine, mode + " step=" + step);
                }
            }

            for (int t = 0; t < 6; t++) {
                driver.runStage(RegionDriver.STAGE_POST);
                driver.tick(tick++);
            }
            check(engine.metrics.taskFailed.sum() == 0, mode + ": taskFailed != 0");
            assertNoViolations(engine, mode + " final");
        } finally {
            RegionEngine.MULTI_THREAD_ENABLED = prev;
        }
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void assertNoViolations(RegionEngine engine, String where) {
        List<String> v = RegionDiagnostics.verify(engine);
        if (!v.isEmpty()) {
            throw new AssertionError(where + " violations: " + v);
        }
    }
}
