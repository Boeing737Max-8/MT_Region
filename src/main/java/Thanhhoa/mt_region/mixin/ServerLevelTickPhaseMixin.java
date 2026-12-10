package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.region.RegionDriver;
import Thanhhoa.mt_region.manager.RegionManager;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Điểm chốt của {@link ServerLevel#tick}: mỗi tick chỉ có 2 BARRIER cố định (thay vì một barrier cho mỗi pha và
 * mỗi lần micro-drain như trước), vì mỗi barrier phải đánh thức worker và chờ latch, rất tốn khi việc nhẹ.
 *
 * <ol>
 *   <li><b>STAGE_PRE</b> ngay trước {@code runBlockEvents()}: mỗi region chạy scheduled tick, random tick
 *       (Main đã xếp trong lúc duyệt blockTicks/fluidTicks/chunkSource) rồi rút inbox.</li>
 *   <li><b>STAGE_POST</b> khi {@code tickBlockEntities()} kết thúc (xem {@code BlockEntityTickRegionMixin}):
 *       mỗi region rút inbox (hệ quả của block events), chạy entity, block entity, rồi rút inbox.</li>
 * </ol>
 *
 * Việc chéo region còn dở sau mỗi stage vẫn nằm trong {@code engine.active} và được {@code RegionDriver.tick}
 * rút ở cuối tick, nên barrier chỉ xuất hiện thêm khi thật sự còn việc.
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelTickPhaseMixin {

    @Inject(
        method = "tick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;runBlockEvents()V",
            shift = At.Shift.BEFORE
        )
    )
    private void mt_region$stagePreBeforeBlockEvents(CallbackInfo ci) {
        mt_region$runStage(RegionDriver.STAGE_PRE);
    }

    @Unique
    private void mt_region$runStage(int stage) {
        if (this instanceof RegionGateProvider provider) {
            RegionManager m = provider.mt_region$getManager();
            if (m != null && m.driver() != null) {
                m.driver().runStage(stage);
            }
        }
    }
}
