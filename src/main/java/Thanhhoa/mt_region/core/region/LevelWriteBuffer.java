package Thanhhoa.mt_region.core.region;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Cổng cho dữ liệu CẤP LEVEL (ServerLevel.blockEvents, LevelTicks...): cấu trúc của cả level, không thuộc chunk nào,
 * nên "khóa vùng" không che được. Quy tắc:
 * <ul>
 *   <li>Worker KHÔNG ghi thẳng: tryBuffer() xếp việc vào Region.levelWrites của region đang chạy.</li>
 *   <li>Sau mỗi barrier (không còn worker nào chạy), Main gọi flush(): áp lần lượt theo region id tăng dần,
 *       trên Main nên đi qua code vanilla bình thường. Thứ tự cố định nên kết quả ổn định giữa các lần chạy.</li>
 * </ul>
 */
public final class LevelWriteBuffer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Comparator<Region> BY_ID = Comparator.comparingLong(r -> r.id);
    private static final ThreadLocal<ArrayList<Region>> PENDING_BUF = ThreadLocal.withInitial(ArrayList::new);

    private LevelWriteBuffer() {}

    /** true nếu đã xếp vào buffer (caller phải hủy lời gọi vanilla); false nếu không phải worker (cứ chạy vanilla). */
    public static boolean tryBuffer(Runnable task) {
        if (!RegionEngine.isRegionWorker()) {
            return false;
        }
        Region r = RegionEngine.currentWorkerRegion();
        RegionEngine engine = RegionEngine.currentWorkerEngine();
        if (r == null || engine == null) {
            return false;
        }
        var writes = r.levelWrites();
        boolean wasEmpty = writes.isEmpty();
        writes.add(task);
        if (wasEmpty) {
            engine.pendingLevelWrites.add(r);
        }
        return true;
    }

    /** Phiên bản không cấp phát lambda cho LevelTicks.schedule(). */
    public static <T> boolean tryBufferSchedule(LevelTicks<T> list, ScheduledTick<T> tick) {
        if (!RegionEngine.isRegionWorker()) {
            return false;
        }
        Region r = RegionEngine.currentWorkerRegion();
        RegionEngine engine = RegionEngine.currentWorkerEngine();
        if (r == null || engine == null) {
            return false;
        }
        if (r.entitySharded) {
            synchronized (r.bufferedTickItems) {
                boolean wasEmpty = r.bufferedTickItems.isEmpty();
                r.bufferedTickLists.add(list);
                r.bufferedTickItems.add(tick);
                if (wasEmpty) {
                    engine.pendingLevelWrites.add(r);
                }
            }
            return true;
        }
        boolean wasEmpty = r.bufferedTickItems.isEmpty();
        r.bufferedTickLists.add(list);
        r.bufferedTickItems.add(tick);
        if (wasEmpty) {
            engine.pendingLevelWrites.add(r);
        }
        return true;
    }

    /** Phiên bản không cấp phát lambda cho randomTick của block mod. */
    public static boolean tryBufferRandomBlock(ServerLevel level, BlockPos pos, BlockState state) {
        if (!RegionEngine.isRegionWorker()) {
            return false;
        }
        Region r = RegionEngine.currentWorkerRegion();
        RegionEngine engine = RegionEngine.currentWorkerEngine();
        if (r == null || engine == null) {
            return false;
        }
        BlockPos p = pos.immutable();
        if (r.entitySharded) {
            synchronized (r.bufferedRandomBlockPos) {
                boolean wasEmpty = r.bufferedRandomBlockPos.isEmpty();
                r.bufferedRandomBlockLevels.add(level);
                r.bufferedRandomBlockPos.add(p);
                r.bufferedRandomBlockStates.add(state);
                if (wasEmpty) {
                    engine.pendingLevelWrites.add(r);
                }
            }
            return true;
        }
        boolean wasEmpty = r.bufferedRandomBlockPos.isEmpty();
        r.bufferedRandomBlockLevels.add(level);
        r.bufferedRandomBlockPos.add(p);
        r.bufferedRandomBlockStates.add(state);
        if (wasEmpty) {
            engine.pendingLevelWrites.add(r);
        }
        return true;
    }

    /** Phiên bản không cấp phát lambda cho randomTick của fluid mod. */
    public static boolean tryBufferRandomFluid(Level level, BlockPos pos, FluidState state) {
        if (!RegionEngine.isRegionWorker()) {
            return false;
        }
        Region r = RegionEngine.currentWorkerRegion();
        RegionEngine engine = RegionEngine.currentWorkerEngine();
        if (r == null || engine == null) {
            return false;
        }
        BlockPos p = pos.immutable();
        if (r.entitySharded) {
            synchronized (r.bufferedRandomFluidPos) {
                boolean wasEmpty = r.bufferedRandomFluidPos.isEmpty();
                r.bufferedRandomFluidLevels.add(level);
                r.bufferedRandomFluidPos.add(p);
                r.bufferedRandomFluidStates.add(state);
                if (wasEmpty) {
                    engine.pendingLevelWrites.add(r);
                }
            }
            return true;
        }
        boolean wasEmpty = r.bufferedRandomFluidPos.isEmpty();
        r.bufferedRandomFluidLevels.add(level);
        r.bufferedRandomFluidPos.add(p);
        r.bufferedRandomFluidStates.add(state);
        if (wasEmpty) {
            engine.pendingLevelWrites.add(r);
        }
        return true;
    }

    /** Phiên bản không cấp phát lambda cho ServerLevel.blockEvent(). */
    public static boolean tryBufferBlockEvent(ServerLevel level, BlockPos pos, Block block, int eventId, int eventParam) {
        if (!RegionEngine.isRegionWorker()) {
            return false;
        }
        Region r = RegionEngine.currentWorkerRegion();
        RegionEngine engine = RegionEngine.currentWorkerEngine();
        if (r == null || engine == null) {
            return false;
        }
        BlockPos p = pos.immutable();
        if (r.entitySharded) {
            synchronized (r.bufferedBlockEventPos) {
                boolean wasEmpty = r.bufferedBlockEventPos.isEmpty();
                r.bufferedBlockEventLevels.add(level);
                r.bufferedBlockEventPos.add(p);
                r.bufferedBlockEventBlocks.add(block);
                r.bufferedBlockEventIds.add(eventId);
                r.bufferedBlockEventParams.add(eventParam);
                if (wasEmpty) {
                    engine.pendingLevelWrites.add(r);
                }
            }
            return true;
        }
        boolean wasEmpty = r.bufferedBlockEventPos.isEmpty();
        r.bufferedBlockEventLevels.add(level);
        r.bufferedBlockEventPos.add(p);
        r.bufferedBlockEventBlocks.add(block);
        r.bufferedBlockEventIds.add(eventId);
        r.bufferedBlockEventParams.add(eventParam);
        if (wasEmpty) {
            engine.pendingLevelWrites.add(r);
        }
        return true;
    }

    /**
     * Phiên bản không cấp phát lambda + gộp trùng (dedup O(1)) theo {@code BlockPos} cho
     * {@link ServerLevel#sendBlockUpdated}: nhiều lần cập nhật cùng vị trí trong 1 barrier chỉ gửi 1 lần cuối
     * (giữ {@code oldState} đầu tiên, cập nhật {@code newState} mới nhất, OR {@code flags}).
     */
    public static boolean tryBufferBlockUpdate(ServerLevel level, BlockPos pos,
                                               BlockState oldState, BlockState newState, int flags) {
        if (!RegionEngine.isRegionWorker()) {
            return false;
        }
        Region r = RegionEngine.currentWorkerRegion();
        RegionEngine engine = RegionEngine.currentWorkerEngine();
        if (r == null || engine == null) {
            return false;
        }
        long key = pos.asLong();
        if (r.entitySharded) {
            synchronized (r.bufferedUpdatePos) {
                recordBlockUpdate(r, engine, level, key, pos, oldState, newState, flags);
            }
            return true;
        }
        recordBlockUpdate(r, engine, level, key, pos, oldState, newState, flags);
        return true;
    }

    private static void recordBlockUpdate(Region r, RegionEngine engine, ServerLevel level, long key,
                                          BlockPos pos, BlockState oldState, BlockState newState, int flags) {
        var idxMap = r.bufferedUpdateIndex;
        if (idxMap == null) {
            idxMap = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap(8);
            idxMap.defaultReturnValue(-1);
            r.bufferedUpdateIndex = idxMap;
        }
        int existing = idxMap.get(key);
        if (existing >= 0) {
            r.bufferedUpdateNew.set(existing, newState);
            r.bufferedUpdateFlags.set(existing, r.bufferedUpdateFlags.getInt(existing) | flags);
            return;
        }
        boolean wasEmpty = r.bufferedUpdatePos.isEmpty();
        int idx = r.bufferedUpdatePos.size();
        r.bufferedUpdateLevels.add(level);
        r.bufferedUpdatePos.add(pos.immutable());
        r.bufferedUpdateOld.add(oldState);
        r.bufferedUpdateNew.add(newState);
        r.bufferedUpdateFlags.add(flags);
        idxMap.put(key, idx);
        if (wasEmpty) {
            engine.pendingLevelWrites.add(r);
        }
    }

    /** Chỉ gọi trên Main, ngay sau barrier. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void flush(RegionEngine engine) {
        if (engine.pendingLevelWrites.isEmpty()) {
            return;
        }
        ArrayList<Region> pending = PENDING_BUF.get();
        pending.clear();
        pending.addAll(engine.pendingLevelWrites);
        engine.pendingLevelWrites.clear();
        if (pending.isEmpty()) {
            return;
        }
        pending.sort(BY_ID);
        engine.resetActing();
        for (int i = 0; i < pending.size(); i++) {
            Region r = pending.get(i);
            var writes = r.levelWritesOrNull();
            if (writes != null) {
                Runnable t;
                while ((t = writes.poll()) != null) {
                    try {
                        t.run();
                    } catch (Throwable ex) {
                        engine.metrics.taskFailed.increment();
                        LOGGER.error("[MT_Region] levelWrite lỗi (region {})", r.id, ex);
                    }
                }
            }
            int n = r.bufferedTickItems.size();
            if (n > 0) {
                for (int j = 0; j < n; j++) {
                    try {
                        ((LevelTicks) r.bufferedTickLists.get(j)).schedule(r.bufferedTickItems.get(j));
                    } catch (Throwable ex) {
                        engine.metrics.taskFailed.increment();
                        LOGGER.error("[MT_Region] bufferedSchedule lỗi (region {})", r.id, ex);
                    }
                }
                r.bufferedTickLists.clear();
                r.bufferedTickItems.clear();
            }
            int rb = r.bufferedRandomBlockPos.size();
            if (rb > 0) {
                for (int j = 0; j < rb; j++) {
                    try {
                        ServerLevel lv = r.bufferedRandomBlockLevels.get(j);
                        BlockPos p = r.bufferedRandomBlockPos.get(j);
                        BlockState st = r.bufferedRandomBlockStates.get(j);
                        if (lv.getBlockState(p) == st) {
                            st.randomTick(lv, p, lv.random);
                        }
                    } catch (Throwable ex) {
                        engine.metrics.taskFailed.increment();
                        LOGGER.error("[MT_Region] bufferedRandomBlock lỗi (region {})", r.id, ex);
                    }
                }
                r.bufferedRandomBlockLevels.clear();
                r.bufferedRandomBlockPos.clear();
                r.bufferedRandomBlockStates.clear();
            }
            int rf = r.bufferedRandomFluidPos.size();
            if (rf > 0) {
                for (int j = 0; j < rf; j++) {
                    try {
                        Level lv = r.bufferedRandomFluidLevels.get(j);
                        BlockPos p = r.bufferedRandomFluidPos.get(j);
                        FluidState fs = r.bufferedRandomFluidStates.get(j);
                        if (lv.getFluidState(p) == fs) {
                            fs.randomTick(lv, p, lv.random);
                        }
                    } catch (Throwable ex) {
                        engine.metrics.taskFailed.increment();
                        LOGGER.error("[MT_Region] bufferedRandomFluid lỗi (region {})", r.id, ex);
                    }
                }
                r.bufferedRandomFluidLevels.clear();
                r.bufferedRandomFluidPos.clear();
                r.bufferedRandomFluidStates.clear();
            }
            int be = r.bufferedBlockEventPos.size();
            if (be > 0) {
                for (int j = 0; j < be; j++) {
                    try {
                        r.bufferedBlockEventLevels.get(j).blockEvent(
                                r.bufferedBlockEventPos.get(j),
                                r.bufferedBlockEventBlocks.get(j),
                                r.bufferedBlockEventIds.getInt(j),
                                r.bufferedBlockEventParams.getInt(j));
                    } catch (Throwable ex) {
                        engine.metrics.taskFailed.increment();
                        LOGGER.error("[MT_Region] bufferedBlockEvent lỗi (region {})", r.id, ex);
                    }
                }
                r.bufferedBlockEventLevels.clear();
                r.bufferedBlockEventPos.clear();
                r.bufferedBlockEventBlocks.clear();
                r.bufferedBlockEventIds.clear();
                r.bufferedBlockEventParams.clear();
            }
            int bu = r.bufferedUpdatePos.size();
            if (bu > 0) {
                for (int j = 0; j < bu; j++) {
                    try {
                        r.bufferedUpdateLevels.get(j).sendBlockUpdated(
                                r.bufferedUpdatePos.get(j),
                                r.bufferedUpdateOld.get(j),
                                r.bufferedUpdateNew.get(j),
                                r.bufferedUpdateFlags.getInt(j));
                    } catch (Throwable ex) {
                        engine.metrics.taskFailed.increment();
                        LOGGER.error("[MT_Region] bufferedBlockUpdate lỗi (region {})", r.id, ex);
                    }
                }
                r.bufferedUpdateLevels.clear();
                r.bufferedUpdatePos.clear();
                r.bufferedUpdateOld.clear();
                r.bufferedUpdateNew.clear();
                r.bufferedUpdateFlags.clear();
                if (r.bufferedUpdateIndex != null) {
                    r.bufferedUpdateIndex.clear();
                }
            }
        }
        pending.clear();
    }
}
