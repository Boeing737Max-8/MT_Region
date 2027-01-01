package Thanhhoa.mt_region.test;

import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGate.AtomicStatus;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionDiagnostics;
import Thanhhoa.mt_region.core.region.RegionDriver;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.core.region.RegionSplit;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Kiểm thử các bất biến vanilla Minecraft trong môi trường đa region (không gộp region):
 * 1. Thứ tự xác định (deterministic) của BorderExchange theo ID region nguồn, không phụ thuộc lịch luồng.
 * 2. Xung redstone bật -> tắt (15 -> 0) truyền qua chuỗi 4 region liên tiếp qua STAGE_PRE / STAGE_POST.
 * 3. Chunk unload khi còn bản ghi BorderExchange đang chờ: drop an toàn, pendingNeighbor về 0, không crash.
 * 4. EntityCrossBuffer chạy trên Main sau barrier với acting == null, và 1 task lỗi không làm rơi các task sau.
 * 5. Atomic footprint (piston) qua 2 chunk: same-region RUN, cross-border chạm cap trả REFUSE (hoặc RETRY_LATER -> RUN).
 * 6. Chuyển quyền sở hữu entity (transferEntity) giữa 2 region kèm EntityCrossBuffer, 0 violations.
 */
public final class VanillaInvariantsTest {

    public static void main(String[] args) {
        RegionEngine.MULTI_THREAD_ENABLED = true;
        try {
            testBorderExchangeDeterministicOrder();
            testCrossBorderRedstonePulseOnOff();
            testUnloadDropsBorderRecordsSafelyAndCleansPendingNeighbor();
            testEntityCrossBufferFlushAfterBarrierAndExceptionIsolation();
            testAtomicFootprintSameRegionVsCrossBorder();
            testEntityTransferOwnershipAcrossBorder();
            System.out.println("[PASS] All VanillaInvariantsTest cases passed.");
        } finally {
            RegionEngine.MULTI_THREAD_ENABLED = false;
        }
    }

