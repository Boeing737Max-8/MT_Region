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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bài test ổn định (soak test) và đo tốc độ chi tiết (latency p50/p95/p99/max + throughput)
 * cho cả chế độ MAIN_THREAD (MULTI_THREAD_ENABLED=false) và MULTI_THREAD (MULTI_THREAD_ENABLED=true).
 */
public final class RegionStabilityAndBenchTest {
    private static final int SOAK_TICKS = 500;
    private static final int GRID_SIZE = 16; // 16x16 = 256 chunks

    public static void main(String[] args) {
        try {
            // Warmup JIT nhẹ trước khi đo
            runSoak(false, 80, false);
            runSoak(true, 80, false);

            System.out.println("============================================================");
            System.out.println("1. STABILITY SOAK TEST (" + SOAK_TICKS + " ticks/mode, 256 chunks)");
            System.out.println("============================================================");
            runSoak(false, SOAK_TICKS, true);
            runSoak(true, SOAK_TICKS, true);

            System.out.println();
            System.out.println("============================================================");
            System.out.println("2. DETAILED LATENCY & THROUGHPUT BENCHMARKS");
            System.out.println("============================================================");
            runBenchmarks(false);
            runBenchmarks(true);
            System.out.println("[PASS] Stability soak & benchmarks completed with 0 violations.");
        } finally {
            RegionEngine.MULTI_THREAD_ENABLED = false;
        }
    }

