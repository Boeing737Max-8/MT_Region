package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.Handoff;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mục 6.3 (Bước 4): Cổng cho addFreshEntity trên ServerLevel khi gọi chéo biên.
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelEntityMixin {

    @Inject(method = "addFreshEntity", at = @At("HEAD"), cancellable = true)
    private void mt_region$guardAddFreshEntity(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (!(this instanceof RegionGateProvider provider)) {
            return;
        }
        RegionGate gate = provider.mt_region$getGate();
        if (gate == null) {
            return;
        }
        long chunkKey = ChunkPos.asLong(entity.blockPosition());
        if (gate.owns(chunkKey)) {
            return;
        }
        ServerLevel self = (ServerLevel) (Object) this;
        boolean sent = gate.post(chunkKey, new Handoff() {
            @Override
            public long chunkKey() {
                return chunkKey;
            }

            @Override
            public void run(Region owner) {
                self.addFreshEntity(entity);
            }
        });
        // Phải trả true khi handoff đã được nhận để caller (như BeehiveBlockEntity.releaseOccupant)
        // không tưởng spawn thất bại rồi giữ lại và nhân bản entity mỗi tick.
        cir.setReturnValue(sent);
    }
}
