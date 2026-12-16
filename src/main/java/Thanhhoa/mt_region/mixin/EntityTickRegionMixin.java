package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.ModAcl;
import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.gate.TickRouter;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionEngine;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mục 15.1 & 15.4: đẩy entity tick sang worker của Region sở hữu. Quyết định chạy ở đâu nằm trong {@link TickRouter}.
 * {@code ServerPlayer} luôn ở Server thread (an toàn packet/network).
 */
@Mixin(ServerLevel.class)
public abstract class EntityTickRegionMixin {

    @Inject(method = "tickNonPassenger", at = @At("HEAD"), cancellable = true)
    private void mt_region$guardEntityTick(Entity entity, CallbackInfo ci) {
        if (entity instanceof ServerPlayer || !(this instanceof RegionGateProvider provider)) {
            return;
        }
        if (entity.isVehicle()) {
            for (Entity passenger : entity.getIndirectPassengers()) {
                if (passenger instanceof ServerPlayer) {
                    return;
                }
            }
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null || ModAcl.entityOnMain(entity)) {
            return;
        }
        long chunkKey = ChunkPos.asLong(entity.blockPosition());
        switch (TickRouter.classify(gate, chunkKey)) {
            case PASS -> {
            }
            case OWNED -> gate.engine().acting().trackEntity(entity.getId(), chunkKey);
            case DISPATCH -> {
                Region target = TickRouter.claim(gate, chunkKey, RegionEngine.PHASE_ENTITY);
                if (target != null) {
                    target.entityTickQueue.add(entity);
                    target.entityTickChunks.add(chunkKey);
                    ci.cancel();
                    return;
                }
                // Entity sang chunk của region khác (từ worker) hoặc region chưa sẵn sàng: chuyển quyền sở hữu + Handoff.
                ServerLevel self = (ServerLevel) (Object) this;
                boolean sent = gate.transferEntity(entity.getId(), chunkKey,
                        () -> TickRouter.relay(() -> self.tickNonPassenger(entity)));
                if (TickRouter.settle(gate, sent)) {
                    ci.cancel();
                }
            }
        }
    }
}
