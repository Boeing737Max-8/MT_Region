package Thanhhoa.mt_region.test;

import Thanhhoa.mt_region.api.MultiblockAdapter;
import Thanhhoa.mt_region.core.gate.BlockWrite;
import Thanhhoa.mt_region.core.gate.Handoff;
import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.link.EdgeLevel;
import Thanhhoa.mt_region.core.region.MultiblockCore;
import Thanhhoa.mt_region.core.region.Region;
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
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Kiểm thử các kịch bản nâng cao:
 * 1. Mạng BlockEntity phức tạp (pipeline 4 region, requestRead + reply + inTransit + hủy BE giữa chừng, không gộp).
 * 2. MultiblockCore (song song disjoint, tự gộp footprint chồng lấn, fallback Main khi unstable, borrowed chunk không rò ghost).
 * 3. Mạng update hàng xóm xuyên biên không gộp region (lan truyền sóng 4x4 = 16 region độc lập).
 * 4. Tải nặng ở TPS thấp (MSPT cao ~150-200ms/tick, bảo toàn message, 0 deadlock, 0 violations).
 */
public final class ComplexBeMultiblockLowTpsTest {

    public static void main(String[] args) {
        RegionEngine.MULTI_THREAD_ENABLED = true;
        try {
            testComplexBlockEntityPipelineAcrossRegions();
            testMultiblockCoreParallelMergeUnstableAndBorrowedGhost();
            testNeighborUpdateNetworkWithoutMerging();
            testLowTpsHeavyLoadStability();
            System.out.println("[PASS] All ComplexBeMultiblockLowTpsTest cases passed.");
        } finally {
            RegionEngine.MULTI_THREAD_ENABLED = false;
        }
    }

    /**
     * Pipeline BE 4 tầng nằm ở 4 region tách biệt (không gộp):
     * Generator (c0) -> Filter (c1, kiểm tra trạng thái qua requestRead trước khi gửi) -> Buffer (c2, có giới hạn sức chứa, đầy thì trả lại) -> Sink (c3).
     * Đồng thời kiểm tra hủy/thay thế BE ở giữa chừng: reply về không làm nhân đôi hay ghi nhầm vào BE mới.
     */
    private static void testComplexBlockEntityPipelineAcrossRegions() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        RegionGate gate = new RegionGate(engine);

        long c0 = ChunkPos.asLong(0, 0);
        long c1 = ChunkPos.asLong(2, 0);
        long c2 = ChunkPos.asLong(4, 0);
        long c3 = ChunkPos.asLong(6, 0);
        engine.registerChunk(c0, null);
        engine.registerChunk(c1, null);
        engine.registerChunk(c2, null);
        engine.registerChunk(c3, null);

        final int totalItems = 40;
        final AtomicInteger produced = new AtomicInteger();
        final AtomicInteger c1Stored = new AtomicInteger();
        final AtomicInteger c2Stored = new AtomicInteger();
        final AtomicInteger c3Consumed = new AtomicInteger();
        final AtomicInteger returnedToC0 = new AtomicInteger();
        final AtomicInteger droppedSafelyOnRemoved = new AtomicInteger();

        // Mô phỏng BE ở c0 có inTransit map (chỉ worker c0 chạm vào)
        final Map<Long, Integer> c0InTransit = new HashMap<>();
        final AtomicBoolean c1Accepting = new AtomicBoolean(true);
        final AtomicInteger c2Capacity = new AtomicInteger(10);
        final AtomicInteger nextTransferId = new AtomicInteger(1);

        // Mô phỏng BE ở c3 bị thay thế ở tick 15 để test an toàn khi reply/handoff tới BE đã đổi
        final AtomicInteger c3InstanceId = new AtomicInteger(1);
        final AtomicBoolean c3Removed = new AtomicBoolean(false);

