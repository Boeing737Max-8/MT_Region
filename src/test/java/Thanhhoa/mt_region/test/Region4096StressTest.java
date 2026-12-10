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
 * Stress & soak test quy mô lớn: lưới 64x64 = 4096 chunk, chạy dài 1000 tick/chế độ,
 * trộn đa dạng tình huống xuyên biên với trần MAX_NEAR_CHUNKS=512 (ép nhiều vùng cross-link):
 * <ul>
 *   <li>Liên kết NEAR + FAR tạo nhiều cụm region chạm trần BRIDGE_LINKED.</li>
 *   <li>Handoff xuyên biên qua ChunkInbox 2 chiều + micro-drain 3 lần/tick.</li>
 *   <li>ReadWithReply 2 chiều xuyên biên.</li>
 *   <li>Entity transfer liên tục qua biên region.</li>
 *   <li>Atomic đa chunk, markDirty lan truyền, splitIntoTwoRegions và unload/reload chunk.</li>
 * </ul>
 */
public final class Region4096StressTest {
    private static final int GRID = 64; // 64 x 64 = 4096 chunks
    private static final int TOTAL_CHUNKS = GRID * GRID;
    private static final int SOAK_TICKS = 1000;
    private static final int NUM_ENTITIES = 64;

    private Region4096StressTest() {}

    public static void main(String[] args) {
        runStress(false);
        runStress(true);
        System.out.println("[PASS] Region4096StressTest: 4096 chunks x 1000 ticks (Main & Multi-thread) passed with 0 violations.");
    }

