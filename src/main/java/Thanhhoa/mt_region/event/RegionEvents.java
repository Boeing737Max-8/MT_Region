package Thanhhoa.mt_region.event;

import Thanhhoa.mt_region.Mt_region;
import Thanhhoa.mt_region.command.RegionCommands;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.region.RegionDiagnostics;
import Thanhhoa.mt_region.manager.RegionManager;
import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

import java.util.List;

/**
 * Nối RegionDriver vào tick của ServerLevel (thay scheduler) và nối vòng đời chunk vào RegionEngine.
 */
@EventBusSubscriber(modid = Mt_region.MODID)
public final class RegionEvents {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_VIOLATIONS_LOGGED = 10;
    private static final boolean DEBUG_VERIFY = false; // RegionDriver.tick() đã chạy verify định kỳ
    private static final int VERIFY_INTERVAL_TICKS = 200;

    private RegionEvents() {}

    public static RegionManager managerOf(Object level) {
        if (level instanceof RegionGateProvider provider) {
            return provider.mt_region$getManager();
        }
        return null;
    }

    /** Cuối server tick (sau vanilla tick của mọi level): chạy driver cho từng level, rồi (tùy chọn) kiểm bất biến. */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        for (ServerLevel level : event.getServer().getAllLevels()) {
            RegionManager m = managerOf(level);
            if (m == null) {
                continue;
            }
            long now = level.getGameTime();
            m.driver().tick(now);

            if (DEBUG_VERIFY && now % VERIFY_INTERVAL_TICKS == 0) {
                List<String> violations = RegionDiagnostics.verify(m.engine());
                if (!violations.isEmpty()) {
                    LOGGER.warn("[MT_Region] {}: {} vi phạm bất biến (tick {})", level.dimension().location(), violations.size(), now);
                    for (int i = 0; i < Math.min(MAX_VIOLATIONS_LOGGED, violations.size()); i++) {
                        LOGGER.warn("[MT_Region]   {}", violations.get(i));
                    }
                }
            }
        }
    }

    /** Server dừng: tắt worker pool của từng level (tránh rò thread khi đổi world ở integrated server). */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        for (ServerLevel level : event.getServer().getAllLevels()) {
            RegionManager m = managerOf(level);
            if (m != null && m.driver() != null) {
                m.driver().shutdown();
            }
        }
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        RegionManager m = managerOf(level);
        if (m != null) {
            LevelChunk lc = (event.getChunk() instanceof LevelChunk c) ? c : null;
            m.engine().registerChunk(event.getChunk().getPos().toLong(), lc);
        }
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        RegionManager m = managerOf(level);
        if (m != null) {
            m.engine().requestUnload(event.getChunk().getPos().toLong());
        }
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        RegionCommands.register(event.getDispatcher());
    }
}