        for (int tick = 1; tick <= 45; tick++) {
            final int curTick = tick;
            if (curTick == 15) {
                c3Removed.set(true);
                c3InstanceId.incrementAndGet(); // đặt BE mới cùng vị trí
            }
            if (curTick == 20) {
                c3Removed.set(false);
            }

            // Pha 0 (c0): tạo hàng và hỏi c1 trước khi gửi
            if (curTick <= 20) {
                Region r0 = engine.chunkIndex.regionOf(c0);
                r0.scheduledWork().add(() -> {
                    for (int k = 0; k < 2; k++) {
                        if (produced.get() >= totalItems) {
                            break;
                        }
                        long id = nextTransferId.getAndIncrement();
                        produced.incrementAndGet();
                        c0InTransit.put(id, 1);
                        boolean ok = gate.requestRead(c1, c0,
                                targetRegion -> c1Accepting.get(),
                                accepted -> {
                                    if (!accepted) {
                                        Integer amt = c0InTransit.remove(id);
                                        if (amt != null) {
                                            returnedToC0.addAndGet(amt);
                                        }
                                        return;
                                    }
                                    boolean posted = gate.post(c1, new BlockWrite(c1, () -> {
                                        c1Stored.incrementAndGet();
                                        gate.post(c0, new BlockWrite(c0, () -> c0InTransit.remove(id)));
                                    }));
                                    if (!posted) {
                                        Integer amt = c0InTransit.remove(id);
                                        if (amt != null) {
                                            returnedToC0.addAndGet(amt);
                                        }
                                    }
                                });
                        if (!ok) {
                            Integer amt = c0InTransit.remove(id);
                            if (amt != null) {
                                returnedToC0.addAndGet(amt);
                            }
                        }
                    }
                });
                engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, r0);
            }

