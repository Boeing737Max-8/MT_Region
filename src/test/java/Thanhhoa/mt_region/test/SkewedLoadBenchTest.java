package Thanhhoa.mt_region.test;

import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionDiagnostics;
import Thanhhoa.mt_region.core.region.RegionDriver;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.core.region.RegionSplit;
import net.minecraft.world.level.ChunkPos;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Benchmark tải lệch pha (Straggler):
 * So sánh MAIN_THREAD vs MULTI_THREAD (chế độ 1 region = 1 worker) dưới 3 kịch bản cùng tổng tải (~3,300 đơn vị/tick):
 * 1. Lệch cực đoan (1 hotspot 3,000 + 15 chunk nhẹ 20): mô phỏng 3,000 ong/villager dồn 1 chunk.
 * 2. Lệch 2 điểm nóng (2 hotspot 1,500 + 30 chunk nhẹ 20): mô phỏng 2 cụm farm/làng lớn.
 * 3. Phân tán đều (16 chunk x 206): mốc đối chiếu khi tải trải đều ra các region.
 */
public final class SkewedLoadBenchTest {
    private static final int BENCH_TICKS = 20;
    private static final long WORK_NS_PER_UNIT = 6_000L; // ~6 us mỗi đơn vị (gần với 1 entity AI tick nhẹ)

    public static void main(String[] args) {
        try {
            // Warmup JIT
            runScenario("WARMUP", false, new int[]{200, 50, 50, 50}, 4, false);
            runScenario("WARMUP", true, new int[]{200, 50, 50, 50}, 4, false);

            System.out.println("============================================================");
            System.out.println("STRAGGLER / SKEWED LOAD BENCHMARK (" + BENCH_TICKS + " ticks/case)");
            System.out.println("============================================================");

            int[] severeSkew = makeLoads(16, 1, 3000, 20);      // 1x3000 + 15x20 = 3300
            int[] twoHotspots = makeLoads(32, 2, 1500, 10);     // 2x1500 + 30x10 = 3300
            int[] balanced = makeLoads(16, 16, 206, 0);         // 16x206 = 3296

            benchPair("1. SEVERE STRAGGLER (1x3000 + 15x20)", severeSkew);
            benchPair("2. TWO HOTSPOTS     (2x1500 + 30x10)", twoHotspots);
            benchPair("3. BALANCED         (16x206)", balanced);

            System.out.println("[PASS] SkewedLoadBenchTest completed with 0 violations.");
        } finally {
            RegionEngine.MULTI_THREAD_ENABLED = false;
        }
    }

    private static int[] makeLoads(int regions, int hotCount, int hotUnits, int coldUnits) {
        int[] loads = new int[regions];
        for (int i = 0; i < regions; i++) {
            loads[i] = (i < hotCount) ? hotUnits : coldUnits;
        }
        return loads;
    }

    private static void benchPair(String label, int[] loads) {
        System.out.println();
        System.out.println("--- " + label + " ---");
        double mainMs = runScenario(label, false, loads, BENCH_TICKS, true);
        double multiMs = runScenario(label, true, loads, BENCH_TICKS, true);
        System.out.printf(Locale.ROOT, "  => Speedup (Main / Multi): %.2fx%n", mainMs / Math.max(0.001, multiMs));
    }

    private static double runScenario(String label, boolean multiThread, int[] loads, int ticks, boolean report) {
        RegionEngine.MULTI_THREAD_ENABLED = multiThread;
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});

        long[] chunks = new long[loads.length];
        int totalPerTick = 0;
        for (int i = 0; i < loads.length; i++) {
            chunks[i] = ChunkPos.asLong(i * 2, 0); // cách nhau để không bao giờ gộp
            engine.registerChunk(chunks[i], null);
            totalPerTick += loads[i];
        }

        driver.tick(1L);

        AtomicInteger executed = new AtomicInteger();
        long[] stageNs = new long[ticks];
        long totalStart = System.nanoTime();

        for (int t = 1; t <= ticks; t++) {
            long t0 = System.nanoTime();
            if (!multiThread) {
                for (int i = 0; i < loads.length; i++) {
                    int count = loads[i];
                    for (int k = 0; k < count; k++) {
                        burnNanos(WORK_NS_PER_UNIT);
                        executed.incrementAndGet();
                    }
                }
                driver.tick(t + 1L);
            } else {
                for (int i = 0; i < loads.length; i++) {
                    int count = loads[i];
                    if (count <= 0) {
                        continue;
                    }
                    Region r = engine.chunkIndex.regionOf(chunks[i]);
                    for (int k = 0; k < count; k++) {
                        r.scheduledWork().add(() -> {
                            burnNanos(WORK_NS_PER_UNIT);
                            executed.incrementAndGet();
                        });
                    }
                    engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, r);
                }
                driver.runStage(RegionDriver.STAGE_PRE);
                driver.tick(t + 1L);
            }
            stageNs[t - 1] = System.nanoTime() - t0;
        }

        long totalMs = (System.nanoTime() - totalStart) / 1_000_000L;
        long expected = (long) totalPerTick * ticks;
        if (executed.get() != expected) {
            throw new AssertionError(label + " executed=" + executed.get() + " expected=" + expected);
        }
        List<String> v = RegionDiagnostics.verify(engine);
        if (!v.isEmpty()) {
            throw new AssertionError(label + " violations=" + v);
        }

        if (report) {
            Arrays.sort(stageNs);
            double avgTickMs = Arrays.stream(stageNs).average().orElse(0.0) / 1_000_000.0;
            double p95Ms = stageNs[(int) (stageNs.length * 0.95)] / 1_000_000.0;
            String barrier = engine.metrics.barrierSummary();
            System.out.printf(Locale.ROOT,
                    "  %-12s total=%4d ms | avgTick=%6.2f ms | p95=%6.2f ms | %s%n",
                    multiThread ? "MULTI_THREAD" : "MAIN_THREAD",
                    totalMs, avgTickMs, p95Ms,
                    barrier.isEmpty() ? "BARRIER n=0" : barrier);
        }
        driver.shutdown();
        return totalMs;
    }

    private static void burnNanos(long ns) {
        long deadline = System.nanoTime() + ns;
        while (System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
    }
}
