package Thanhhoa.mt_region.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.entity.raid.Raids;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(Raids.class)
public abstract class RaidsSyncMixin {
    @WrapMethod(method = "get")
    private Raid mt_region$syncGet(int id, Operation<Raid> original) {
        synchronized (this) {
            return original.call(id);
        }
    }

    @WrapMethod(method = "getNearbyRaid")
    private Raid mt_region$syncGetNearbyRaid(BlockPos pos, int distance, Operation<Raid> original) {
        synchronized (this) {
            return original.call(pos, distance);
        }
    }

    @WrapMethod(method = "createOrExtendRaid")
    private Raid mt_region$syncCreateOrExtendRaid(ServerPlayer player, BlockPos pos, Operation<Raid> original) {
        synchronized (this) {
            return original.call(player, pos);
        }
    }

    @WrapMethod(method = "tick")
    private void mt_region$syncTick(Operation<Void> original) {
        synchronized (this) {
            original.call();
        }
    }

    @WrapMethod(method = "save")
    private CompoundTag mt_region$syncSave(CompoundTag compound, HolderLookup.Provider registries,
                                           Operation<CompoundTag> original) {
        synchronized (this) {
            return original.call(compound, registries);
        }
    }
}
