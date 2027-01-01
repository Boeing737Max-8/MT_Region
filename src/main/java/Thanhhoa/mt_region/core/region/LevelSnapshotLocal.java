package Thanhhoa.mt_region.core.region;

import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.util.BlockSnapshot;

import java.util.ArrayList;

/**
 * Cô lập {@code Level.captureBlockSnapshots}, {@code Level.capturedBlockSnapshots} và
 * {@code Level.restoringBlockSnapshots} cho từng worker thread để tránh race khi nhiều region cùng
 * {@code setBlock} hoặc {@code CommonHooks.onPlaceItemIntoWorld} trong cùng một dimension.
 * Trên Main thread vẫn đi thẳng field gốc của {@link Level} (không thêm chi phí).
 */
public final class LevelSnapshotLocal {
    private static final class WorkerState {
        boolean capturing;
        boolean restoring;
        final ArrayList<BlockSnapshot> snapshots = new ArrayList<>();
    }

    private static final ThreadLocal<WorkerState> WORKER_STATE = ThreadLocal.withInitial(WorkerState::new);

    private LevelSnapshotLocal() {}

    public static boolean isCapturing(Level level) {
        if (RegionEngine.isRegionWorker()) {
            return WORKER_STATE.get().capturing;
        }
        return level.captureBlockSnapshots;
    }

    public static void setCapturing(Level level, boolean value) {
        if (RegionEngine.isRegionWorker()) {
            WORKER_STATE.get().capturing = value;
            return;
        }
        level.captureBlockSnapshots = value;
    }

    public static ArrayList<BlockSnapshot> getCaptured(Level level) {
        if (RegionEngine.isRegionWorker()) {
            return WORKER_STATE.get().snapshots;
        }
        return level.capturedBlockSnapshots;
    }

    public static boolean isRestoring(Level level) {
        if (RegionEngine.isRegionWorker()) {
            return WORKER_STATE.get().restoring;
        }
        return level.restoringBlockSnapshots;
    }

    public static void setRestoring(Level level, boolean value) {
        if (RegionEngine.isRegionWorker()) {
            WORKER_STATE.get().restoring = value;
            return;
        }
        level.restoringBlockSnapshots = value;
    }
}
