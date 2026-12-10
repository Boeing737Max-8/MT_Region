package Thanhhoa.mt_region.command;

import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.region.RegionDiagnostics;
import Thanhhoa.mt_region.manager.RegionManager;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

import java.util.List;

/**
 * Lệnh kiểm thử /mtregion (stats, metrics, verify).
 */
public final class RegionCommands {
    private RegionCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("mtregion")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("stats").executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel();
                    if (level instanceof RegionGateProvider p && p.mt_region$getManager() != null) {
                        RegionManager m = p.mt_region$getManager();
                        ctx.getSource().sendSuccess(() -> Component.literal("[MT_Region] " + m.driver().stats()), false);
                    }
                    return 1;
                }))
                .then(Commands.literal("metrics").executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel();
                    if (level instanceof RegionGateProvider p && p.mt_region$getManager() != null) {
                        RegionManager m = p.mt_region$getManager();
                        ctx.getSource().sendSuccess(() -> Component.literal("[MT_Region] " + m.engine().metrics.snapshot()), false);
                    }
                    return 1;
                }))
                .then(Commands.literal("verify").executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel();
                    if (level instanceof RegionGateProvider p && p.mt_region$getManager() != null) {
                        RegionManager m = p.mt_region$getManager();
                        List<String> v = RegionDiagnostics.verify(m.engine());
                        ctx.getSource().sendSuccess(() -> Component.literal("[MT_Region] violations=" + v.size() + (v.isEmpty() ? "" : " " + v.get(0))), false);
                    }
                    return 1;
                })));
    }
}
