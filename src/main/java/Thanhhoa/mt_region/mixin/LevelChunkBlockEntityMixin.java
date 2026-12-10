package Thanhhoa.mt_region.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Bảo vệ bản đồ blockEntities/pendingBlockEntities trên từng {@link LevelChunk} để worker đọc
 * {@code getBlockEntity(pos, CHECK)} chéo chunk an toàn trong khi chủ chunk thêm/sửa/xóa BlockEntity.
 * Khóa theo từng chunk nên không tranh chấp giữa các chunk khác nhau.
 */
@Mixin(LevelChunk.class)
public abstract class LevelChunkBlockEntityMixin {
    @Unique
    private final Object mt_region$beLock = new Object();

    @WrapMethod(method = "getBlockEntity(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/chunk/LevelChunk$EntityCreationType;)Lnet/minecraft/world/level/block/entity/BlockEntity;")
    private BlockEntity mt_region$syncGetBlockEntity(BlockPos pos, LevelChunk.EntityCreationType creationType,
                                                     Operation<BlockEntity> original) {
        synchronized (mt_region$beLock) {
            return original.call(pos, creationType);
        }
    }

    @WrapMethod(method = "addAndRegisterBlockEntity")
    private void mt_region$syncAddAndRegister(BlockEntity blockEntity, Operation<Void> original) {
        synchronized (mt_region$beLock) {
            original.call(blockEntity);
        }
    }

    @WrapMethod(method = "setBlockEntity")
    private void mt_region$syncSetBlockEntity(BlockEntity blockEntity, Operation<Void> original) {
        synchronized (mt_region$beLock) {
            original.call(blockEntity);
        }
    }

    @WrapMethod(method = "removeBlockEntity")
    private void mt_region$syncRemoveBlockEntity(BlockPos pos, Operation<Void> original) {
        synchronized (mt_region$beLock) {
            original.call(pos);
        }
    }

    @WrapMethod(method = "getBlockEntityNbtForSaving")
    private CompoundTag mt_region$syncGetNbtForSaving(BlockPos pos, HolderLookup.Provider registries,
                                                      Operation<CompoundTag> original) {
        synchronized (mt_region$beLock) {
            return original.call(pos, registries);
        }
    }

    @WrapMethod(method = "clearAllBlockEntities")
    private void mt_region$syncClearAll(Operation<Void> original) {
        synchronized (mt_region$beLock) {
            original.call();
        }
    }

    @WrapMethod(method = "registerAllBlockEntitiesAfterLevelLoad")
    private void mt_region$syncRegisterAll(Operation<Void> original) {
        synchronized (mt_region$beLock) {
            original.call();
        }
    }
}
