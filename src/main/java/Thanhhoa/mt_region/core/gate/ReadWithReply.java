package Thanhhoa.mt_region.core.gate;

import Thanhhoa.mt_region.core.region.Region;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Mục 15.3: Pattern Handoff đọc dữ liệu xuyên biên region (read-with-reply, tổng trễ 2 tick).
 *
 * <pre>
 * Region A (replyChunk) cần đọc dữ liệu tại targetChunk thuộc Region B:
 *   1. A gọi request() -> gửi ReadHandoff vào inbox của B.
 *   2. Tick B: B chạy reader.apply(B), đóng gói kết quả vào ReplyHandoff gửi về replyChunk (inbox A).
 *   3. Tick A (+1): A chạy onReply.accept(result).
 * </pre>
 */
public final class ReadWithReply {
    private ReadWithReply() {}

    /**
     * Gửi yêu cầu đọc từ {@code replyChunk} sang {@code targetChunk} và nhận kết quả qua {@code onReply}.
     * Nếu {@code gate.owns(targetChunk)} đang đúng (cùng region hoặc ngoài driver trên Main), đọc và trả ngay tại chỗ.
     *
     * @return false nếu chunk đích chưa đăng ký/đã unload nên không thể gửi.
     */
    public static <T> boolean request(
            RegionGate gate,
            long targetChunk,
            long replyChunk,
            Function<Region, T> reader,
            Consumer<T> onReply
    ) {
        if (gate == null || reader == null || onReply == null) {
            return false;
        }
        if (gate.owns(targetChunk)) {
            Region owner = gate.engine().acting();
            if (owner == null) {
                owner = gate.engine().chunkIndex.regionOf(targetChunk);
            }
            T result = reader.apply(owner);
            onReply.accept(result);
            return true;
        }
        int nextHop = gate.engine().currentHop() + 1;
        return gate.post(new Handoff() {
            @Override
            public long chunkKey() {
                return targetChunk;
            }

            @Override
            public boolean inStage() {
                return true;
            }

            @Override
            public int hop() {
                return nextHop;
            }

            @Override
            public void run(Region targetOwner) {
                T result = reader.apply(targetOwner);
                int replyHop = gate.engine().currentHop() + 1;
                gate.post(new Handoff() {
                    @Override
                    public long chunkKey() {
                        return replyChunk;
                    }

                    @Override
                    public boolean inStage() {
                        return true;
                    }

                    @Override
                    public int hop() {
                        return replyHop;
                    }

                    @Override
                    public void run(Region replyOwner) {
                        onReply.accept(result);
                    }
                });
            }
        });
    }

    /**
     * Tiện ích đọc BlockEntity xuyên biên region: đọc {@link BlockEntity} tại {@code targetPos}
     * trên region chủ rồi trả snapshot {@code T} về {@code replyChunk}.
     */
    public static <T> boolean requestBlockEntity(
            RegionGate gate,
            ServerLevel level,
            BlockPos targetPos,
            long replyChunk,
            Function<BlockEntity, T> extractor,
            Consumer<T> onReply
    ) {
        if (level == null || targetPos == null || extractor == null) {
            return false;
        }
        long targetChunk = ChunkPos.asLong(targetPos);
        return request(
                gate,
                targetChunk,
                replyChunk,
                owner -> extractor.apply(level.getBlockEntity(targetPos)),
                onReply
        );
    }
}
