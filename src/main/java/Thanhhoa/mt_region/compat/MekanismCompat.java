package Thanhhoa.mt_region.compat;

import Thanhhoa.mt_region.api.DeclaredAdapter;
import Thanhhoa.mt_region.api.MtRegionApi;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

/**
 * Lớp hỗ trợ RIÊNG cho Mekanism (không đụng tới bất kỳ mod nào khác).
 * - Không tạo hard-dependency lúc compile hay runtime.
 * - Khi bật (mặc định {@code -Dmt_region.mekanismWorker=true}): cho phép máy móc/BE/entity thông thường của
 *   Mekanism chạy song song trên MT-Region-Worker.
 * - Giữ các BE đa chunk / mạng dùng chung toàn cục của Mekanism (transmitter, QIO, teleporter, quantum
 *   entangloporter, digital miner, security desk, dimensional stabilizer, structural multiblock) an toàn trên Main.
 * - Multiblock đã hình thành đi qua {@link DeclaredAdapter} vào {@code MultiblockCore} (mượn halo 1 chunk trên worker).
 * - Blacklist tường minh ({@code -Dmt_region.blacklistMods=mekanism} hoặc {@link MtRegionApi#blacklistMod}) vẫn thắng.
 */
public final class MekanismCompat {
    public static final String MOD_ID = "mekanism";
    private static final boolean WORKER_ENABLED = Boolean.parseBoolean(
            System.getProperty("mt_region.mekanismWorker", "true"));
    private static final Logger LOGGER = LogUtils.getLogger();
    private static volatile boolean installed;

    private MekanismCompat() {}

    public static boolean isLoaded() {
        ModList modList = ModList.get();
        return modList != null && modList.isLoaded(MOD_ID);
    }

    public static boolean isWorkerEnabled() {
        return WORKER_ENABLED;
    }

    /** Cài đặt hỗ trợ riêng cho Mekanism (idempotent, an toàn khi không có Mekanism hoặc chạy unit test). */
    public static void install() {
        if (installed) {
            return;
        }
        installed = true;

        // Cho phép riêng Mekanism chạy song song trên worker (blacklist tường minh vẫn thắng nếu người dùng chặn).
        if (WORKER_ENABLED) {
            MtRegionApi.declareParallel(MOD_ID);
        }

        if (!isLoaded()) {
            return;
        }

        // Giữ riêng các nhóm BE đa chunk / mạng dùng chung toàn cục của Mekanism trên Main.
        MtRegionApi.keepBlockEntityPackageOnMain("mekanism.common.tile.prefab.TileEntityMultiblock");
        MtRegionApi.keepBlockEntityPackageOnMain("mekanism.common.tile.prefab.TileEntityStructuralMultiblock");
        MtRegionApi.keepBlockEntityPackageOnMain("mekanism.common.tile.transmitter.");
        MtRegionApi.keepBlockEntityPackageOnMain("mekanism.common.tile.qio.");
        MtRegionApi.keepBlockEntityPackageOnMain("mekanism.common.tile.TileEntityTeleporter");
        MtRegionApi.keepBlockEntityPackageOnMain("mekanism.common.tile.TileEntityQuantumEntangloporter");
        MtRegionApi.keepBlockEntityPackageOnMain("mekanism.common.tile.machine.TileEntityDigitalMiner");
        MtRegionApi.keepBlockEntityPackageOnMain("mekanism.common.tile.TileEntitySecurityDesk");
        MtRegionApi.keepBlockEntityPackageOnMain("mekanism.common.tile.TileEntityDimensionalStabilizer");
        DeclaredAdapter.of(MOD_ID)
                .member("mekanism.common.tile.prefab.TileEntityMultiblock", "getStructure")
                .onMain("mekanism.common.tile.prefab.TileEntityStructuralMultiblock")
                .positions("getMultiblockData.locations")
                .formedWhen("getMultiblockData.isFormed")
                .register();
        LOGGER.info("[MT_Region] Đã bật hỗ trợ riêng cho Mekanism (worker={}, Multiblock + World Update)", WORKER_ENABLED);
    }

    /** World Update an toàn dành riêng cho các cập nhật block/mạng Mekanism (chạy trên Main sau barrier). */
    public static void queueWorldUpdate(Level level, Runnable update) {
        MtRegionApi.queueWorldUpdate(level, update);
    }

    /** Đồng bộ thay đổi block của Mekanism qua Main sau barrier. */
    public static void sendBlockUpdate(Level level, BlockPos pos, BlockState oldState, BlockState newState, int flags) {
        MtRegionApi.sendWorldBlockUpdate(level, pos, oldState, newState, flags);
    }
}
