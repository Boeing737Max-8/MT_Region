package Thanhhoa.mt_region.client;

import Thanhhoa.mt_region.Mt_region;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.manager.RegionManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent;

import java.util.List;

/**
 * Hiển thị thông số trực tiếp của các MT-Region-Worker và barrier (cửa sổ 10 tick) trong menu F3.
 * Chỉ đọc snapshot {@code volatile String[]} từ IntegratedServer trên Render thread (không khóa, không cấp phát).
 */
@EventBusSubscriber(modid = Mt_region.MODID, value = Dist.CLIENT)
public final class ClientDebugOverlayEvents {

    private ClientDebugOverlayEvents() {}

    @SubscribeEvent
    public static void onDebugText(CustomizeGuiOverlayEvent.DebugText event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null) {
            return;
        }
        ServerLevel serverLevel = server.getLevel(mc.level.dimension());
        if (!(serverLevel instanceof RegionGateProvider provider)) {
            return;
        }
        RegionManager manager = provider.mt_region$getManager();
        if (manager == null || manager.driver() == null) {
            return;
        }
        String[] lines = manager.driver().f3Lines();
        if (lines == null || lines.length == 0) {
            return;
        }
        List<String> right = event.getRight();
        right.add("");
        for (String line : lines) {
            right.add(line);
        }
    }
}
