package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.region.ChunkIndex;
import Thanhhoa.mt_region.core.region.RegionEngine;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hạ tầng đọc chunk lock-free cho thread region (multi-thread).
 * Chỉ kích hoạt khi RegionEngine.isRegionWorker() == true; trên Main-thread hiện tại hoàn toàn đi qua vanilla.
 */
@Mixin(ServerChunkCache.class)
public abstract class ServerChunkCacheMixin {
    @Shadow
    @Final
    private ServerLevel level;

    @Shadow
    @Final
    public ChunkMap chunkMap;

    @Inject(method = "getChunkNow", at = @At("HEAD"), cancellable = true)
    private void mt_region$getChunkNow(int chunkX, int chunkZ, CallbackInfoReturnable<LevelChunk> cir) {
        if (!RegionEngine.isRegionWorker() || !(this.level instanceof RegionGateProvider provider)) {
            return;
        }
        var gate = provider.mt_region$getGate();
        if (gate == null) {
            return;
        }
        ChunkIndex.ChunkEntry entry = gate.engine().chunkIndex.getEntry(ChunkPos.asLong(chunkX, chunkZ));
        cir.setReturnValue(entry != null ? entry.chunk : null);
    }

    @Inject(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;", at = @At("HEAD"), cancellable = true)
    private void mt_region$getChunk(int chunkX, int chunkZ, ChunkStatus requiredStatus, boolean load, CallbackInfoReturnable<ChunkAccess> cir) {
        if (!RegionEngine.isRegionWorker() || !(this.level instanceof RegionGateProvider provider)) {
            return;
        }
        var gate = provider.mt_region$getGate();
        if (gate == null) {
            return;
        }
        long ck = ChunkPos.asLong(chunkX, chunkZ);
        ChunkIndex.ChunkEntry entry = gate.engine().chunkIndex.getEntry(ck);
        if (entry != null && entry.chunk != null) {
            cir.setReturnValue(entry.chunk);
            return;
        }
        // Fallback lock-free đọc chunk trung gian (vd: ProtoChunk EMPTY/FEATURES) từ visibleChunkMap của ChunkMap.
        ChunkHolder holder = this.chunkMap.getVisibleChunkIfPresent(ck);
        if (holder != null) {
            ChunkAccess access = holder.getChunkIfPresentUnchecked(requiredStatus);
            if (access != null) {
                cir.setReturnValue(access);
                return;
            }
        }
        // Không bao giờ fallback về vanilla blocking trên thread region (tránh deadlock Main <-> Region).
        cir.setReturnValue(null);
    }

    @Inject(method = "hasChunk", at = @At("HEAD"), cancellable = true)
    private void mt_region$hasChunk(int chunkX, int chunkZ, CallbackInfoReturnable<Boolean> cir) {
        if (!RegionEngine.isRegionWorker() || !(this.level instanceof RegionGateProvider provider)) {
            return;
        }
        var gate = provider.mt_region$getGate();
        if (gate == null) {
            return;
        }
        ChunkIndex.ChunkEntry entry = gate.engine().chunkIndex.getEntry(ChunkPos.asLong(chunkX, chunkZ));
        cir.setReturnValue(entry != null && entry.chunk != null);
    }
}
