package Thanhhoa.mt_region.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.datafixers.util.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;

import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Đồng bộ hóa PoiManager trên monitor {@code this} (dùng chung với SectionStorageSyncMixin và DistanceTracker).
 * Các hàm trả về Stream được materialize thành List trước khi nhả khóa để tránh race khi caller duyệt stream.
 */
@Mixin(PoiManager.class)
public abstract class PoiManagerSyncMixin {
    @WrapMethod(method = "add")
    private void mt_region$syncAdd(BlockPos pos, Holder<PoiType> type, Operation<Void> original) {
        synchronized (this) {
            original.call(pos, type);
        }
    }

    @WrapMethod(method = "remove")
    private void mt_region$syncRemove(BlockPos pos, Operation<Void> original) {
        synchronized (this) {
            original.call(pos);
        }
    }

    @WrapMethod(method = "take")
    private Optional<BlockPos> mt_region$syncTake(Predicate<Holder<PoiType>> typePredicate,
                                                  BiPredicate<Holder<PoiType>, BlockPos> posPredicate,
                                                  BlockPos pos, int distance,
                                                  Operation<Optional<BlockPos>> original) {
        synchronized (this) {
            return original.call(typePredicate, posPredicate, pos, distance);
        }
    }

    @WrapMethod(method = "release")
    private boolean mt_region$syncRelease(BlockPos pos, Operation<Boolean> original) {
        synchronized (this) {
            return original.call(pos);
        }
    }

    @WrapMethod(method = "find")
    private Optional<BlockPos> mt_region$syncFind(Predicate<Holder<PoiType>> typePredicate,
                                                  Predicate<BlockPos> posPredicate,
                                                  BlockPos pos, int distance, PoiManager.Occupancy status,
                                                  Operation<Optional<BlockPos>> original) {
        synchronized (this) {
            return original.call(typePredicate, posPredicate, pos, distance, status);
        }
    }

    @WrapMethod(method = "findClosest(Ljava/util/function/Predicate;Lnet/minecraft/core/BlockPos;ILnet/minecraft/world/entity/ai/village/poi/PoiManager$Occupancy;)Ljava/util/Optional;")
    private Optional<BlockPos> mt_region$syncFindClosest1(Predicate<Holder<PoiType>> typePredicate,
                                                          BlockPos pos, int distance, PoiManager.Occupancy status,
                                                          Operation<Optional<BlockPos>> original) {
        synchronized (this) {
            return original.call(typePredicate, pos, distance, status);
        }
    }

    @WrapMethod(method = "findClosest(Ljava/util/function/Predicate;Ljava/util/function/Predicate;Lnet/minecraft/core/BlockPos;ILnet/minecraft/world/entity/ai/village/poi/PoiManager$Occupancy;)Ljava/util/Optional;")
    private Optional<BlockPos> mt_region$syncFindClosest2(Predicate<Holder<PoiType>> typePredicate,
                                                          Predicate<BlockPos> posPredicate,
                                                          BlockPos pos, int distance, PoiManager.Occupancy status,
                                                          Operation<Optional<BlockPos>> original) {
        synchronized (this) {
            return original.call(typePredicate, posPredicate, pos, distance, status);
        }
    }

    @WrapMethod(method = "findClosestWithType")
    private Optional<Pair<Holder<PoiType>, BlockPos>> mt_region$syncFindClosestWithType(
            Predicate<Holder<PoiType>> typePredicate, BlockPos pos, int distance, PoiManager.Occupancy status,
            Operation<Optional<Pair<Holder<PoiType>, BlockPos>>> original) {
        synchronized (this) {
            return original.call(typePredicate, pos, distance, status);
        }
    }

    @WrapMethod(method = "getRandom")
    private Optional<BlockPos> mt_region$syncGetRandom(Predicate<Holder<PoiType>> typePredicate,
                                                       Predicate<BlockPos> posPredicate,
                                                       PoiManager.Occupancy status, BlockPos pos, int distance,
                                                       RandomSource random, Operation<Optional<BlockPos>> original) {
        synchronized (this) {
            return original.call(typePredicate, posPredicate, status, pos, distance, random);
        }
    }

    @WrapMethod(method = "getInSquare")
    private Stream<PoiRecord> mt_region$syncGetInSquare(Predicate<Holder<PoiType>> typePredicate,
                                                        BlockPos pos, int distance, PoiManager.Occupancy status,
                                                        Operation<Stream<PoiRecord>> original) {
        synchronized (this) {
            return original.call(typePredicate, pos, distance, status).toList().stream();
        }
    }

    @WrapMethod(method = "getInRange")
    private Stream<PoiRecord> mt_region$syncGetInRange(Predicate<Holder<PoiType>> typePredicate,
                                                       BlockPos pos, int distance, PoiManager.Occupancy status,
                                                       Operation<Stream<PoiRecord>> original) {
        synchronized (this) {
            return original.call(typePredicate, pos, distance, status).toList().stream();
        }
    }