    private static void runSoak(boolean multiThread, int ticks, boolean report) {
        RegionEngine.MULTI_THREAD_ENABLED = multiThread;
        String mode = multiThread ? "MULTI_THREAD" : "MAIN_THREAD";

        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        AtomicInteger dirtyExecuted = new AtomicInteger();
        RegionDriver driver = new RegionDriver(engine, split, pos -> dirtyExecuted.incrementAndGet());
        RegionGate gate = new RegionGate(engine);

        long t = 1L;
        driver.tick(t++);

        long[] chunks = new long[GRID_SIZE * GRID_SIZE];
        for (int x = 0; x < GRID_SIZE; x++) {
            for (int z = 0; z < GRID_SIZE; z++) {
                long ck = ChunkPos.asLong(x, z);
                chunks[x * GRID_SIZE + z] = ck;
                engine.registerChunk(ck);
            }
        }

        Random rng = new Random(20261130L);
        long[] tickNs = new long[ticks];
        AtomicInteger handoffRan = new AtomicInteger();
        int postedCount = 0;
        int explicitSplits = 0;
        int verifyCount = 0;

        long soakStart = System.nanoTime();
        for (int step = 0; step < ticks; step++) {
            long curTick = t++;

            // 1. Random link NEAR / FAR giữa 2 chunk kề hoặc ngẫu nhiên
            for (int k = 0; k < 6; k++) {
                int idxA = rng.nextInt(chunks.length);
                int ax = idxA / GRID_SIZE;
                int az = idxA % GRID_SIZE;
                int bx = Math.min(GRID_SIZE - 1, Math.max(0, ax + rng.nextInt(3) - 1));
                int bz = Math.min(GRID_SIZE - 1, Math.max(0, az + rng.nextInt(3) - 1));
                long ca = chunks[idxA];
                long cb = chunks[bx * GRID_SIZE + bz];
                if (ca != cb) {
                    if (rng.nextInt(10) == 0) {
                        gate.declareLink(ca, cb, LinkKind.SAME_REGION);
                    } else {
                        engine.requestLink(ca, cb, EdgeLevel.NEAR);
                    }
                }
            }

            // 2. Random cross-chunk handoff qua postWithHint
            for (int k = 0; k < 8; k++) {
                long src = chunks[rng.nextInt(chunks.length)];
                long dst = chunks[rng.nextInt(chunks.length)];
                boolean ok = gate.postWithHint(src, dst, new Handoff() {
                    @Override
                    public long chunkKey() {
                        return dst;
                    }

                    @Override
                    public void run(Region owner) {
                        handoffRan.incrementAndGet();
                    }
                });
                if (ok) {
                    postedCount++;
                }
            }

            // 3. Random atomic & markDirty & touchChunk
            long c0 = chunks[rng.nextInt(chunks.length)];
            int cx = ChunkPos.getX(c0);
            int cz = ChunkPos.getZ(c0);
            long c1 = ChunkPos.asLong(Math.min(GRID_SIZE - 1, cx + 1), cz);
            gate.atomic(step, new long[]{c0, c1});
            gate.touchChunk(c0);
            gate.markDirty(BlockPos.asLong((cx << 4) + 8, 64, (cz << 4) + 8));

            // 4. Định kỳ thử splitIntoTwoRegions trên region >= 4 chunk
            if (step % 25 == 0) {
                for (Region r : new ArrayList<>(engine.table.values())) {
                    if (r.chunks.size() >= 4 && curTick - r.createdTick >= RegionSplit.MIN_REGION_AGE_TICKS) {
                        if (split.splitIntoTwoRegions(r, curTick)) {
                            explicitSplits++;
                            break;
                        }
                    }
                }
            }

            // 5. Định kỳ unload rồi reload 1 chunk biên để thử race lifecycle
            if (step % 40 == 15) {
                long uc = chunks[rng.nextInt(chunks.length)];
                engine.requestUnload(uc);
                engine.registerChunk(uc);
            }

            long t0 = System.nanoTime();
            driver.tick(curTick);
            tickNs[step] = System.nanoTime() - t0;

            if (step % 50 == 49) {
                List<String> v = RegionDiagnostics.verify(engine);
                if (!v.isEmpty()) {
                    throw new AssertionError(mode + " soak tick " + step + " violations: " + v);
                }
                verifyCount++;
            }
        }
        long soakTotalMs = (System.nanoTime() - soakStart) / 1_000_000L;

        // Xả hết việc còn tồn và verify trạng thái tĩnh cuối cùng
        for (int i = 0; i < 10; i++) {
            driver.tick(t++);
        }
        List<String> finalViolations = RegionDiagnostics.verify(engine);
        if (!finalViolations.isEmpty()) {
            throw new AssertionError(mode + " final soak violations: " + finalViolations);
        }
        if (engine.metrics.blocked.sum() != 0) {
            throw new AssertionError(mode + " BLOCKED != 0: " + engine.metrics.blocked.sum());
        }
        if (engine.metrics.taskFailed.sum() != 0) {
            throw new AssertionError(mode + " TASK_FAILED != 0: " + engine.metrics.taskFailed.sum());
        }

        if (report) {
            Arrays.sort(tickNs);
            double avgUs = avg(tickNs) / 1_000.0;
            double p50Us = percentile(tickNs, 50) / 1_000.0;
            double p95Us = percentile(tickNs, 95) / 1_000.0;
            double p99Us = percentile(tickNs, 99) / 1_000.0;
            double maxUs = tickNs[tickNs.length - 1] / 1_000.0;
            System.out.printf(Locale.ROOT,
                    "[%s] wall=%d ms | regions=%d | splits=%d (explicit=%d) | handoffs=%d/%d | dirty=%d | verify=%d (0 violations)%n",
                    mode, soakTotalMs, engine.table.size(), engine.metrics.splits.sum(), explicitSplits,
                    handoffRan.get(), postedCount, dirtyExecuted.get(), verifyCount + 1);
            System.out.printf(Locale.ROOT,
                    "  driver.tick latency: avg=%.1f us | p50=%.1f us | p95=%.1f us | p99=%.1f us | max=%.1f us%n",
                    avgUs, p50Us, p95Us, p99Us, maxUs);
            System.out.println("  metrics: " + engine.metrics.snapshot());
        }
    }

