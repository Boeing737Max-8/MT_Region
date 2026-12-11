package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.api.MtRegionApi;
import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.gate.TickRouter;
import Thanhhoa.mt_region.core.region.MultiblockCore;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionDriver;
import Thanhhoa.mt_region.core.region.RegionEngine;
import Thanhhoa.mt_region.manager.RegionManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mục 15.2: đẩy BlockEntity tick sang worker của Region sở hữu. Quyết định chạy ở đâu nằm trong {@link TickRouter}.
 */
@Mixin(Level.class)
public abstract class BlockEntityTickRegionMixin {

    @Unique
    private final MultiblockCore mt_region$multiblocks = new MultiblockCore();

    @Redirect(
        method = "tickBlockEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/entity/TickingBlockEntity;tick()V"
        )
    )
    private void mt_region$redirectBETick(TickingBlockEntity ticker) {
        if (!(((Object) this) instanceof ServerLevel) || !(this instanceof RegionGateProvider provider)) {
            ticker.tick();
            return;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null || ticker.getPos() == null) {
            ticker.tick();
            return;
        }
        long chunkKey = ChunkPos.asLong(ticker.getPos());
        if (MultiblockCore.hasAdapters()
                && mt_region$multiblocks.offer(((Level) (Object) this).getBlockEntity(ticker.getPos()), ticker)) {
            return;
        }
        if (MtRegionApi.hasMainThreadBlockEntities()) {
            Level self = (Level) (Object) this;
            if (MtRegionApi.isMainThreadBlockEntity(self.getBlockEntity(ticker.getPos()))) {
                ticker.tick();
                return;
            }
        }
        switch (TickRouter.classify(gate, chunkKey)) {
            case PASS, OWNED -> ticker.tick();
            case DISPATCH -> {
                Region target = TickRouter.claim(gate, chunkKey, RegionEngine.PHASE_BLOCK_ENTITY);
                if (target != null) {
                    target.blockEntityTickQueue.add(ticker);
                    return;
                }
                if (!TickRouter.settle(gate, gate.post(TickRouter.handoff(chunkKey, ticker::tick)))) {
                    ticker.tick(); // chunk chưa đăng ký: tick tại chỗ thay vì mất tick
                }
            }
        }
    }

    /**
     * Barrier STAGE_POST: Main đã duyệt xong entity và block entity (chỉ xếp hàng), giờ mỗi region tự chạy
     * inbox, entity, block entity của mình trong MỘT barrier.
     */
    @Inject(method = "tickBlockEntities", at = @At("TAIL"))
    private void mt_region$flushBlockEntityPhase(CallbackInfo ci) {
        if (!(((Object) this) instanceof ServerLevel) || !(this instanceof RegionGateProvider provider)) {
            return;
        }
        RegionManager m = provider.mt_region$getManager();
        if (m != null && m.driver() != null) {
            m.driver().runStage(RegionDriver.STAGE_POST);
        }
        if (m != null) {
            mt_region$multiblocks.run(m.driver(), provider.mt_region$getGate().engine());
        }
    }
}
