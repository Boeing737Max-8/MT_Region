package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.LevelWriteBuffer;
import Thanhhoa.mt_region.core.region.RegionEngine;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PortalProcessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@link Entity#handlePortal()} xử lý dịch chuyển xuyên dimension (Nether/End portal),
 * gọi {@code PoiManager.ensureLoadedAndValid} và nạp chunk ở dimension đích — bắt buộc chạy trên Main.
 * Chỉ hoãn qua {@link LevelWriteBuffer} khi entity thực sự đang trong portal ({@code portalProcess != null})
 * để không tốn cấp phát cho entity bình thường.
 */
@Mixin(Entity.class)
public abstract class EntityPortalGuardMixin {
    @Shadow
    public PortalProcessor portalProcess;

    @Shadow
    protected abstract void handlePortal();

    @Inject(method = "handlePortal", at = @At("HEAD"), cancellable = true)
    private void mt_region$deferPortalOnWorker(CallbackInfo ci) {
        if (!RegionEngine.isRegionWorker() || this.portalProcess == null) {
            return;
        }
        if (LevelWriteBuffer.tryBuffer(this::handlePortal)) {
            ci.cancel();
        }
    }
}
