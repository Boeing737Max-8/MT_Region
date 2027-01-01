package Thanhhoa.mt_region.test;

import Thanhhoa.mt_region.api.DeclaredNetworkAdapter;
import Thanhhoa.mt_region.api.NetworkAdapter;
import Thanhhoa.mt_region.core.region.MultiblockCore;
import Thanhhoa.mt_region.core.region.RegionDiagnostics;
import Thanhhoa.mt_region.core.region.RegionDriver;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.core.region.RegionSplit;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Test độc lập cho framework mạng ống dẫn/dây dẫn ({@link NetworkAdapter}, {@link DeclaredNetworkAdapter},
 * và lõi gom nhóm dùng chung 1 barrier trong {@link MultiblockCore}).
 */
public final class NetworkFrameworkTest {

    public static void main(String[] args) throws Exception {
        testDisjointNetworksRunInParallelInSingleBarrier();
        testOverlappingNetworksRunSequentiallyNoRace();
        testTransitiveChainOverlapMergesAllThree();
        testSingleClusterSkipsBarrierOnMain();
        testUnstableAndEmptyFootprintFallbackToMain();
        testExceptionIsolationAndBorrowedCleanup();
        testDeclaredNetworkAdapterReflectionPaths();
        System.out.println("[PASS] All NetworkFrameworkTest cases passed (7/7).");
    }