    @WrapMethod(method = "getInChunk")
    private Stream<PoiRecord> mt_region$syncGetInChunk(Predicate<Holder<PoiType>> typePredicate,
                                                       ChunkPos chunkPos, PoiManager.Occupancy status,
                                                       Operation<Stream<PoiRecord>> original) {
        synchronized (this) {
            return original.call(typePredicate, chunkPos, status).toList().stream();
        }
    }

    @WrapMethod(method = "findAll")
    private Stream<BlockPos> mt_region$syncFindAll(Predicate<Holder<PoiType>> typePredicate,
                                                   Predicate<BlockPos> posPredicate,
                                                   BlockPos pos, int distance, PoiManager.Occupancy status,
                                                   Operation<Stream<BlockPos>> original) {
        synchronized (this) {
            return original.call(typePredicate, posPredicate, pos, distance, status).toList().stream();
        }
    }

    @WrapMethod(method = "findAllWithType")
    private Stream<Pair<Holder<PoiType>, BlockPos>> mt_region$syncFindAllWithType(
            Predicate<Holder<PoiType>> typePredicate, Predicate<BlockPos> posPredicate,
            BlockPos pos, int distance, PoiManager.Occupancy status,
            Operation<Stream<Pair<Holder<PoiType>, BlockPos>>> original) {
        synchronized (this) {
            return original.call(typePredicate, posPredicate, pos, distance, status).toList().stream();
        }
    }

    @WrapMethod(method = "findAllClosestFirstWithType")
    private Stream<Pair<Holder<PoiType>, BlockPos>> mt_region$syncFindAllClosestFirstWithType(
            Predicate<Holder<PoiType>> typePredicate, Predicate<BlockPos> posPredicate,
            BlockPos pos, int distance, PoiManager.Occupancy status,
            Operation<Stream<Pair<Holder<PoiType>, BlockPos>>> original) {
        synchronized (this) {
            return original.call(typePredicate, posPredicate, pos, distance, status).toList().stream();
        }
    }

    @WrapMethod(method = "getCountInRange")
    private long mt_region$syncGetCountInRange(Predicate<Holder<PoiType>> typePredicate,
                                              BlockPos pos, int distance, PoiManager.Occupancy status,
                                              Operation<Long> original) {
        synchronized (this) {
            return original.call(typePredicate, pos, distance, status);
        }
    }

    @WrapMethod(method = "exists")
    private boolean mt_region$syncExists(BlockPos pos, Predicate<Holder<PoiType>> typePredicate,
                                         Operation<Boolean> original) {
        synchronized (this) {
            return original.call(pos, typePredicate);
        }
    }

    @WrapMethod(method = "existsAtPosition")
    private boolean mt_region$syncExistsAtPosition(ResourceKey<PoiType> type, BlockPos pos,
                                                   Operation<Boolean> original) {
        synchronized (this) {
            return original.call(type, pos);
        }
    }

    @WrapMethod(method = "getType")
    private Optional<Holder<PoiType>> mt_region$syncGetType(BlockPos pos, Operation<Optional<Holder<PoiType>>> original) {
        synchronized (this) {
            return original.call(pos);
        }
    }

    @WrapMethod(method = "getFreeTickets")
    private int mt_region$syncGetFreeTickets(BlockPos pos, Operation<Integer> original) {
        synchronized (this) {
            return original.call(pos);
        }
    }

    @WrapMethod(method = "sectionsToVillage")
    private int mt_region$syncSectionsToVillage(SectionPos sectionPos, Operation<Integer> original) {
        synchronized (this) {
            return original.call(sectionPos);
        }
    }

    @WrapMethod(method = "tick")
    private void mt_region$syncTick(BooleanSupplier aheadOfTime, Operation<Void> original) {
        synchronized (this) {
            original.call(aheadOfTime);
        }
    }

    @WrapMethod(method = "checkConsistencyWithBlocks")
    private void mt_region$syncCheckConsistency(SectionPos sectionPos, LevelChunkSection section,
                                                Operation<Void> original) {
        synchronized (this) {
            original.call(sectionPos, section);
        }
    }

    @WrapMethod(method = "ensureLoadedAndValid")
    private void mt_region$syncEnsureLoaded(LevelReader levelReader, BlockPos pos, int coordinateOffset,
                                            Operation<Void> original) {
        if (Thanhhoa.mt_region.core.region.RegionEngine.isRegionWorker()) {
            // Worker không được nạp chunk (ServerChunkCacheMixin trả null -> IllegalStateException ở Level.getChunk).
            BlockPos immutablePos = pos.immutable();
            PoiManager self = (PoiManager) (Object) this;
            Thanhhoa.mt_region.core.region.LevelWriteBuffer.tryBuffer(
                    () -> self.ensureLoadedAndValid(levelReader, immutablePos, coordinateOffset));
            return;
        }
        synchronized (this) {
            original.call(levelReader, pos, coordinateOffset);
        }
    }
}
