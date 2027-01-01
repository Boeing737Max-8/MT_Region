package Thanhhoa.mt_region.test;

import Thanhhoa.mt_region.api.MtRegionApi;
import Thanhhoa.mt_region.core.gate.BlockWrite;
import Thanhhoa.mt_region.core.gate.Handoff;
import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.link.LinkKind;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionDiagnostics;
import Thanhhoa.mt_region.core.region.RegionDriver;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.core.region.RegionScheduler;
import Thanhhoa.mt_region.core.region.RegionSplit;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Kiểm thử các thay đổi trong patch mới:
 * 1. RegionGate.post trả về boolean chính xác (false khi chunk chưa đăng ký, true khi đã đăng ký) + BlockWrite.
 * 2. RegionScheduler.heaviestFirst sắp xếp bản sao theo trọng số giảm dần mà không làm biến đổi batch gốc.
 * 3. EngineHandoffs (tách từ RegionEngine) vẫn giữ nguyên hành vi gộp, cạnh, unload và 0 vi phạm bất biến.
 * 4. MtRegionApi.declareParallel không ném lỗi với đầu vào hợp lệ/null/rỗng.
 */
public final class PatchBehaviorAndAclTest {
    public static void main(String[] args) {
        try {
            RegionEngine.MULTI_THREAD_ENABLED = true;
            testGatePostBooleanAndBlockWrite();
            testSchedulerHeaviestFirst();
            testEngineHandoffsLifecycle();
            testDeclareParallelSafety();
            testInStageHopCapStopsAtFour();
            testInStageSingleWorkerPerRegionAndNoLostWakeup();
            testInStageWakeupDoesNotRerunPhaseBody();
            testEmaWorkScoreOrdering();
            testInTransitMergeSplitAndUnloadLifecycle();
            testShardedIndexBatchCoversAllItemsOnce();
            // [TEMP DISABLED] Hotspot Sharding đang tạm comment trong RegionDriver
            // testShardedScheduledWorkInStagePre();
            testLevelSnapshotLocalIsolation();
            System.out.println("[PASS] All PatchBehaviorAndAclTest cases passed.");
        } finally {
            RegionEngine.MULTI_THREAD_ENABLED = false;
        }
    }

    private static void testGatePostBooleanAndBlockWrite() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        RegionGate gate = new RegionGate(engine);

        driver.tick(1L);

        long unregisteredChunk = ChunkPos.asLong(99, 99);
        AtomicBoolean ranUnregistered = new AtomicBoolean(false);
        boolean sentUnregistered = gate.post(unregisteredChunk, new BlockWrite(unregisteredChunk, () -> ranUnregistered.set(true)));
        check(!sentUnregistered, "post tới chunk chưa đăng ký phải trả về false");
        check(!ranUnregistered.get(), "task gửi tới chunk chưa đăng ký không được tự chạy");

        long registeredChunk = ChunkPos.asLong(1, 2);
        engine.registerChunk(registeredChunk, null);
        AtomicBoolean ranRegistered = new AtomicBoolean(false);
        boolean sentRegistered = gate.post(registeredChunk, new BlockWrite(registeredChunk, () -> ranRegistered.set(true)));
        check(sentRegistered, "post tới chunk đã đăng ký phải trả về true");