            // Pha 1 (c1): đẩy sang c2 nếu c2 còn chỗ, đầy thì trả về c1
            Region r1 = engine.chunkIndex.regionOf(c1);
            r1.scheduledWork().add(() -> {
                if (c1Stored.get() > 0) {
                    c1Stored.decrementAndGet();
                    gate.post(c2, new BlockWrite(c2, () -> {
                        if (c2Stored.get() < c2Capacity.get()) {
                            c2Stored.incrementAndGet();
                        } else {
                            gate.post(c1, new BlockWrite(c1, c1Stored::incrementAndGet));
                        }
                    }));
                }
            });
            engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, r1);

            // Pha 2 (c2): đẩy sang c3 (kiểm tra instanceId của BE đích)
            Region r2 = engine.chunkIndex.regionOf(c2);
            r2.scheduledWork().add(() -> {
                if (c2Stored.get() > 0) {
                    c2Stored.decrementAndGet();
                    final int expectedInstance = 1;
                    gate.post(c3, new BlockWrite(c3, () -> {
                        if (c3Removed.get() || c3InstanceId.get() != expectedInstance) {
                            // BE cũ đã bị phá/thay thế -> trả về c2 hoặc hủy an toàn, không ghi nhầm
                            droppedSafelyOnRemoved.incrementAndGet();
                        } else {
                            c3Consumed.incrementAndGet();
                        }
                    }));
                }
            });
            engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, r2);

            driver.tick(tick);
            assertNoViolations(engine, "ComplexBE tick " + tick);
        }

        check(distinctRegions(engine, c0, c1, c2, c3) == 4,
                "Phải giữ nguyên 4 region độc lập, không gộp: " + distinctRegions(engine, c0, c1, c2, c3));
        int totalAccounted = c0InTransit.size() + c1Stored.get() + c2Stored.get() + c3Consumed.get()
                + returnedToC0.get() + droppedSafelyOnRemoved.get();
        check(produced.get() == totalItems, "Phải sản xuất đủ " + totalItems + " item, thực tế=" + produced.get());
        check(totalAccounted == totalItems,
                "Bảo toàn vật phẩm thất bại: produced=" + produced.get() + " accounted=" + totalAccounted);
        check(c3Consumed.get() > 0 && droppedSafelyOnRemoved.get() > 0,
                "Cần có cả item tiêu thụ bình thường lẫn item xử lý an toàn khi BE bị thay thế");
    }

    private static final class TestMultiblockBe extends BlockEntity {
        final String groupId;
        final boolean unstable;
        final LongSet footprint;

        TestMultiblockBe(BlockPos pos, String groupId, boolean unstable, LongSet footprint) {
            super(null, pos, null);
            this.groupId = groupId;
            this.unstable = unstable;
            this.footprint = footprint;
        }

        @Override
        public boolean isValidBlockState(BlockState state) {
            return true;
        }
    }

    private static final class TestTicker implements TickingBlockEntity {
        private final BlockPos pos;
        private final Runnable onTick;
        private boolean removed;

        TestTicker(BlockPos pos, Runnable onTick) {
            this.pos = pos;
            this.onTick = onTick;
        }

        @Override
        public void tick() {
            onTick.run();
        }

        @Override
        public boolean isRemoved() {
            return removed;
        }

        @Override
        public BlockPos getPos() {
            return pos;
        }

        @Override
        public String getType() {
            return "mt_region:test_multiblock";
        }
    }

    /**
     * Kiểm tra MultiblockCore:
     * - 2 cụm rời nhau chạy song song trên 2 worker, mượn halo 1 chunk và không rò ghostOverlay sang region cho mượn.
     * - 2 cụm có halo chồng lấn tự động nhập làm 1 job tuần tự.
     * - Cụm unstable fallback về Main thread.
     */
    private static void testMultiblockCoreParallelMergeUnstableAndBorrowedGhost() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});

        // Đăng ký các chunk cho 2 cụm rời (x=0..1 và x=10..11), 2 cụm chồng halo (x=20 và x=22), 1 cụm unstable (x=30)
        long cA0 = ChunkPos.asLong(0, 0);
        long cA1 = ChunkPos.asLong(1, 0);
        long cB0 = ChunkPos.asLong(10, 0);
        long cB1 = ChunkPos.asLong(11, 0);
        long cM0 = ChunkPos.asLong(20, 0);
        long cM2 = ChunkPos.asLong(22, 0);
        long cU0 = ChunkPos.asLong(30, 0);
        for (long ck : new long[]{cA0, cA1, cB0, cB1, cM0, cM2, cU0}) {
            engine.registerChunk(ck, null);
        }

        MultiblockCore core = new MultiblockCore();
        MultiblockCore.register(new MultiblockAdapter() {
            @Override
            public Object groupOf(BlockEntity be) {
                return (be instanceof TestMultiblockBe t) ? t.groupId : null;
            }

            @Override
            public LongSet footprint(Object group) {
                // group là String id chứa thông tin; ánh xạ qua map bên dưới
                return GROUP_FOOTPRINTS.getOrDefault(group, LongSet.of());
            }

            @Override
            public boolean unstable(Object group) {
                return UNSTABLE_GROUPS.contains(group);
            }
        });

        GROUP_FOOTPRINTS.put("disjointA", new LongOpenHashSet(new long[]{cA0}));
        GROUP_FOOTPRINTS.put("disjointB", new LongOpenHashSet(new long[]{cB0}));
        GROUP_FOOTPRINTS.put("overlap1", new LongOpenHashSet(new long[]{cM0}));
        GROUP_FOOTPRINTS.put("overlap2", new LongOpenHashSet(new long[]{cM2}));
        GROUP_FOOTPRINTS.put("unstableU", new LongOpenHashSet(new long[]{cU0}));
        UNSTABLE_GROUPS.add("unstableU");

        try {
            AtomicBoolean aBorrowedNeighborOwned = new AtomicBoolean(false);
            AtomicBoolean overlapRanConcurrently = new AtomicBoolean(false);
            AtomicInteger overlapInProgress = new AtomicInteger(0);
            AtomicBoolean unstableRanOnMain = new AtomicBoolean(false);
            Set<String> threadsSeen = ConcurrentHashMap.newKeySet();

            BlockPos posA = new BlockPos(0, 64, 0);
            BlockPos posB = new BlockPos(10 << 4, 64, 0);
            BlockPos posM1 = new BlockPos(20 << 4, 64, 0);
            BlockPos posM2 = new BlockPos(22 << 4, 64, 0);
            BlockPos posU = new BlockPos(30 << 4, 64, 0);

            TestMultiblockBe beA = new TestMultiblockBe(posA, "disjointA", false, GROUP_FOOTPRINTS.get("disjointA"));
            TestMultiblockBe beB = new TestMultiblockBe(posB, "disjointB", false, GROUP_FOOTPRINTS.get("disjointB"));
            TestMultiblockBe beM1 = new TestMultiblockBe(posM1, "overlap1", false, GROUP_FOOTPRINTS.get("overlap1"));
            TestMultiblockBe beM2 = new TestMultiblockBe(posM2, "overlap2", false, GROUP_FOOTPRINTS.get("overlap2"));
            TestMultiblockBe beU = new TestMultiblockBe(posU, "unstableU", true, GROUP_FOOTPRINTS.get("unstableU"));

            core.offer(beA, new TestTicker(posA, () -> {
                threadsSeen.add(Thread.currentThread().getName());
                Region anchorA = engine.chunkIndex.regionOf(cA0);
                // cA1 nằm trong halo 1 chunk của disjointA nên phải được mượn
                if (engine.owns(cA1)) {
                    aBorrowedNeighborOwned.set(true);
                }
                // Ghi ghost lên chunk mượn cA1 (thuộc region khác): phải an toàn, không rò ghostOverlay sang region cA1
                engine.recordGhost(cA1, BlockPos.asLong(16, 64, 0), null);
            }));
            core.offer(beB, new TestTicker(posB, () -> {
                threadsSeen.add(Thread.currentThread().getName());
            }));
            core.offer(beM1, new TestTicker(posM1, () -> {
                if (overlapInProgress.incrementAndGet() > 1) {
                    overlapRanConcurrently.set(true);
                }
                try {
                    Thread.sleep(15);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    overlapInProgress.decrementAndGet();
                }
            }));
            core.offer(beM2, new TestTicker(posM2, () -> {
                if (overlapInProgress.incrementAndGet() > 1) {
                    overlapRanConcurrently.set(true);
                }
                overlapInProgress.decrementAndGet();
            }));
            final Thread mainThread = Thread.currentThread();
            core.offer(beU, new TestTicker(posU, () -> {
                if (Thread.currentThread() == mainThread) {
                    unstableRanOnMain.set(true);
                }
            }));

            driver.tick(1L);
            core.run(driver, engine);

            check(aBorrowedNeighborOwned.get(), "Region neo của multiblock phải mượn được chunk hàng xóm trong halo");
            check(!overlapRanConcurrently.get(), "Hai cụm multiblock đè halo nhau phải nhập thành 1 job tuần tự");
            check(unstableRanOnMain.get(), "Cụm multiblock unstable phải fallback chạy trên Main thread");
            Region rA1 = engine.chunkIndex.regionOf(cA1);
            check(rA1.ghostOverlay.get(BlockPos.asLong(16, 64, 0)) == null,
                    "Không được để lại ghostOverlay trên region cho mượn sau runMultiblockBatch");
            assertNoViolations(engine, "MultiblockCore");
        } finally {
            GROUP_FOOTPRINTS.clear();
            UNSTABLE_GROUPS.clear();
        }
    }

    private static final Map<Object, LongSet> GROUP_FOOTPRINTS = new ConcurrentHashMap<>();
    private static final Set<Object> UNSTABLE_GROUPS = ConcurrentHashMap.newKeySet();

    /**
     * Mạng update hàng xóm trên lưới 4x4 = 16 region độc lập (KHÔNG gộp):
     * Kích hoạt ở (0,0), mỗi node nhận tín hiệu lần đầu sẽ lan truyền sang 4 hướng (kể cả qua biên region)
     * bằng engine.markDirty(...) + BorderExchange.
     */
    private static void testNeighborUpdateNetworkWithoutMerging() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        final int grid = 4;
        final AtomicInteger[][] visited = new AtomicInteger[grid][grid];
        for (int x = 0; x < grid; x++) {
            for (int z = 0; z < grid; z++) {
                visited[x][z] = new AtomicInteger(0);
            }
        }

        final AtomicReference<RegionDriver> driverRef = new AtomicReference<>();
        RegionDriver driver = new RegionDriver(engine, split, packedPos -> {
            int cx = BlockPos.getX(packedPos) >> 4;
            int cz = BlockPos.getZ(packedPos) >> 4;
            if (cx < 0 || cx >= grid || cz < 0 || cz >= grid) {
                return;
            }
            if (visited[cx][cz].compareAndSet(0, 1)) {
                // Lan truyền tiếp tới 4 hàng xóm (xuyên biên chunk/region mà không gộp)
                int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                for (int[] d : dirs) {
                    int nx = cx + d[0];
                    int nz = cz + d[1];
                    if (nx >= 0 && nx < grid && nz >= 0 && nz < grid) {
                        long nPos = BlockPos.asLong((nx << 4) + 8, 64, (nz << 4) + 8);
                        engine.markDirty(nPos);
                    }
                }
            }
        });
        driverRef.set(driver);

        for (int x = 0; x < grid; x++) {
            for (int z = 0; z < grid; z++) {
                engine.registerChunk(ChunkPos.asLong(x, z), null);
            }
        }

        // Kích hoạt tại góc (0,0) ở tick 1
        long startChunk = ChunkPos.asLong(0, 0);
        Region startRegion = engine.chunkIndex.regionOf(startChunk);
        startRegion.scheduledWork().add(() -> engine.markDirty(BlockPos.asLong(8, 64, 8)));
        engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, startRegion);

        for (int tick = 1; tick <= 12; tick++) {
            driver.tick(tick);
            assertNoViolations(engine, "NeighborWave tick " + tick);
        }

        long[] allGridChunks = new long[grid * grid];
        int gIdx = 0;
        for (int x = 0; x < grid; x++) {
            for (int z = 0; z < grid; z++) {
                allGridChunks[gIdx++] = ChunkPos.asLong(x, z);
            }
        }
        check(distinctRegions(engine, allGridChunks) == grid * grid,
                "Mạng update hàng xóm không gộp phải giữ nguyên " + (grid * grid) + " region, thực tế=" + distinctRegions(engine, allGridChunks));
        check(engine.metrics.merged.sum() == 0, "Không được phát sinh gộp region, merged=" + engine.metrics.merged.sum());
        for (int x = 0; x < grid; x++) {
            for (int z = 0; z < grid; z++) {
                check(visited[x][z].get() == 1, "Node (" + x + "," + z + ") chưa nhận được neighbor update");
            }
        }
    }

    /**
     * Bài test ở TPS thấp (mỗi tick kéo dài ~120-180ms, tương đương ~5-8 TPS):
     * Kiểm tra EdgeSet FAR, Handoff, requestRead/reply và BlockWrite vẫn thông suốt qua 20 tick chậm,
     * không mất gói, không deadlock, không violation.
     */
    private static void testLowTpsHeavyLoadStability() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        RegionGate gate = new RegionGate(engine);

        final int regions = 8;
        final long[] chunks = new long[regions];
        for (int i = 0; i < regions; i++) {
            chunks[i] = ChunkPos.asLong(i * 3, 0);
            engine.registerChunk(chunks[i], null);
        }

        // Giữ 8 region độc lập (không gộp) để mọi requestRead/BlockWrite đều đi xuyên biên ở TPS thấp

        final AtomicInteger sentReplies = new AtomicInteger();
        final AtomicInteger receivedReplies = new AtomicInteger();
        final AtomicInteger crossWritesDone = new AtomicInteger();

        for (int tick = 1; tick <= 20; tick++) {
            for (int i = 0; i < regions; i++) {
                final long src = chunks[i];
                final long dst = chunks[(i + 1) % regions];
                Region r = engine.chunkIndex.regionOf(src);
                r.scheduledWork().add(() -> {
                    // Giả lập tải CPU nặng (~80ms/tick trên mỗi region -> TPS tụt sâu)
                    busyWorkMillis(25);
                    if (gate.requestRead(dst, src, targetRegion -> 42, val -> {
                        if (val == 42) {
                            receivedReplies.incrementAndGet();
                        }
                    })) {
                        sentReplies.incrementAndGet();
                    }
                    gate.post(dst, new BlockWrite(dst, crossWritesDone::incrementAndGet));
                });
                engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, r);
            }
            driver.tick(tick);
            assertNoViolations(engine, "LowTPS tick " + tick);
        }

        // Thêm 2 tick nhẹ để rút sạch bất kỳ reply/write nào đang bay
        for (int tick = 21; tick <= 22; tick++) {
            driver.tick(tick);
            assertNoViolations(engine, "LowTPS drain tick " + tick);
        }

        check(sentReplies.get() == regions * 20, "Số requestRead gửi phải đủ " + (regions * 20) + ", thực tế=" + sentReplies.get());
        check(receivedReplies.get() == sentReplies.get(),
                "Ở TPS thấp không được rơi reply: sent=" + sentReplies.get() + " recv=" + receivedReplies.get());
        check(crossWritesDone.get() == regions * 20,
                "Ở TPS thấp không được rơi BlockWrite: done=" + crossWritesDone.get());
    }

    private static void busyWorkMillis(long ms) {
        long deadline = System.nanoTime() + ms * 1_000_000L;
        long acc = 0;
        while (System.nanoTime() < deadline) {
            acc += System.nanoTime() & 7L;
        }
        if (acc == -1L) {
            System.out.print("");
        }
    }

    private static int distinctRegions(RegionEngine engine, long... chunks) {
        Set<Region> set = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (long ck : chunks) {
            Region r = engine.chunkIndex.regionOf(ck);
            if (r != null) {
                set.add(r);
            }
        }
        return set.size();
    }

    private static void assertNoViolations(RegionEngine engine, String where) {
        List<String> v = RegionDiagnostics.verify(engine);
        if (!v.isEmpty()) {
            throw new AssertionError("Violations at " + where + ": " + v);
        }
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }
}
