package Thanhhoa.mt_region.core.gate;

import Thanhhoa.mt_region.core.region.ChunkIndex;
import Thanhhoa.mt_region.core.region.MultiblockCore;
import Thanhhoa.mt_region.core.region.Region;
import Thanhhoa.mt_region.core.region.RegionEngine;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

/**
 * Điểm quyết định DUY NHẤT cho việc "tick này chạy ở đâu" (entity, block entity, scheduled block/fluid, random).
 * Trước đây mỗi mixin tự lặp lại cùng một chuỗi: kiểm tra relay, kiểm tra sở hữu, xếp hàng trên Main, rồi gửi Handoff.
 *
 * <p>Cách dùng trong mixin (không cấp phát, an toàn cho đường nóng trên worker):
 * <pre>
 *   switch (TickRouter.classify(gate, chunkKey)) {
 *       case PASS  -&gt; return;              // vanilla chạy
 *       case OWNED -&gt; ...;                 // đang trong worker của region chủ chunk: chạy tại chỗ
 *       default    -&gt; {
 *           Region t = TickRouter.claim(gate, chunkKey, PHASE_x);   // Main: xếp vào hàng đợi phẳng của region
 *           if (t != null) { t.xQueue.add(...); cancel; }
 *           else if (TickRouter.settle(gate, gate.post(handoff))) cancel;   // đường Handoff
 *       }
 *   }
 * </pre>
 */
public final class TickRouter {

    public enum Route {
        /** Engine không can thiệp (chưa live, tắt multi-thread, hoặc đang trong relay): chạy vanilla. */
        PASS,
        /** Đang ở worker của region chủ chunk: chạy tại chỗ. */
        OWNED,
        /** Cần chuyển cho region chủ chunk: claim() nếu đang ở Main, không được thì Handoff. */
        DISPATCH,
        /** Bị ép ở lại luồng hiện tại (người chơi, mod chưa được ACL cho chạy song song): chạy vanilla. */
        MAIN,
        /** Đã được phase multiblock nhận: caller không tick nữa. */
        MULTIBLOCK
    }

    /** Cờ "đang chạy một tick đã được chuyển tới", để mixin không chặn lại chính lời gọi relay. Dùng chung mọi loại tick. */
    private static final ThreadLocal<Boolean> RELAYING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private TickRouter() {}

    /** Cổng cho block entity: multiblock, rồi ACL, rồi quyền sở hữu chunk + kiểm tra hàng xóm 3x3 đã nạp. */
    public static Route route(RegionGate gate, long chunkKey, Level level, TickingBlockEntity ticker, MultiblockCore multiblocks) {
        if (MultiblockCore.mayMatchType(ticker.getType()) && multiblocks.offer(level.getBlockEntity(ticker.getPos()), ticker)) {
            return Route.MULTIBLOCK;
        }
        if (ModAcl.blockEntityOnMain(level, ticker)) {
            return Route.MAIN;
        }
        Route r = classify(gate, chunkKey);
        if (r == Route.DISPATCH) {
            ChunkIndex.ChunkEntry self = gate.engine().chunkIndex.getEntry(chunkKey);
            if (self == null || (self.chunk != null && self.loadedNeighbors < 8)) {
                return Route.MAIN;
            }
        }
        return r;
    }

    /** Cổng cho entity: người chơi (kể cả đang cưỡi) và mod chưa được ACL cho phép ở lại Main. */
    public static Route route(RegionGate gate, long chunkKey, Entity entity) {
        if (entity instanceof ServerPlayer) {
            return Route.MAIN;
        }
        if (entity.isVehicle()) {
            for (Entity passenger : entity.getIndirectPassengers()) {
                if (passenger instanceof ServerPlayer) {
                    return Route.MAIN;
                }
            }
        }
        if (ModAcl.entityOnMain(entity)) {
            return Route.MAIN;
        }
        return classify(gate, chunkKey);
    }

    public static Route classify(RegionGate gate, long chunkKey) {
        if (RELAYING.get()) {
            return Route.PASS;
        }
        RegionEngine engine = gate.engine();
        if (!engine.isLive()) {
            return Route.PASS;
        }
        if (engine.acting() != null) {
            return gate.owns(chunkKey) ? Route.OWNED : Route.DISPATCH;
        }
        return RegionEngine.MULTI_THREAD_ENABLED ? Route.DISPATCH : Route.PASS;
    }

    /**
     * Chỉ trên Main (acting == null): tìm region chủ chunk, đánh dấu có việc ở pha và trả về để caller tự add vào hàng
     * đợi phẳng của nó. Trả null khi không xếp được (đang ở worker, chunk chưa ready, region đang đóng).
     */
    public static Region claim(RegionGate gate, long chunkKey, int phase) {
        RegionEngine engine = gate.engine();
        Region target = engine.resolvePhaseTarget(chunkKey);
        if (target == null) {
            return null;
        }
        engine.markPhasePending(phase, target);
        engine.metrics.routed.increment();
        return target;
    }

    /** Ghi số liệu cho kết quả gửi Handoff. true = đã gửi (caller hủy tick vanilla), false = chunk chưa đăng ký (fail-open). */
    public static boolean settle(RegionGate gate, boolean sent) {
        if (sent) {
            gate.engine().metrics.routed.increment();
        } else {
            gate.engine().metrics.dropped.increment();
        }
        return sent;
    }

    public static boolean isRelaying() {
        return RELAYING.get();
    }

    /** Chạy một tick đã được chuyển tới, với cờ relay bật (khôi phục giá trị cũ khi xong). */
    public static void relay(Runnable tick) {
        boolean prev = RELAYING.get();
        RELAYING.set(Boolean.TRUE);
        try {
            tick.run();
        } finally {
            RELAYING.set(prev);
        }
    }

    public static Handoff handoff(long chunkKey, Runnable work) {
        return new Handoff() {
            @Override
            public long chunkKey() {
                return chunkKey;
            }

            @Override
            public void run(Region owner) {
                work.run();
            }
        };
    }
}
