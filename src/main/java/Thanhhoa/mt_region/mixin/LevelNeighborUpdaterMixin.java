package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.manager.RegionManager;
import Thanhhoa.mt_region.neighbor.RegionNeighborUpdater;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.redstone.NeighborUpdater;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mục 6.1: Thay Level.neighborUpdater ở cuối constructor Level bằng RegionNeighborUpdater
 * và gắn RegionGate cho Level qua RegionGateProvider.
 */
@Mixin(Level.class)
public abstract class LevelNeighborUpdaterMixin implements RegionGateProvider {
    @Shadow
    @Final
    @Mutable
    protected NeighborUpdater neighborUpdater;

    @Unique
    private static final Logger mt_region$LOGGER = LogUtils.getLogger();

    @Unique
    private RegionGate mt_region$gate;

    @Unique
    private RegionManager mt_region$manager;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void mt_region$onInitReturn(CallbackInfo ci) {
        RegionManager manager = new RegionManager();
        this.mt_region$manager = manager;
        this.mt_region$gate = manager.gate();
        Level self = (Level) (Object) this;
        manager.getOrCreateDriver(packedPos -> {
            BlockPos pos = BlockPos.of(packedPos);
            BlockState state = self.getBlockState(pos);
            self.neighborChanged(pos, state.getBlock(), pos);
        });
        this.neighborUpdater = new RegionNeighborUpdater(self, this.mt_region$gate, this.neighborUpdater);
        mt_region$LOGGER.info("[MT_Region] Attached RegionGate & RegionNeighborUpdater to level {} (client={})",
                self.dimension().location(), self.isClientSide);
    }

    @Override
    public RegionGate mt_region$getGate() {
        return this.mt_region$gate;
    }

    @Override
    public RegionManager mt_region$getManager() {
        return this.mt_region$manager;
    }
}