    /**
     * 4 region nguồn đồng thời gửi neighbor update (meta = source region id) tới 1 region đích trong 20 tick.
     * BorderExchange phải giao đúng thứ tự ID tăng dần ở mọi tick dù worker hoàn tất theo thứ tự ngẫu nhiên.
     */
    private static void testBorderExchangeDeterministicOrder() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});

        long destChunk = ChunkPos.asLong(0, 0);
        long[] srcChunks = {
                ChunkPos.asLong(2, 0),
                ChunkPos.asLong(4, 0),
                ChunkPos.asLong(6, 0),
                ChunkPos.asLong(8, 0)
        };
        engine.registerChunk(destChunk, null);
        for (long ck : srcChunks) {
            engine.registerChunk(ck, null);
        }

        List<Integer> delivered = new ArrayList<>();
        engine.setBorderRunner((target, source, meta) -> delivered.add(meta));

        long destPos = BlockPos.asLong(8, 64, 8);
        List<Long> expectedIds = new ArrayList<>();
        for (long ck : srcChunks) {
            expectedIds.add(engine.chunkIndex.regionOf(ck).id);
        }
        expectedIds.sort(Long::compareTo);

        driver.tick(0L); // khởi động driver live
        for (int tick = 1; tick <= 20; tick++) {
            delivered.clear();
            for (long ck : srcChunks) {
                Region src = engine.chunkIndex.regionOf(ck);
                int idMeta = (int) src.id;
                src.scheduledWork().add(() -> {
                    if (engine.enqueueBorder(destPos, destPos, idMeta)) {
                        engine.pendingNeighbor.incrementAndGet();
                    }
                });
                engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, src);
            }
            driver.runStage(RegionDriver.STAGE_PRE);
            engine.exchangeBorders();
            driver.runStage(RegionDriver.STAGE_POST);
            driver.tick(tick);

            check(delivered.size() == srcChunks.length,
                    "Tick " + tick + ": phải nhận đủ " + srcChunks.length + " bản ghi biên, thực tế=" + delivered.size());
            for (int i = 0; i < expectedIds.size(); i++) {
                check(delivered.get(i) == expectedIds.get(i).intValue(),
                        "Tick " + tick + ": sai thứ tự xác định tại index " + i + ", expected=" + expectedIds + ", actual=" + delivered);
            }
            check(engine.pendingNeighbor.get() == 0,
                    "Tick " + tick + ": pendingNeighbor phải về 0, thực tế=" + engine.pendingNeighbor.get());
            assertNoViolations(engine, "BorderOrder tick " + tick);
        }

        check(engine.metrics.borderQueued.sum() == engine.metrics.borderDrained.sum(),
                "borderQueued phải bằng borderDrained");
        check(engine.metrics.borderDropped.sum() == 0,
                "Không được rơi bản ghi biên nào");
        driver.shutdown();
    }

    /**
     * Mô phỏng dây redstone chạy xuyên qua 4 region tách biệt (0 -> 1 -> 2 -> 3):
     * Bật tín hiệu (meta=15) ở tick 1, sau đó tắt (meta=0) ở tick 4.
     * Region 3 phải nhận đúng chuỗi [15, 0] mà không mất xung tắt do trạng thái cũ hay ghost overlay.
     */
    private static void testCrossBorderRedstonePulseOnOff() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});

        int count = 4;
        long[] chunks = new long[count];
        long[] positions = new long[count];
        for (int i = 0; i < count; i++) {
            chunks[i] = ChunkPos.asLong(i * 2, 0);
            positions[i] = BlockPos.asLong((i * 2 << 4) + 8, 64, 8);
            engine.registerChunk(chunks[i], null);
        }

        List<Integer> sinkReceived = new ArrayList<>();
        engine.setBorderRunner((target, source, power) -> {
            int cx = BlockPos.getX(target) >> 4;
            int idx = cx / 2;
            if (idx == count - 1) {
                sinkReceived.add(power);
                return;
            }
            if (idx >= 0 && idx < count - 1) {
                if (engine.enqueueBorder(positions[idx + 1], target, power)) {
                    engine.pendingNeighbor.incrementAndGet();
                }
            }
        });

        driver.tick(0L); // khởi động driver live
        for (int tick = 1; tick <= 16; tick++) {
            if (tick == 1 || tick == 4) {
                int power = (tick == 1) ? 15 : 0;
                Region r0 = engine.chunkIndex.regionOf(chunks[0]);
                r0.scheduledWork().add(() -> {
                    if (engine.enqueueBorder(positions[1], positions[0], power)) {
                        engine.pendingNeighbor.incrementAndGet();
                    }
                });
                engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, r0);
            }
            driver.runStage(RegionDriver.STAGE_PRE);
            engine.exchangeBorders();
            driver.runStage(RegionDriver.STAGE_POST);
            driver.tick(tick);
            assertNoViolations(engine, "RedstonePulse tick " + tick);
        }

        check(sinkReceived.equals(List.of(15, 0)),
                "Xung redstone qua 4 region phải tới đích đúng [15, 0], thực tế=" + sinkReceived);
        check(engine.pendingNeighbor.get() == 0,
                "pendingNeighbor phải về 0 sau khi truyền xong xung redstone");
        driver.shutdown();
    }

    /**
     * Đẩy bản ghi biên tới chunk C1, sau đó unload C1 trước khi exchangeBorders() chạy:
     * phải drop an toàn, trừ pendingNeighbor về 0 và không crash / không violation.
     */
    private static void testUnloadDropsBorderRecordsSafelyAndCleansPendingNeighbor() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});

        long c0 = ChunkPos.asLong(0, 0);
        long c1 = ChunkPos.asLong(2, 0);
        engine.registerChunk(c0, null);
        engine.registerChunk(c1, null);
        engine.setBorderRunner((target, source, meta) -> {});

        long pos0 = BlockPos.asLong(8, 64, 8);
        long pos1 = BlockPos.asLong((2 << 4) + 8, 64, 8);

        driver.tick(0L); // khởi động driver live
        Region r0 = engine.chunkIndex.regionOf(c0);
        r0.scheduledWork().add(() -> {
            for (int i = 0; i < 5; i++) {
                if (engine.enqueueBorder(pos1, pos0, i)) {
                    engine.pendingNeighbor.incrementAndGet();
                }
            }
        });
        engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, r0);

        driver.runStage(RegionDriver.STAGE_PRE);
        engine.requestUnload(c1);
        driver.tick(1L); // xử lý unload C1
        engine.exchangeBorders();
        driver.tick(2L);

        check(engine.metrics.borderDropped.sum() == 5,
                "5 bản ghi biên gửi tới chunk đã unload phải được drop an toàn, thực tế=" + engine.metrics.borderDropped.sum());
        check(engine.pendingNeighbor.get() == 0,
                "pendingNeighbor phải về 0 sau khi drop bản ghi biên, thực tế=" + engine.pendingNeighbor.get());
        assertNoViolations(engine, "UnloadBorder");
        driver.shutdown();
    }

    /**
     * EntityCrossBuffer phải flush trên Main sau barrier với acting == null,
     * và nếu 1 task ném exception thì các task khác vẫn chạy đủ.
     */
    private static void testEntityCrossBufferFlushAfterBarrierAndExceptionIsolation() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});

        long c0 = ChunkPos.asLong(0, 0);
        engine.registerChunk(c0, null);

        Thread mainThread = Thread.currentThread();
        AtomicBoolean task1Ok = new AtomicBoolean(false);
        AtomicBoolean task3Ok = new AtomicBoolean(false);
        AtomicInteger order = new AtomicInteger(0);

        driver.tick(0L); // khởi động driver live
        Region r0 = engine.chunkIndex.regionOf(c0);
        r0.scheduledWork().add(() -> {
            engine.entityCrossBuffer.enqueue(() -> {
                if (Thread.currentThread() == mainThread && engine.acting() == null && order.incrementAndGet() == 1) {
                    task1Ok.set(true);
                }
            });
            engine.entityCrossBuffer.enqueue(() -> {
                order.incrementAndGet();
                throw new RuntimeException("simulated cross-entity write failure");
            });
            engine.entityCrossBuffer.enqueue(() -> {
                if (Thread.currentThread() == mainThread && engine.acting() == null && order.incrementAndGet() == 3) {
                    task3Ok.set(true);
                }
            });
        });
        engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, r0);

        driver.runStage(RegionDriver.STAGE_PRE);
        check(task1Ok.get(), "Task 1 trong EntityCrossBuffer phải chạy trên Main với acting == null sau barrier");
        check(task3Ok.get(), "Task 3 phải vẫn chạy dù Task 2 ném exception");
        check(engine.metrics.taskFailed.sum() == 1,
                "taskFailed phải ghi nhận đúng 1 lỗi từ Task 2, thực tế=" + engine.metrics.taskFailed.sum());
        assertNoViolations(engine, "EntityCrossBuffer");
        driver.shutdown();
    }

    /**
     * Kiểm tra atomic footprint kiểu piston qua biên chunk:
     * - Cùng region -> RUN ngay lập tức.
     * - Khác region (trong cap) -> requestLink + RETRY_LATER rồi gộp -> RUN.
     */
    private static void testAtomicFootprintSameRegionVsCrossBorder() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        RegionGate gate = new RegionGate(engine);

        long c0 = ChunkPos.asLong(0, 0);
        long c1 = ChunkPos.asLong(1, 0);
        engine.registerChunk(c0, null);
        engine.registerChunk(c1, null);
        driver.tick(1L);

        // 1 chunk -> luôn RUN
        AtomicStatus same = gate.atomic(1001L, new long[]{c0});
        check(same == AtomicStatus.RUN, "Atomic trên 1 chunk (cùng region) phải trả RUN, thực tế=" + same);

        // 2 chunk liền kề khác region -> thử liên kết và cuối cùng RUN sau khi settle (hoặc REFUSE nếu cap=1)
        AtomicStatus cross = AtomicStatus.RETRY_LATER;
        for (int t = 2; t <= 10 && cross == AtomicStatus.RETRY_LATER; t++) {
            cross = gate.atomic(2002L, new long[]{c0, c1});
            driver.tick(t);
        }
        check(cross == AtomicStatus.RUN || cross == AtomicStatus.REFUSE,
                "Atomic xuyên biên phải kết thúc ở RUN hoặc REFUSE (không treo RETRY_LATER), thực tế=" + cross);
        assertNoViolations(engine, "AtomicFootprint");
        driver.shutdown();
    }

    /**
     * Chuyển quyền sở hữu entity (transferEntity) từ region A sang region B:
     * entityId phải rời A và xuất hiện trên B sau khi driver rút inbox.
     */
    private static void testEntityTransferOwnershipAcrossBorder() {
        RegionEngine engine = new RegionEngine();
        RegionSplit split = new RegionSplit(engine);
        RegionDriver driver = new RegionDriver(engine, split, pos -> {});
        RegionGate gate = new RegionGate(engine);

        long cA = ChunkPos.asLong(0, 0);
        long cB = ChunkPos.asLong(4, 0);
        engine.registerChunk(cA, null);
        engine.registerChunk(cB, null);

        final int entityId = 777;
        Region rA = engine.chunkIndex.regionOf(cA);
        Region rB = engine.chunkIndex.regionOf(cB);
        rA.trackEntity(entityId, cA);
        AtomicBoolean transferred = new AtomicBoolean(false);

        rA.scheduledWork().add(() -> {
            boolean ok = gate.transferEntity(entityId, cB, () -> transferred.set(true));
            check(ok, "transferEntity sang chunk đã đăng ký phải trả true");
        });
        engine.markPhasePending(RegionEngine.PHASE_SCHEDULED, rA);

        for (int tick = 1; tick <= 4; tick++) {
            driver.tick(tick);
            assertNoViolations(engine, "TransferEntity tick " + tick);
        }

        check(transferred.get(), "Callback onTransferred phải được chạy trên region đích");
        check(!rA.entityChunks.containsKey(entityId), "Region nguồn không được giữ entity sau transferEntity");
        check(rB.entityChunks.containsKey(entityId), "Region đích phải sở hữu entity sau transferEntity");
        driver.shutdown();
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