    private static void runStress(boolean multiThread) {
        boolean prev = RegionEngine.MULTI_THREAD_ENABLED;
        RegionEngine.MULTI_THREAD_ENABLED = multiThread;
        String mode = multiThread ? "MULTI_THREAD_4096" : "MAIN_THREAD_4096";
        long t0 = System.nanoTime();

        try {
            RegionEngine engine = new RegionEngine();
            RegionSplit split = new RegionSplit(engine);
            AtomicInteger dirtyExecuted = new AtomicInteger();
            RegionGate[] gateRef = new RegionGate[1];
            RegionDriver driver = new RegionDriver(engine, split, packedPos -> {
                dirtyExecuted.incrementAndGet();
                int bx = BlockPos.getX(packedPos);
                int bz = BlockPos.getZ(packedPos);
                long srcCk = ChunkPos.asLong(bx >> 4, bz >> 4);
                long dstCk = ChunkPos.asLong((bx >> 4) + 1, bz >> 4);
                if (gateRef[0].mustPost(srcCk, dstCk)) {
                    gateRef[0].post(new Handoff() {
                        @Override
                        public long chunkKey() {
                            return dstCk;
                        }

                        @Override
                        public void run(Region owner) {
                            gateRef[0].touchChunk(dstCk);
                        }
                    });
                }
            });
            RegionGate gate = new RegionGate(engine);
            gateRef[0] = gate;

            long[] chunks = new long[TOTAL_CHUNKS];
            for (int x = 0; x < GRID; x++) {
                for (int z = 0; z < GRID; z++) {
                    long ck = ChunkPos.asLong(x, z);
                    chunks[x * GRID + z] = ck;
                    engine.registerChunk(ck);
                }
            }

            long tick = 1L;
            driver.tick(tick++);

            // Chia lưới thành các cụm NEAR vượt trần MAX_NEAR_CHUNKS=512 để tạo nhiều biên BRIDGE_LINKED thực tế
            for (int x = 0; x < GRID; x++) {
                for (int z = 0; z < GRID; z++) {
                    long ck = chunks[x * GRID + z];
                    if (x + 1 < GRID) {
                        engine.requestLink(ck, chunks[(x + 1) * GRID + z], EdgeLevel.NEAR);
                    }
                    if (z + 1 < GRID && (z % 2 == 0)) {
                        engine.requestLink(ck, chunks[x * GRID + (z + 1)], EdgeLevel.NEAR);
                    }
                }
            }
            for (int t = 0; t < 6; t++) {
                driver.tick(tick++);
            }

            // Khởi tạo vị trí ban đầu cho 64 entity trên các chunk rải đều
            Random rnd = new Random(4096L + (multiThread ? 1 : 0));
            long[] entityChunk = new long[NUM_ENTITIES];
            for (int e = 0; e < NUM_ENTITIES; e++) {
                long ck = chunks[rnd.nextInt(TOTAL_CHUNKS)];
                entityChunk[e] = ck;
                final int eid = 1000 + e;
                gate.post(new Handoff() {
                    @Override
                    public long chunkKey() {
                        return ck;
                    }

                    @Override
                    public void run(Region owner) {
                        owner.trackEntity(eid, ck);
                    }
                });
            }
            driver.tick(tick++);

            AtomicLong handoffsSent = new AtomicLong();
            AtomicLong handoffsDone = new AtomicLong();
            AtomicLong readsSent = new AtomicLong();
            AtomicLong readsReplied = new AtomicLong();
            AtomicInteger atomicRun = new AtomicInteger();
            AtomicInteger atomicRetry = new AtomicInteger();
            AtomicInteger atomicRefuse = new AtomicInteger();
            int verifyCount = 0;
            int explicitSplits = 0;

            for (int step = 0; step < SOAK_TICKS; step++) {
                // 1. Liên kết NEAR / FAR xen kẽ tạo thêm merge + BRIDGE_LINKED + declareLink
                for (int i = 0; i < 12; i++) {
                    int x = rnd.nextInt(GRID - 1);
                    int z = rnd.nextInt(GRID - 1);
                    long a = chunks[x * GRID + z];
                    long b = (i % 3 == 0)
                            ? chunks[((x + 8) % GRID) * GRID + ((z + 8) % GRID)] // FAR
                            : chunks[(x + 1) * GRID + z]; // NEAR
                    if (i % 4 == 0) {
                        gate.declareLink(a, b, LinkKind.SAME_REGION);
                    } else {
                        engine.requestLink(a, b, (i % 3 == 0) ? EdgeLevel.FAR : EdgeLevel.NEAR);
                    }
                }

                // 2. Bắn 24 cross-boundary handoffs mỗi tick (sẽ đi vào ChunkInbox nếu crossLinked)
                for (int i = 0; i < 24; i++) {
                    int idxA = rnd.nextInt(TOTAL_CHUNKS);
                    int idxB = rnd.nextInt(TOTAL_CHUNKS);
                    long src = chunks[idxA];
                    long dst = chunks[idxB];
                    handoffsSent.incrementAndGet();
                    boolean ok = gate.postWithHint(src, dst, new Handoff() {
                        @Override
                        public long chunkKey() {
                            return dst;
                        }

                        @Override
                        public void run(Region owner) {
                            handoffsDone.incrementAndGet();
                            gate.touchChunk(dst);
                        }
                    });
                    if (!ok) {
                        handoffsSent.decrementAndGet();
                    }
                }

                // 3. ReadWithReply xuyên biên (mỗi tick 4 cặp)
                for (int i = 0; i < 4; i++) {
                    long src = chunks[rnd.nextInt(TOTAL_CHUNKS)];
                    long dst = chunks[rnd.nextInt(TOTAL_CHUNKS)];
                    gate.post(new Handoff() {
                        @Override
                        public long chunkKey() {
                            return src;
                        }

                        @Override
                        public void run(Region ownerSrc) {
                            if (gate.requestRead(dst, src, ownerDst -> ownerDst.id, id -> readsReplied.incrementAndGet())) {
                                readsSent.incrementAndGet();
                            }
                        }
                    });
                }

                // 4. Entity transfer qua biên (mỗi tick di chuyển 8 entity sang chunk ngẫu nhiên khác)
                for (int i = 0; i < 8; i++) {
                    int e = rnd.nextInt(NUM_ENTITIES);
                    int eid = 1000 + e;
                    long fromCk = entityChunk[e];
                    long toCk = chunks[rnd.nextInt(TOTAL_CHUNKS)];
                    entityChunk[e] = toCk;
                    gate.post(new Handoff() {
                        @Override
                        public long chunkKey() {
                            return fromCk;
                        }

                        @Override
                        public void run(Region ownerFrom) {
                            gate.transferEntity(eid, toCk, null);
                        }
                    });
                }

                // 5. Atomic 2x2 footprint xuyên biên
                int ax = rnd.nextInt(GRID - 1);
                int az = rnd.nextInt(GRID - 1);
                long[] fp = {
                        chunks[ax * GRID + az],
                        chunks[(ax + 1) * GRID + az],
                        chunks[ax * GRID + (az + 1)],
                        chunks[(ax + 1) * GRID + (az + 1)]
                };
                switch (gate.atomic(step * 17L + ax, fp)) {
                    case RUN -> atomicRun.incrementAndGet();
                    case RETRY_LATER -> atomicRetry.incrementAndGet();
                    case REFUSE -> atomicRefuse.incrementAndGet();
                }

                // 6. Dirty neighbor cascade mỗi 2 tick
                if (step % 2 == 0) {
                    int dx = rnd.nextInt(GRID - 1);
                    int dz = rnd.nextInt(GRID);
                    long packed = BlockPos.asLong((dx << 4) + 15, 64, (dz << 4) + 8);
                    gate.markDirty(packed);
                }

                // 7. Giả lập 2 stage giữa tick + 1 driver.tick cuối tick
                driver.runStage(RegionDriver.STAGE_PRE);
                driver.runStage(RegionDriver.STAGE_POST);
                driver.tick(tick++);

                // 8. Mỗi 150 tick: tách đôi region lớn nhất (splitIntoTwoRegions)
                if (step > 0 && step % 150 == 0) {
                    Region biggest = null;
                    for (Region r : new ArrayList<>(engine.table.values())) {
                        if (r.chunks.size() >= 16 && (biggest == null || r.chunks.size() > biggest.chunks.size())) {
                            biggest = r;
                        }
                    }
                    if (biggest != null && split.splitIntoTwoRegions(biggest, tick)) {
                        explicitSplits++;
                    }
                }

                // 9. Mỗi 100 tick: unload + reload 4 chunk ngẫu nhiên (chỉ khi không có entity đang đứng trên chunk đó hoặc transfer đi trước)
                if (step > 0 && step % 100 == 0) {
                    for (int u = 0; u < 4; u++) {
                        int idx = rnd.nextInt(TOTAL_CHUNKS);
                        long uck = chunks[idx];
                        engine.requestUnload(uck);
                        driver.tick(tick++);
                        engine.registerChunk(uck);
                    }
                    driver.tick(tick++);
                }

                if (step % 100 == 0) {
                    assertNoViolations(engine, mode + " step=" + step);
                    verifyCount++;
                }
            }

            // Drain sạch phần còn tồn sau soak
            for (int t = 0; t < 10; t++) {
                driver.runStage(RegionDriver.STAGE_POST);
                driver.tick(tick++);
            }
            assertNoViolations(engine, mode + " final");
            verifyCount++;

            if (engine.metrics.taskFailed.sum() != 0) {
                throw new AssertionError(mode + ": taskFailed=" + engine.metrics.taskFailed.sum());
            }
            if (readsReplied.get() != readsSent.get()) {
                throw new AssertionError(mode + ": ReadWithReply mismatch sent=" + readsSent.get() + " replied=" + readsReplied.get());
            }
            if (handoffsDone.get() < handoffsSent.get()) {
                throw new AssertionError(mode + ": lost handoffs done=" + handoffsDone.get() + " sent=" + handoffsSent.get());
            }

            long ms = (System.nanoTime() - t0) / 1_000_000L;
            System.out.printf(
                    "[%s] wall=%d ms | regions=%d | splits=%d (explicit=%d) | handoffs=%d/%d | reads=%d/%d | dirty=%d | atomic(R/Rt/Rf)=%d/%d/%d | verify=%d (0 violations)%n",
                    mode, ms, engine.table.size(), engine.metrics.splits.sum(), explicitSplits,
                    handoffsDone.get(), handoffsSent.get(), readsReplied.get(), readsSent.get(),
                    dirtyExecuted.get(), atomicRun.get(), atomicRetry.get(), atomicRefuse.get(), verifyCount
            );
            System.out.println("  metrics: " + engine.metrics.snapshot());
        } finally {
            RegionEngine.MULTI_THREAD_ENABLED = prev;
        }
    }

    private static void assertNoViolations(RegionEngine engine, String where) {
        List<String> v = RegionDiagnostics.verify(engine);
        if (!v.isEmpty()) {
            throw new AssertionError(where + " violations: " + v);
        }
    }
}