    /** 2 mạng tách rời (xa nhau > 2*halo) phải chạy song song thật trong đúng 1 barrier duy nhất. */
    private static void testDisjointNetworksRunInParallelInSingleBarrier() throws Exception {
        clearAdapters();
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        driver.tick(1L);

        long ckA = ChunkPos.asLong(0, 0);
        long ckB = ChunkPos.asLong(20, 0);
        engine.registerChunk(ckA, null);
        engine.registerChunk(ckB, null);

        FakeNetwork netA = new FakeNetwork(List.of(ckA), false);
        FakeNetwork netB = new FakeNetwork(List.of(ckB), false);

        MultiblockCore.register(new FakeNetworkAdapter());
        MultiblockCore core = new MultiblockCore();

        CountDownLatch bothEntered = new CountDownLatch(2);
        AtomicBoolean ranConcurrently = new AtomicBoolean(false);
        Set<String> threads = ConcurrentHashMap.newKeySet();

        long barriersBefore = engine.metrics.barriers.sum();
        Runnable tickA = () -> {
            threads.add(Thread.currentThread().getName());
            bothEntered.countDown();
            try {
                if (bothEntered.await(2, TimeUnit.SECONDS)) {
                    ranConcurrently.set(true);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        };
        Runnable tickB = tickA;

        // TickingBlockEntity không cần BlockEntity thật nếu ta nạp trực tiếp vào map hoặc dùng subclass giả.
        // Vì offer() nhận BlockEntity, ta kiểm tra offer() ở test reflection và nạp Job qua reflection ở test headless.
        offerFake(core, netA, new BlockPos(0, 64, 0), tickA);
        offerFake(core, netB, new BlockPos(20 * 16, 64, 0), tickB);

        core.run(driver, engine);
        long barriersAfter = engine.metrics.barriers.sum();

        check(ranConcurrently.get(), "2 mạng tách rời phải chạy song song cùng lúc trong barrier");
        check(threads.size() >= 2, "2 mạng tách rời phải chạy trên >= 2 worker khác nhau, seen=" + threads);
        check(barriersAfter - barriersBefore == 1L, "Chỉ được tốn đúng 1 barrier, thực tế=" + (barriersAfter - barriersBefore));
        check(RegionDiagnostics.verify(engine).isEmpty(), "Không được có vi phạm bất biến");
        driver.shutdown();
    }

    /** 3 mạng khác loại (điện + nước + khí) cùng chạm 1 máy (halo đè nhau) phải gộp tuần tự, maxActive == 1. */
    private static void testOverlappingNetworksRunSequentiallyNoRace() throws Exception {
        clearAdapters();
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        driver.tick(1L);

        long c0 = ChunkPos.asLong(0, 0);
        long c1 = ChunkPos.asLong(1, 0);
        long c2 = ChunkPos.asLong(2, 0);
        engine.registerChunk(c0, null);
        engine.registerChunk(c1, null);
        engine.registerChunk(c2, null);

        // Cả 3 mạng cùng nới halo 1 chunk -> chạm chung c1 (vị trí máy)
        FakeNetwork energy = new FakeNetwork(List.of(c0), false);
        FakeNetwork fluid = new FakeNetwork(List.of(c1), false);
        FakeNetwork gas = new FakeNetwork(List.of(c2), false);

        MultiblockCore.register(new FakeNetworkAdapter());
        MultiblockCore core = new MultiblockCore();

        AtomicInteger active = new AtomicInteger(0);
        AtomicInteger maxActive = new AtomicInteger(0);
        AtomicInteger count = new AtomicInteger(0);

        Runnable work = () -> {
            int cur = active.incrementAndGet();
            maxActive.accumulateAndGet(cur, Math::max);
            try {
                Thread.sleep(5);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                active.decrementAndGet();
                count.incrementAndGet();
            }
        };

        offerFake(core, energy, new BlockPos(0, 64, 0), work);
        offerFake(core, fluid, new BlockPos(16, 64, 0), work);
        offerFake(core, gas, new BlockPos(32, 64, 0), work);

        long barriersBefore = engine.metrics.barriers.sum();
        core.run(driver, engine);
        long barriersAfter = engine.metrics.barriers.sum();

        check(count.get() == 3, "Cả 3 mạng phải được tick đủ");
        check(maxActive.get() == 1, "3 mạng đụng chung halo phải chạy tuần tự, maxActive=" + maxActive.get());
        check(barriersAfter == barriersBefore, "Sau khi gộp còn 1 cụm duy nhất -> phải skip barrier về Main");
        driver.shutdown();
    }

    /** Chuỗi bắc cầu A - B - C (A không đụng C trực tiếp, nhưng B nối cả 2) phải gộp đủ cả 3 vào 1 job. */
    private static void testTransitiveChainOverlapMergesAllThree() throws Exception {
        clearAdapters();
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        driver.tick(1L);

        // Với halo=1: chunk 0 phủ [-1..1], chunk 2 phủ [1..3], chunk 4 phủ [3..5]
        long c0 = ChunkPos.asLong(0, 0);
        long c2 = ChunkPos.asLong(2, 0);
        long c4 = ChunkPos.asLong(4, 0);
        engine.registerChunk(c0, null);
        engine.registerChunk(c2, null);
        engine.registerChunk(c4, null);

        FakeNetwork a = new FakeNetwork(List.of(c0), false);
        FakeNetwork c = new FakeNetwork(List.of(c4), false);
        FakeNetwork b = new FakeNetwork(List.of(c2), false); // chèn sau cùng để ép quét lại

        MultiblockCore.register(new FakeNetworkAdapter());
        MultiblockCore core = new MultiblockCore();

        AtomicInteger active = new AtomicInteger(0);
        AtomicInteger maxActive = new AtomicInteger(0);
        AtomicInteger ran = new AtomicInteger(0);
        Runnable work = () -> {
            int cur = active.incrementAndGet();
            maxActive.accumulateAndGet(cur, Math::max);
            try {
                Thread.sleep(3);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                active.decrementAndGet();
                ran.incrementAndGet();
            }
        };

        offerFake(core, a, new BlockPos(0, 64, 0), work);
        offerFake(core, c, new BlockPos(64, 64, 0), work);
        offerFake(core, b, new BlockPos(32, 64, 0), work);

        core.run(driver, engine);
        check(ran.get() == 3, "Chuỗi A-C-B phải chạy đủ 3 job");
        check(maxActive.get() == 1, "B nối A và C phải ép cả 3 chạy tuần tự, maxActive=" + maxActive.get());
        driver.shutdown();
    }

    /** Khi chỉ có 1 mạng duy nhất thì chạy thẳng trên Main, không tốn chi phí đánh thức barrier. */
    private static void testSingleClusterSkipsBarrierOnMain() throws Exception {
        clearAdapters();
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        driver.tick(1L);

        long ck = ChunkPos.asLong(5, 5);
        engine.registerChunk(ck, null);

        FakeNetwork only = new FakeNetwork(List.of(ck), false);
        MultiblockCore.register(new FakeNetworkAdapter());
        MultiblockCore core = new MultiblockCore();

        Thread mainThread = Thread.currentThread();
        AtomicBoolean ranOnMain = new AtomicBoolean(false);
        offerFake(core, only, new BlockPos(80, 64, 80), () -> ranOnMain.set(Thread.currentThread() == mainThread));

        long barriersBefore = engine.metrics.barriers.sum();
        core.run(driver, engine);
        long barriersAfter = engine.metrics.barriers.sum();

        check(ranOnMain.get(), "1 mạng duy nhất phải chạy thẳng trên Main");
        check(barriersAfter == barriersBefore, "1 mạng duy nhất không được mở barrier mới");
        driver.shutdown();
    }

    /** Mạng unstable hoặc footprint rỗng phải fallback an toàn về Main. */
    private static void testUnstableAndEmptyFootprintFallbackToMain() throws Exception {
        clearAdapters();
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        driver.tick(1L);

        long ck1 = ChunkPos.asLong(0, 0);
        long ck2 = ChunkPos.asLong(30, 0);
        engine.registerChunk(ck1, null);
        engine.registerChunk(ck2, null);

        FakeNetwork unstable = new FakeNetwork(List.of(ck1), true);
        FakeNetwork empty = new FakeNetwork(List.of(), false);
        MultiblockCore.register(new FakeNetworkAdapter());
        MultiblockCore core = new MultiblockCore();

        Thread mainThread = Thread.currentThread();
        AtomicInteger onMainCount = new AtomicInteger(0);
        Runnable work = () -> {
            if (Thread.currentThread() == mainThread) {
                onMainCount.incrementAndGet();
            }
        };

        offerFake(core, unstable, new BlockPos(0, 64, 0), work);
        offerFake(core, empty, new BlockPos(480, 64, 0), work);

        long barriersBefore = engine.metrics.barriers.sum();
        core.run(driver, engine);
        long barriersAfter = engine.metrics.barriers.sum();

        check(onMainCount.get() == 2, "Mạng unstable và footprint rỗng phải đều chạy trên Main");
        check(barriersAfter == barriersBefore, "Không được mở barrier cho mạng fallback Main");
        driver.shutdown();
    }

    /** Nếu 1 ticker ném exception, các ticker còn lại vẫn chạy và jobs được dọn sạch cho tick sau. */
    private static void testExceptionIsolationAndBorrowedCleanup() throws Exception {
        clearAdapters();
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        driver.tick(1L);

        long ckA = ChunkPos.asLong(0, 0);
        long ckB = ChunkPos.asLong(20, 0);
        engine.registerChunk(ckA, null);
        engine.registerChunk(ckB, null);

        FakeNetwork netA = new FakeNetwork(List.of(ckA), false);
        FakeNetwork netB = new FakeNetwork(List.of(ckB), false);
        MultiblockCore.register(new FakeNetworkAdapter());
        MultiblockCore core = new MultiblockCore();

        AtomicBoolean siblingRan = new AtomicBoolean(false);
        AtomicInteger firstTickCount = new AtomicInteger(0);
        offerFake(core, netA, new BlockPos(0, 64, 0), () -> {
            firstTickCount.incrementAndGet();
            throw new RuntimeException("simulated pipe network error");
        });
        offerFake(core, netB, new BlockPos(320, 64, 0), () -> siblingRan.set(true));

        core.run(driver, engine);
        check(siblingRan.get(), "Ticker của mạng khác vẫn phải chạy dù mạng A ném exception");
        check(firstTickCount.get() == 1, "Mạng A phải chạy đúng 1 lần");

        // Gọi lại core.run() không được tick lại job cũ của tick trước
        siblingRan.set(false);
        core.run(driver, engine);
        check(!siblingRan.get() && firstTickCount.get() == 1, "jobs phải được clear sau core.run()");
        driver.shutdown();
    }

    /** Kiểm tra DeclaredNetworkAdapter đọc reflection cho Iterable, Map, array và cờ stable/unstable. */
    private static void testDeclaredNetworkAdapterReflectionPaths() {
        DeclaredNetworkAdapter iterAdapter = DeclaredNetworkAdapter.of("fake_mod")
                .node("fake.PipeTile", "getNetwork")
                .positions("getPositions")
                .stableWhen("isFormed")
                .unstableWhen("needsUpdate")
                .haloChunks(2);

        MockNet okIter = new MockNet(List.of(new BlockPos(0, 64, 0), new BlockPos(32, 64, 0)), true, false);
        check(iterAdapter.haloChunks() == 2, "haloChunks phải giữ đúng giá trị 2");
        check(!iterAdapter.unstable(okIter), "Mạng formed=true, needsUpdate=false phải ổn định");
        check(iterAdapter.footprint(okIter).size() == 2, "Footprint từ Iterable<BlockPos> phải có 2 chunk");

        MockNet updating = new MockNet(List.of(new BlockPos(0, 64, 0)), true, true);
        check(iterAdapter.unstable(updating), "needsUpdate=true phải coi là unstable");

        MockNet notFormed = new MockNet(List.of(new BlockPos(0, 64, 0)), false, false);
        check(iterAdapter.unstable(notFormed), "isFormed=false phải coi là unstable");

        DeclaredNetworkAdapter mapAdapter = DeclaredNetworkAdapter.of("fake_mod")
                .positions("getPosMap");
        Map<BlockPos, String> posMap = new HashMap<>();
        posMap.put(new BlockPos(16, 64, 16), "node");
        check(mapAdapter.footprint(new MockMapNet(posMap)).contains(ChunkPos.asLong(1, 1)),
                "Footprint từ Map key phải nhận chunk (1,1)");

        DeclaredNetworkAdapter arrAdapter = DeclaredNetworkAdapter.of("fake_mod")
                .positions("getPosArray");
        check(arrAdapter.footprint(new MockArrNet(new BlockPos[]{new BlockPos(-16, 64, 0)}))
                .contains(ChunkPos.asLong(-1, 0)),
                "Footprint từ BlockPos[] phải nhận chunk (-1,0)");

        DeclaredNetworkAdapter badAdapter = DeclaredNetworkAdapter.of("fake_mod")
                .positions("nonExistentMethod");
        check(badAdapter.unstable(okIter), "Method reflection sai phải fallback unstable=true an toàn");
        check(badAdapter.footprint(okIter).isEmpty(), "Method reflection sai phải trả footprint rỗng");
    }

    // ---------------------------------------------------------------- helpers

    private record FakeNetwork(List<Long> chunks, boolean unstable) {}

    private static final class FakeNetworkAdapter implements NetworkAdapter {
        @Override
        public Object networkOf(BlockEntity be) {
            return null;
        }

        @Override
        public LongSet footprint(Object network) {
            LongSet set = new LongOpenHashSet();
            if (network instanceof FakeNetwork fn) {
                for (long ck : fn.chunks()) {
                    set.add(ck);
                }
            }
            return set;
        }

        @Override
        public boolean unstable(Object network) {
            return !(network instanceof FakeNetwork fn) || fn.unstable();
        }
    }

    public static final class MockNet {
        private final List<BlockPos> positions;
        private final boolean formed;
        private final boolean updating;

        public MockNet(List<BlockPos> positions, boolean formed, boolean updating) {
            this.positions = positions;
            this.formed = formed;
            this.updating = updating;
        }

        public List<BlockPos> getPositions() { return positions; }
        public boolean isFormed() { return formed; }
        public boolean needsUpdate() { return updating; }
    }

    public static final class MockMapNet {
        private final Map<BlockPos, String> posMap;
        public MockMapNet(Map<BlockPos, String> posMap) { this.posMap = posMap; }
        public Map<BlockPos, String> getPosMap() { return posMap; }
    }

    public static final class MockArrNet {
        private final BlockPos[] arr;
        public MockArrNet(BlockPos[] arr) { this.arr = arr; }
        public BlockPos[] getPosArray() { return arr; }
    }

    @SuppressWarnings("unchecked")
    private static void clearAdapters() throws Exception {
        Field f = MultiblockCore.class.getDeclaredField("ADAPTERS");
        f.setAccessible(true);
        ((List<?>) f.get(null)).clear();
    }

    /** Nạp trực tiếp 1 Job giả vào MultiblockCore.jobs để test headless không cần dựng Minecraft BlockEntity. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void offerFake(MultiblockCore core, Object group, BlockPos pos, Runnable action) throws Exception {
        Field adaptersField = MultiblockCore.class.getDeclaredField("ADAPTERS");
        adaptersField.setAccessible(true);
        List<?> adapters = (List<?>) adaptersField.get(null);
        Object bridge = adapters.get(0);

        Field jobsField = MultiblockCore.class.getDeclaredField("jobs");
        jobsField.setAccessible(true);
        Map<Object, Object> jobs = (Map<Object, Object>) jobsField.get(core);

        Object job = jobs.get(group);
        if (job == null) {
            Class<?> jobClass = Class.forName(MultiblockCore.class.getName() + "$Job");
            var ctor = jobClass.getDeclaredConstructor(Thanhhoa.mt_region.api.MultiblockAdapter.class);
            ctor.setAccessible(true);
            job = ctor.newInstance(bridge);
            jobs.put(group, job);
        }
        Field tickersField = job.getClass().getDeclaredField("tickers");
        tickersField.setAccessible(true);
        List<TickingBlockEntity> tickers = (List<TickingBlockEntity>) tickersField.get(job);
        tickers.add(new FakeTicker(pos, action));
    }

    private record FakeTicker(BlockPos pos, Runnable action) implements TickingBlockEntity {
        @Override public void tick() { action.run(); }
        @Override public boolean isRemoved() { return false; }
        @Override public BlockPos getPos() { return pos; }
        @Override public String getType() { return "fake:pipe"; }
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }
}
