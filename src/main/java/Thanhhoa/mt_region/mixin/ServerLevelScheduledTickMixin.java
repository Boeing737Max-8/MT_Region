package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.gate.ModAcl;
import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.core.gate.TickRouter;
import Thanhhoa.mt_region.core.region.LevelWriteBuffer;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Đẩy scheduled block tick, fluid tick và random tick từ Server thread sang Region worker sở hữu chunk.
 * Quyết định chạy ở đâu nằm trong {@link TickRouter}; tickBlock và tickFluid dùng chung một đường.
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelScheduledTickMixin {

    @Shadow
    protected abstract void tickBlock(BlockPos pos, Block block);

    @Shadow
    protected abstract void tickFluid(BlockPos pos, Fluid fluid);

    /**
     * Random tick theo chunk: Main chỉ xếp chunk vào hàng đợi RANDOM của region chủ, worker của region tự chạy
     * tickChunk ở barrier (trước blockEvents, đúng vị trí vanilla). Không touchChunk: random tick chạy ở mọi chunk
     * mọi tick, sẽ làm region không bao giờ nhả cạnh/tách. Không có đường Handoff: không xếp được thì chạy vanilla.
     */
    @Inject(method = "tickChunk", at = @At("HEAD"), cancellable = true)
    private void mt_region$dispatchTickChunk(LevelChunk chunk, int randomTickSpeed, CallbackInfo ci) {
        ServerLevel self = (ServerLevel) (Object) this;
        // Lọc nhanh chunk rỗng / không có section randomTick khi trời quang: khỏi gọi claim() hay đẩy vào stageBuf.
        if (!self.isRaining() && !self.isThundering()) {
            if (randomTickSpeed <= 0 || !mt_region$hasRandomTickingSection(chunk)) {
                ci.cancel();
                return;
            }
        }
        RegionGate gate = mt_region$gate();
        if (gate == null) {
            return;
        }
        long chunkKey = chunk.getPos().toLong();
        if (TickRouter.classify(gate, chunkKey) != TickRouter.Route.DISPATCH) {
            return;
        }
        Region target = TickRouter.claim(gate, chunkKey, RegionEngine.PHASE_RANDOM);
        if (target != null) {
            target.randomTickSpeed = randomTickSpeed;
            target.randomTickQueue.add(chunk);
            ci.cancel();
        }
    }

    @Unique
    private static boolean mt_region$hasRandomTickingSection(LevelChunk chunk) {
        var sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            var s = sections[i];
            if (s != null && s.isRandomlyTicking()) {
                return true;
            }
        }
        return false;
    }

    @Inject(method = "tickBlock", at = @At("HEAD"), cancellable = true)
    private void mt_region$dispatchTickBlock(BlockPos pos, Block block, CallbackInfo ci) {
        RegionGate gate = mt_region$gate();
        if (gate == null || ModAcl.blockOnMain(block)) {
            return;
        }
        long chunkKey = ChunkPos.asLong(pos);
        switch (TickRouter.classify(gate, chunkKey)) {
            case PASS -> {
            }
            case OWNED -> gate.touchChunk(chunkKey);
            case DISPATCH -> {
                BlockPos immutable = pos.immutable();
                if (mt_region$routeScheduled(gate, chunkKey, () -> tickBlock(immutable, block))) {
                    ci.cancel();
                }
            }
        }
    }

    @Inject(method = "tickFluid", at = @At("HEAD"), cancellable = true)
    private void mt_region$dispatchTickFluid(BlockPos pos, Fluid fluid, CallbackInfo ci) {
        RegionGate gate = mt_region$gate();
        if (gate == null || ModAcl.fluidOnMain(fluid)) {
            return;
        }
        long chunkKey = ChunkPos.asLong(pos);
        switch (TickRouter.classify(gate, chunkKey)) {
            case PASS -> {
            }
            case OWNED -> gate.touchChunk(chunkKey);
            case DISPATCH -> {
                BlockPos immutable = pos.immutable();
                if (mt_region$routeScheduled(gate, chunkKey, () -> tickFluid(immutable, fluid))) {
                    ci.cancel();
                }
            }
        }
    }

    /**
     * Random tick chạy theo cả chunk trên worker, nên chặn ở từng block: block của mod chưa khai được hoãn về Main
     * ngay sau barrier. Trên Main thì tryBuffer trả false và tick chạy tại chỗ.
     */
    @Redirect(method = "tickChunk", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;randomTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/util/RandomSource;)V"))
    private void mt_region$randomTickBlock(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (RegionEngine.isRegionWorker() && ModAcl.blockOnMain(state.getBlock())) {
            if (LevelWriteBuffer.tryBufferRandomBlock(level, pos, state)) {
                return;
            }
        }
        state.randomTick(level, pos, random);
    }

    @Redirect(method = "tickChunk", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/material/FluidState;randomTick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/util/RandomSource;)V"))
    private void mt_region$randomTickFluid(FluidState state, Level level, BlockPos pos, RandomSource random) {
        if (RegionEngine.isRegionWorker() && ModAcl.fluidOnMain(state.getType())) {
            if (LevelWriteBuffer.tryBufferRandomFluid(level, pos, state)) {
                return;
            }
        }
        state.randomTick(level, pos, random);
    }

    /** Xếp scheduled tick vào hàng đợi của region (Main), không được thì gửi Handoff. true = đã chuyển đi. */
    @Unique
    private boolean mt_region$routeScheduled(RegionGate gate, long chunkKey, Runnable tick) {
        Region target = TickRouter.claim(gate, chunkKey, RegionEngine.PHASE_SCHEDULED);
        if (target != null) {
            target.scheduledWork().add(() -> {
                gate.touchChunk(chunkKey);
                TickRouter.relay(tick);
            });
            return true;
        }
        return TickRouter.settle(gate, gate.post(TickRouter.handoff(chunkKey, () -> TickRouter.relay(tick))));
    }

    /** Gate của level này, hoặc null khi tắt multi-thread (khi đó scheduled/random tick luôn chạy vanilla). */
    @Unique
    private RegionGate mt_region$gate() {
        if (!RegionEngine.MULTI_THREAD_ENABLED || !(this instanceof RegionGateProvider provider)) {
            return null;
        }
        return provider.mt_region$getGate();
    }
}