    private static void runBenchmarks(boolean multiThread) {
        RegionEngine.MULTI_THREAD_ENABLED = multiThread;
        String mode = multiThread ? "MULTI_THREAD" : "MAIN_THREAD";
        System.out.println("--- " + mode + " ---");

        // 1. registerChunk (2000 chunks)
        {
            RegionEngine engine = new RegionEngine();
            long t0 = System.nanoTime();
            for (int i = 0; i < 2000; i++) {
                engine.registerChunk(ChunkPos.asLong(i, 0));
            }
            long dt = System.nanoTime() - t0;
            printThroughput("registerChunk x2000", 2000, dt);
        }

        // 2. requestLink NEAR + settle merge (1000 chunks -> 1 region)
        {
            RegionEngine engine = new RegionEngine();
            RegionSplit split = new RegionSplit(engine);
            RegionDriver driver = new RegionDriver(engine, split, pos -> {});
            driver.tick(1L);
            long anchor = ChunkPos.asLong(0, 0);
            engine.registerChunk(anchor);
            for (int i = 1; i < 1000; i++) {
                engine.registerChunk(ChunkPos.asLong(i, 0));
            }
            long t0 = System.nanoTime();
            for (int i = 1; i < 1000; i++) {
                engine.requestLink(anchor, ChunkPos.asLong(i, 0), EdgeLevel.NEAR);
            }
            driver.tick(2L);
            driver.tick(3L);
            long dt = System.nanoTime() - t0;
            printThroughput("merge 1000 chunks (requestLink+tick)", 1000, dt);
        }

        // 3. requestLink at cap -> BRIDGE_LINKED (1000 calls)
        {
            RegionEngine engine = new RegionEngine();
            RegionSplit split = new RegionSplit(engine);
            RegionDriver driver = new RegionDriver(engine, split, pos -> {});
            driver.tick(1L);
            long a0 = ChunkPos.asLong(0, 0);
            long b0 = ChunkPos.asLong(0, 50);
            engine.registerChunk(a0);
            engine.registerChunk(b0);
            int sizeA = RegionEngine.MAX_NEAR_CHUNKS - 48;
            for (int i = 1; i < sizeA; i++) {
                long ck = ChunkPos.asLong(i, 0);
                engine.registerChunk(ck);
                engine.requestLink(a0, ck, EdgeLevel.NEAR);
            }
            for (int i = 1; i < 100; i++) {
                long ck = ChunkPos.asLong(i, 50);
                engine.registerChunk(ck);
                engine.requestLink(b0, ck, EdgeLevel.NEAR);
            }
            driver.tick(2L);
            driver.tick(3L);

            long[] lat = new long[1000];
            long t0 = System.nanoTime();
            for (int i = 0; i < 1000; i++) {
                long s = System.nanoTime();
                RegionEngine.LinkResult res = engine.requestLink(a0, b0, EdgeLevel.NEAR);
                lat[i] = System.nanoTime() - s;
                if (res != RegionEngine.LinkResult.BRIDGE_LINKED) {
                    throw new AssertionError("Expected BRIDGE_LINKED, got " + res);
                }
            }
            long dt = System.nanoTime() - t0;
            printLatency("BRIDGE_LINKED check x1000", 1000, dt, lat);
        }

        // 4. gate.post + driver drain (10,000 cross-region handoffs)
        {
            RegionEngine engine = new RegionEngine();
            RegionSplit split = new RegionSplit(engine);
            RegionDriver driver = new RegionDriver(engine, split, pos -> {});
            RegionGate gate = new RegionGate(engine);
            driver.tick(1L);
            long a = ChunkPos.asLong(0, 0);
            long b = ChunkPos.asLong(1, 0);
            engine.registerChunk(a);
            engine.registerChunk(b);
            AtomicInteger count = new AtomicInteger();

            long t0 = System.nanoTime();
            for (int i = 0; i < 10_000; i++) {
                long target = (i & 1) == 0 ? a : b;
                gate.post(new Handoff() {
                    @Override
                    public long chunkKey() {
                        return target;
                    }

                    @Override
                    public void run(Region owner) {
                        count.incrementAndGet();
                    }
                });
            }
            driver.tick(2L);
            long dt = System.nanoTime() - t0;
            if (count.get() != 10_000) {
                throw new AssertionError("Expected 10000 handoffs, got " + count.get());
            }
            printThroughput("gate.post + drain x10000", 10_000, dt);
        }

        // 5. gate.atomic same-region fast path (10,000 calls)
        {
            RegionEngine engine = new RegionEngine();
            RegionSplit split = new RegionSplit(engine);
            RegionDriver driver = new RegionDriver(engine, split, pos -> {});
            RegionGate gate = new RegionGate(engine);
            driver.tick(1L);
            long a = ChunkPos.asLong(0, 0);
            long b = ChunkPos.asLong(1, 0);
            engine.registerChunk(a);
            engine.registerChunk(b);
            engine.requestLink(a, b, EdgeLevel.NEAR);
            driver.tick(2L);

            long[] fp = new long[]{a, b};
            long[] lat = new long[10_000];
            long t0 = System.nanoTime();
            for (int i = 0; i < 10_000; i++) {
                long s = System.nanoTime();
                RegionGate.AtomicStatus st = gate.atomic(i, fp);
                lat[i] = System.nanoTime() - s;
                if (st != RegionGate.AtomicStatus.RUN) {
                    throw new AssertionError("Expected RUN, got " + st);
                }
            }
            long dt = System.nanoTime() - t0;
            printLatency("gate.atomic same-region x10000", 10_000, dt, lat);
        }

        // 6. splitIntoTwoRegions (256 chunks -> 2x128)
        {
            RegionEngine engine = new RegionEngine();
            RegionSplit split = new RegionSplit(engine);
            RegionDriver driver = new RegionDriver(engine, split, pos -> {});
            driver.tick(1L);
            long anchor = ChunkPos.asLong(0, 0);
            engine.registerChunk(anchor);
            for (int i = 1; i < 256; i++) {
                long ck = ChunkPos.asLong(i, 0);
                engine.registerChunk(ck);
                engine.requestLink(anchor, ck, EdgeLevel.NEAR);
            }
            driver.tick(2L);
            Region r = engine.chunkIndex.regionOf(anchor);
            long splitTick = r.createdTick + RegionSplit.MIN_REGION_AGE_TICKS + 1;
            r.lastUpdateTick = splitTick - 1;
            driver.tick(splitTick);

            long t0 = System.nanoTime();
            boolean ok = split.splitIntoTwoRegions(r, splitTick);
            long dt = System.nanoTime() - t0;
            if (!ok) {
                throw new AssertionError("splitIntoTwoRegions 256 chunks failed");
            }
            System.out.printf(Locale.ROOT, "  %-38s: %.2f us%n", "splitIntoTwoRegions (256 chunks)", dt / 1_000.0);
        }
    }

