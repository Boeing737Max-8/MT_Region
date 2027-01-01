package Thanhhoa.mt_region;

import Thanhhoa.mt_region.compat.MekanismCompat;
import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import org.slf4j.Logger;

@Mod(Mt_region.MODID)
public class Mt_region {
    public static final String MODID = "mt_region";
    private static final Logger LOGGER = LogUtils.getLogger();

    public Mt_region(IEventBus modEventBus, ModContainer modContainer) {
        modEventBus.addListener(this::commonSetup);
        NeoForge.EVENT_BUS.register(this);
    }

    private void commonSetup(final FMLCommonSetupEvent event) {
        // Chỉ cài đặt hỗ trợ riêng cho Mekanism; toàn bộ mod lạ khác bị auto-blacklist về Main qua ModAcl.
        MekanismCompat.install();
        LOGGER.info("[MT_Region] Common setup initialized");
    }

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        LOGGER.info("[MT_Region] Server starting");
    }
}