        driver.tick(2L);
        check(ranRegistered.get(), "BlockWrite đã gửi phải được thực thi sau driver.tick");
    }

    private static void testSchedulerHeaviestFirst() {
        Region light = new Region(1L, ChunkPos.asLong(0, 0));
        light.scheduledWork().add(() -> {});

        Region medium = new Region(2L, ChunkPos.asLong(1, 0));
        for (int i = 0; i < 4; i++) {
            medium.blockEntityTickQueue.add(null);
        }

        Region heavy = new Region(3L, ChunkPos.asLong(2, 0));
        for (int i = 0; i < 5; i++) {
            heavy.entityTickQueue.add(null);
        }

        List<Region> original = new ArrayList<>(List.of(light, medium, heavy));

        // Khi batch.size() <= workers: giữ nguyên thứ tự gốc
        List<Region> same = RegionScheduler.heaviestFirst(original, 4);
        check(same.get(0) == light && same.get(2) == heavy, "Khi batch <= workers phải giữ nguyên thứ tự");

        // Khi batch.size() > workers: trả bản sao sắp xếp nặng trước, list gốc không đổi
        List<Region> sorted = RegionScheduler.heaviestFirst(original, 2);
        check(sorted != original, "heaviestFirst phải trả về bản sao mới khi có sắp xếp");
        check(sorted.get(0) == heavy && sorted.get(1) == medium && sorted.get(2) == light,
                "Thứ tự phải là heavy -> medium -> light");
        check(original.get(0) == light && original.get(2) == heavy, "Danh sách gốc của caller không được thay đổi");
    }

    private static void testEngineHandoffsLifecycle() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        RegionGate gate = new RegionGate(engine);

        long tick = 1L;
        driver.tick(tick++);

        long c1 = ChunkPos.asLong(10, 10);
        long c2 = ChunkPos.asLong(11, 10);
        engine.registerChunk(c1, null);
        engine.registerChunk(c2, null);

        var res = gate.declareLink(c1, c2, LinkKind.SAME_REGION, "test-owner");
        check(res != Thanhhoa.mt_region.core.gate.RegionGate.DeclareStatus.REFUSED, "declareLink không nên bị REFUSED với 2 chunk");

        AtomicInteger counter = new AtomicInteger();
        gate.post(c1, new BlockWrite(c1, counter::incrementAndGet));
        gate.post(c2, new BlockWrite(c2, counter::incrementAndGet));

        for (int i = 0; i < 5; i++) {
            driver.tick(tick++);
        }
        check(counter.get() == 2, "Cả 2 BlockWrite phải chạy xong, thực tế: " + counter.get());

        // Test UnloadHandoff qua requestUnload
        engine.requestUnload(c2);
        for (int i = 0; i < 3; i++) {
            driver.tick(tick++);
        }
        check(engine.chunkIndex.getEntry(c2) == null, "Chunk c2 phải được unload sạch");

        List<String> violations = RegionDiagnostics.verify(engine);
        check(violations.isEmpty(), "Không được có vi phạm bất biến, thực tế: " + violations);

        driver.shutdown();
    }

    private static void testDeclareParallelSafety() {
        MtRegionApi.declareParallel(null);
        MtRegionApi.declareParallel("");
        MtRegionApi.declareParallel("   ");

        // Auto-blacklist mặc định: mod lạ chưa khai luôn bị blacklist, minecraft luôn được phép
        check(MtRegionApi.isBlacklisted("some_unknown_mod"), "Mod lạ mặc định phải bị auto-blacklist");
        check(!MtRegionApi.isParallelAllowed("some_unknown_mod"), "Mod lạ mặc định không được chạy song song");
        check(MtRegionApi.isParallelAllowed("minecraft"), "minecraft phải luôn được chạy song song");

        // Blacklist tường minh không chặn minecraft và luôn thắng declareParallel
        MtRegionApi.blacklistMod("minecraft");
        check(MtRegionApi.isParallelAllowed("minecraft"), "minecraft không được phép bị blacklist");

        MtRegionApi.declareParallel("custom_test_mod");
        check(MtRegionApi.isParallelAllowed("custom_test_mod"), "declareParallel phải cho phép mod khi chưa bị blacklist");

        MtRegionApi.blacklistMod("custom_test_mod");
        check(MtRegionApi.isBlacklisted("custom_test_mod"), "blacklistMod phải chặn được mod đã declareParallel");
        MtRegionApi.declareParallel("custom_test_mod");
        check(!MtRegionApi.isParallelAllowed("custom_test_mod"), "blacklistMod phải luôn thắng declareParallel gọi lại sau");

        // MekanismCompat: chỉ mở riêng cho mekanism chạy trên worker (các mod lạ khác vẫn auto-blacklist)
        check(Thanhhoa.mt_region.compat.MekanismCompat.MOD_ID.equals("mekanism"), "MekanismCompat chỉ phục vụ mekanism");
        Thanhhoa.mt_region.compat.MekanismCompat.install();
        Thanhhoa.mt_region.compat.MekanismCompat.install();
        check(MtRegionApi.isParallelAllowed("mekanism") == Thanhhoa.mt_region.compat.MekanismCompat.isWorkerEnabled(),
                "mekanism phải chạy được trên worker theo cờ mekanismWorker");
        check(MtRegionApi.isBlacklisted("other_random_mod"), "Mọi mod ngoài khác vẫn phải auto-blacklist về Main");

        // World Update chạy ngay khi gọi từ Main (level == null / engine chưa live)
        AtomicBoolean worldUpdated = new AtomicBoolean(false);
        MtRegionApi.queueWorldUpdate(null, () -> worldUpdated.set(true));
        check(worldUpdated.get(), "queueWorldUpdate trên Main phải thực thi ngay");
        check(MtRegionApi.API_VERSION >= 2, "API_VERSION phải >= 2");

        // Cầu chì (circuit breaker): lỗi đủ ngưỡng -> tự ngắt về Main; không bao giờ ngắt minecraft
        MtRegionApi.declareParallel("fuse_test_mod");
        check(MtRegionApi.isParallelAllowed("fuse_test_mod"), "fuse_test_mod phải được phép chạy trước khi ngắt cầu chì");
        for (int i = 0; i < Thanhhoa.mt_region.core.gate.ModAcl.FUSE_THRESHOLD - 1; i++) {
            check(!Thanhhoa.mt_region.core.gate.ModAcl.recordWorkerFailure("fuse_test_mod", new RuntimeException("err")),
                    "Chưa đủ ngưỡng chưa được ngắt cầu chì");
        }
        check(Thanhhoa.mt_region.core.gate.ModAcl.recordWorkerFailure("fuse_test_mod", new RuntimeException("err")),
                "Đủ ngưỡng phải ngắt cầu chì");
        check(Thanhhoa.mt_region.core.gate.ModAcl.isFuseTripped("fuse_test_mod")
                && !MtRegionApi.isParallelAllowed("fuse_test_mod"),
                "Sau khi ngắt cầu chì mod phải bị ép về Main");
        check(!Thanhhoa.mt_region.core.gate.ModAcl.recordWorkerFailure("minecraft", new RuntimeException("err")),
                "Không bao giờ được ngắt cầu chì của minecraft");
        Thanhhoa.mt_region.core.gate.ModAcl.resetFuse("fuse_test_mod");
    }

    /**
     * Kiểm tra trần MAX_IN_STAGE_HOPS = 4:
     * chuỗi inStage nhảy qua lại 1 -> 2 -> 3 -> 4 -> 5 -> 6 phải dừng sau hop 4 trong STAGE_PRE,
     * hop 5 & 6 chỉ chạy ở lượt sau (STAGE_POST / tick), tránh ping-pong vô hạn treo barrier.
     */
    private static void testInStageHopCapStopsAtFour() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        RegionGate gate = new RegionGate(engine);

        long cA = ChunkPos.asLong(0, 0);
        long cB = ChunkPos.asLong(5, 5);
        engine.registerChunk(cA, null);
        engine.registerChunk(cB, null);
        driver.tick(1L);

        AtomicInteger maxHopInPre = new AtomicInteger(0);
        AtomicInteger totalRuns = new AtomicInteger(0);

        class PingPong implements Handoff {
            final long target;
            final int hop;

            PingPong(long target, int hop) {
                this.target = target;
                this.hop = hop;
            }

            @Override
            public long chunkKey() {
                return target;
            }

            @Override
            public boolean inStage() {
                return true;
            }

            @Override
            public int hop() {
                return hop;
            }

            @Override
            public void run(Region owner) {
                totalRuns.incrementAndGet();
                maxHopInPre.accumulateAndGet(hop, Math::max);
                if (hop < 6) {
                    long nextTarget = (target == cA) ? cB : cA;
                    gate.post(nextTarget, new PingPong(nextTarget, hop + 1));
                }
            }
        }

        gate.post(cA, new PingPong(cA, 1));
        driver.runStage(RegionDriver.STAGE_PRE);

        check(maxHopInPre.get() == RegionEngine.MAX_IN_STAGE_HOPS,
                "STAGE_PRE phải chạy tới đúng hop=" + RegionEngine.MAX_IN_STAGE_HOPS + ", thực tế=" + maxHopInPre.get());
        check(totalRuns.get() == 4, "STAGE_PRE chỉ được chạy 4 hop đầu, thực tế=" + totalRuns.get());

        // Hop 5 nằm ở inbox sang STAGE_POST (từ hop 5 đẻ hop 6 với hop=6 > 4 nên hop 6 sang tick/pass kế tiếp)
        driver.runStage(RegionDriver.STAGE_POST);
        check(totalRuns.get() == 5, "STAGE_POST phải chạy hop 5, thực tế=" + totalRuns.get());

        driver.tick(2L);
        check(totalRuns.get() == 6, "Sau driver.tick(2) phải chạy nốt hop 6, thực tế=" + totalRuns.get());
        driver.shutdown();
    }

    /**
     * 8 region gửi nhiều cặp ReadWithReply chéo nhau cùng lúc trong STAGE_PRE:
     * - Không region nào bị >= 2 worker chạy đồng thời (concurrency <= 1).
     * - Không mất wakeup: 100% reply nhận đủ ngay sau STAGE_PRE.
     */
    private static void testInStageSingleWorkerPerRegionAndNoLostWakeup() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        RegionGate gate = new RegionGate(engine);

        int count = 8;
        long[] chunks = new long[count];
        for (int i = 0; i < count; i++) {
            chunks[i] = ChunkPos.asLong(i * 4, i * 4);
            engine.registerChunk(chunks[i], null);
        }
        driver.tick(1L);

        ConcurrentHashMap<Long, AtomicInteger> activePerRegion = new ConcurrentHashMap<>();
        AtomicInteger maxConcurrency = new AtomicInteger(0);
        int pairs = count * 4;
        AtomicReferenceArray<String> replies = new AtomicReferenceArray<>(pairs);

        for (int p = 0; p < pairs; p++) {
            final int idx = p;
            final long from = chunks[p % count];
            final long to = chunks[(p + 1 + (p / count)) % count];
            gate.post(from, new Handoff() {
                @Override
                public long chunkKey() {
                    return from;
                }

                @Override
                public void run(Region ownerFrom) {
                    AtomicInteger c1 = activePerRegion.computeIfAbsent(ownerFrom.id, k -> new AtomicInteger());
                    maxConcurrency.accumulateAndGet(c1.incrementAndGet(), Math::max);
                    try {
                        gate.requestRead(to, from, ownerTo -> {
                            AtomicInteger c2 = activePerRegion.computeIfAbsent(ownerTo.id, k -> new AtomicInteger());
                            maxConcurrency.accumulateAndGet(c2.incrementAndGet(), Math::max);
                            try {
                                return "R" + idx + "@" + ownerTo.id;
                            } finally {
                                c2.decrementAndGet();
                            }
                        }, val -> replies.set(idx, val));
                    } finally {
                        c1.decrementAndGet();
                    }
                }
            });
        }

        driver.runStage(RegionDriver.STAGE_PRE);

        check(maxConcurrency.get() == 1, "Mỗi region tại một thời điểm chỉ tối đa 1 worker chạy, thực tế=" + maxConcurrency.get());
        for (int p = 0; p < pairs; p++) {
            check(replies.get(p) != null && replies.get(p).startsWith("R" + p + "@"),
                    "Thiếu reply tại cặp " + p + ": " + replies.get(p));
        }
        check(RegionDiagnostics.verify(engine).isEmpty(), "Không được có vi phạm bất biến sau burst ReadWithReply");
        driver.shutdown();
    }

    /**
     * Khi region bị đánh thức lại trong cùng stage (RERUN / scheduleInStage), phần scheduled/phase
     * không được chạy lặp lần thứ 2.
     */
    private static void testInStageWakeupDoesNotRerunPhaseBody() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        RegionGate gate = new RegionGate(engine);

        long cA = ChunkPos.asLong(20, 0);
        long cB = ChunkPos.asLong(25, 0);
        engine.registerChunk(cA, null);
        engine.registerChunk(cB, null);
        driver.tick(1L);

        Region rA = engine.chunkIndex.regionOf(cA);
        AtomicInteger scheduledCount = new AtomicInteger(0);
        AtomicBoolean gotReply = new AtomicBoolean(false);

        engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, rA);
        rA.scheduledWork().add(() -> {
            scheduledCount.incrementAndGet();
            gate.requestRead(cB, cA, ownerB -> Boolean.TRUE, gotReply::set);
        });

        driver.runStage(RegionDriver.STAGE_PRE);

        check(scheduledCount.get() == 1, "scheduledWork chỉ được chạy đúng 1 lần dù bị đánh thức lại, thực tế=" + scheduledCount.get());
        check(gotReply.get(), "reply phải về ngay trong STAGE_PRE");
        driver.shutdown();
    }

    /**
     * Kiểm tra recordWorkNanos (EMA) và heaviestFirst ưu tiên region có lịch sử nặng hơn khi queue bằng nhau.
     */
    private static void testEmaWorkScoreOrdering() {
        Region fast = new Region(10L, ChunkPos.asLong(0, 0));
        fast.entityTickQueue.add(null);
        fast.recordWorkNanos(100_000L); // 0.1ms

        Region slow = new Region(11L, ChunkPos.asLong(1, 0));
        slow.entityTickQueue.add(null);
        slow.recordWorkNanos(20_000_000L); // 20ms
        check(slow.emaWorkNanos == 20_000_000L, "Lần đầu recordWorkNanos phải gán thẳng giá trị");
        slow.recordWorkNanos(20_000_000L);
        check(slow.emaWorkNanos == 20_000_000L, "EMA ổn định khi đầu vào không đổi");

        List<Region> batch = List.of(fast, slow);
        List<Region> ordered = RegionScheduler.heaviestFirst(batch, 1);
        check(ordered.get(0) == slow && ordered.get(1) == fast,
                "heaviestFirst phải xếp region nặng lịch sử (slow) trước region nhẹ (fast)");
    }

    /**
     * Kiểm tra vòng đời Region.inTransit qua gộp (AbsorbBatchHandoff), tách (RegionSplit), và unload.
     */
    private static void testInTransitMergeSplitAndUnloadLifecycle() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        RegionGate gate = new RegionGate(engine);

        long tick = 1L;
        driver.tick(tick++);

        long c1 = ChunkPos.asLong(30, 30);
        long c2 = ChunkPos.asLong(31, 30);
        engine.registerChunk(c1, null);
        engine.registerChunk(c2, null);

        Region r1 = engine.chunkIndex.regionOf(c1);
        Region r2 = engine.chunkIndex.regionOf(c2);
        long id1 = r1.putInTransit(c1, null);
        long id2 = r2.putInTransit(c2, null);

        // Gộp c1 và c2 -> inTransit phải đi theo sang region thắng
        gate.declareLink(c1, c2, LinkKind.SAME_REGION, "transit-owner");
        for (int i = 0; i < 4; i++) {
            driver.tick(tick++);
        }
        Region merged = engine.chunkIndex.regionOf(c1);
        check(merged == engine.chunkIndex.regionOf(c2), "c1 và c2 phải nằm chung region sau khi gộp");
        check(merged.inTransit.containsKey(id1) && merged.inTransit.containsKey(id2),
                "Cả 2 mục inTransit phải được chuyển sang region sau gộp");

        // Tách đôi -> qua MIN_REGION_AGE_TICKS để splitIntoTwoRegions tách được c1 và c2
        tick += 100L;
        gate.removeLink(c1, c2, "transit-owner");
        driver.tick(tick++);
        if (engine.chunkIndex.regionOf(c1) == engine.chunkIndex.regionOf(c2)) {
            boolean splitOk = split.splitIntoTwoRegions(engine.chunkIndex.regionOf(c1), tick++);
            check(splitOk, "splitIntoTwoRegions phải tách được c1 và c2");
        }
        Region after1 = engine.chunkIndex.regionOf(c1);
        Region after2 = engine.chunkIndex.regionOf(c2);
        check(after1 != after2, "c1 và c2 phải tách thành 2 region");
        check(after1.inTransit.containsKey(id1) && !after1.inTransit.containsKey(id2),
                "id1 phải về region của c1 sau khi tách");
        check(after2.inTransit.containsKey(id2) && !after2.inTransit.containsKey(id1),
                "id2 phải về region của c2 sau khi tách");

        // Unload c2 -> mục inTransit của c2 phải được dọn sạch
        engine.requestUnload(c2);
        for (int i = 0; i < 3; i++) {
            driver.tick(tick++);
        }
        check(after2.inTransit == null || !after2.inTransit.containsKey(id2), "inTransit của chunk bị unload phải được dọn");
        check(after1.removeInTransit(id1) != null, "inTransit của c1 vẫn còn và remove được");
        check(RegionDiagnostics.verify(engine).isEmpty(), "Không được có vi phạm bất biến");
        driver.shutdown();
    }

    /**
     * Kiểm tra runShardedIndexBatch chia đều hotspot lớn (vd: 3000 entity) cho nhiều worker,
     * mỗi index [0, total) chạy đúng 1 lần duy nhất.
     */
    private static void testShardedIndexBatchCoversAllItemsOnce() {
        RegionEngine engine = new RegionEngine();
        RegionScheduler scheduler = new RegionScheduler(engine, r -> {}, 4);
        try {
            int total = 3000;
            AtomicIntegerArray counts = new AtomicIntegerArray(total);
            var threadsSeen = ConcurrentHashMap.newKeySet();
            scheduler.runShardedIndexBatch(total, idx -> {
                counts.incrementAndGet(idx);
                threadsSeen.add(Thread.currentThread().getName());
            });
            for (int i = 0; i < total; i++) {
                check(counts.get(i) == 1, "Index " + i + " phải chạy đúng 1 lần, thực tế=" + counts.get(i));
            }
            check(threadsSeen.size() >= 2, "Hotspot 3000 phần tử phải được chia cho nhiều worker, thực tế=" + threadsSeen.size());
        } finally {
            scheduler.shutdown();
        }
    }

    /**
     * Kiểm tra sharding cho scheduledWork (>= 64) trong STAGE_PRE:
     * mọi task chạy đủ 1 lần trên nhiều worker và markDirty đồng bộ an toàn.
     */
    private static void testShardedScheduledWorkInStagePre() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});

        long c = ChunkPos.asLong(7, 7);
        engine.registerChunk(c, null);
        driver.tick(1L);

        Region r = engine.chunkIndex.regionOf(c);
        int total = 128;
        AtomicIntegerArray hits = new AtomicIntegerArray(total);
        var threadsSeen = ConcurrentHashMap.newKeySet();

        engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, r);
        for (int i = 0; i < total; i++) {
            final int idx = i;
            r.scheduledWork().add(() -> {
                hits.incrementAndGet(idx);
                threadsSeen.add(Thread.currentThread().getName());
                engine.markDirty(net.minecraft.core.BlockPos.asLong((7 << 4) + (idx & 15), 64, (7 << 4) + ((idx >> 4) & 15)));
            });
        }

        driver.runStage(RegionDriver.STAGE_PRE);

        for (int i = 0; i < total; i++) {
            check(hits.get(i) == 1, "Scheduled task " + i + " phải chạy đúng 1 lần, thực tế=" + hits.get(i));
        }
        check(threadsSeen.size() >= 2, "Scheduled hotspot 128 task phải chia cho >= 2 worker, thực tế=" + threadsSeen.size());
        check(r.scheduledWork().isEmpty(), "scheduledWork phải được dọn sạch sau stage");
        check(!r.entitySharded, "cờ sharded phải được trả về false sau stage");
        check(RegionDiagnostics.verify(engine).isEmpty(), "Không được có vi phạm bất biến");
        driver.shutdown();
    }

    private static void testLevelSnapshotLocalIsolation() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        long c0 = ChunkPos.asLong(0, 0);
        long c1 = ChunkPos.asLong(2, 0);
        engine.registerChunk(c0, null);
        engine.registerChunk(c1, null);
        driver.tick(1L);

        Region r0 = engine.chunkIndex.regionOf(c0);
        Region r1 = engine.chunkIndex.regionOf(c1);
        AtomicBoolean r0SawClean = new AtomicBoolean(false);
        AtomicBoolean r1SawOwn = new AtomicBoolean(false);

        r0.scheduledWork().add(() -> {
            Thanhhoa.mt_region.core.region.LevelSnapshotLocal.setCapturing(null, true);
            r0SawClean.set(Thanhhoa.mt_region.core.region.LevelSnapshotLocal.isCapturing(null)
                    && Thanhhoa.mt_region.core.region.LevelSnapshotLocal.getCaptured(null).isEmpty());
            Thanhhoa.mt_region.core.region.LevelSnapshotLocal.setCapturing(null, false);
        });
        r1.scheduledWork().add(() -> {
            // Worker r1 không bị ảnh hưởng bởi trạng thái capturing của worker r0
            boolean initial = Thanhhoa.mt_region.core.region.LevelSnapshotLocal.isCapturing(null);
            Thanhhoa.mt_region.core.region.LevelSnapshotLocal.setRestoring(null, true);
            boolean restoring = Thanhhoa.mt_region.core.region.LevelSnapshotLocal.isRestoring(null);
            Thanhhoa.mt_region.core.region.LevelSnapshotLocal.setRestoring(null, false);
            r1SawOwn.set(!initial && restoring && !Thanhhoa.mt_region.core.region.LevelSnapshotLocal.isRestoring(null));
        });
        engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, r0);
        engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, r1);
        driver.runStage(RegionDriver.STAGE_PRE);
        check(driver.f3Lines().length == 0 || driver.f3Lines().length == 4, "f3Lines trước tick 10 hợp lệ");
        for (int t = 2; t <= 10; t++) {
            driver.tick(t);
        }
        String[] f3 = driver.f3Lines();
        check(f3.length == 4 && f3[0].contains("[MT_Region]") && f3[1].contains("util=") && f3[3].contains("top="),
                "Sau 10 tick phải có 4 dòng thống kê F3: " + java.util.Arrays.toString(f3));

        check(r0SawClean.get(), "LevelSnapshotLocal trên worker r0 phải hoạt động độc lập");
        check(r1SawOwn.get(), "LevelSnapshotLocal trên worker r1 phải cô lập theo từng thread");
        driver.shutdown();
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }
}