    private static void printThroughput(String label, int ops, long totalNs) {
        double totalMs = totalNs / 1_000_000.0;
        double nsPerOp = (double) totalNs / ops;
        double opsPerSec = ops / (totalNs / 1_000_000_000.0);
        System.out.printf(Locale.ROOT, "  %-38s: %.2f ms total | %.0f ns/op | %,.0f ops/s%n",
                label, totalMs, nsPerOp, opsPerSec);
    }

    private static void printLatency(String label, int ops, long totalNs, long[] latNs) {
        Arrays.sort(latNs);
        double totalMs = totalNs / 1_000_000.0;
        double avgNs = avg(latNs);
        long p50 = percentile(latNs, 50);
        long p95 = percentile(latNs, 95);
        long p99 = percentile(latNs, 99);
        long max = latNs[latNs.length - 1];
        System.out.printf(Locale.ROOT,
                "  %-38s: %.2f ms | avg=%.0f ns | p50=%d ns | p95=%d ns | p99=%d ns | max=%d ns%n",
                label, totalMs, avgNs, p50, p95, p99, max);
    }

    private static double avg(long[] sorted) {
        long sum = 0;
        for (long v : sorted) {
            sum += v;
        }
        return (double) sum / sorted.length;
    }

    private static long percentile(long[] sorted, int pct) {
        int idx = Math.min(sorted.length - 1, Math.max(0, (int) Math.ceil(pct / 100.0 * sorted.length) - 1));
        return sorted[idx];
    }
}
