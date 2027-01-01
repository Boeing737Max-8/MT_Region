package Thanhhoa.mt_region.util;

import Thanhhoa.mt_region.core.gate.Handoff;
import Thanhhoa.mt_region.core.gate.RegionGate;
import Thanhhoa.mt_region.core.region.Region;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;

/**
 * Giao thức chuyển vật phẩm xuyên biên cho Hopper/Dropper trên worker (KHÔNG đẩy về Main, KHÔNG gộp chunk):
 * - Gửi bản sao ItemStack + ghi nhận vào {@link Region#inTransit}.
 * - Chạy ngay trong stage bằng {@code inStage() == true}.
 * - Kiểm tra {@code boolean} của {@code gate.post} ở cả 2 chiều; khi reply về, tra lại BlockEntity tại
 *   {@code fromPos} khớp với {@code expectedBe} rồi mới hoàn trả hoặc đặt cooldown.
 */
public final class ContainerTransferHelper {
    private ContainerTransferHelper() {}

    public static void sendContainerItem(
            RegionGate gate,
            Level level,
            long fromChunk,
            BlockPos fromPos,
            BlockEntity expectedBe,
            long toChunk,
            BlockPos toPos,
            Direction insertSide,
            ItemStack payload,
            Runnable onSuccess,
            Runnable onReleaseWaiting
    ) {
        Region acting = gate.engine().acting();
        long transitId = (acting != null) ? acting.putInTransit(fromChunk, payload) : 0L;
        BlockPos immutableFrom = fromPos.immutable();
        BlockPos immutableTo = toPos.immutable();
        ItemStack copy = payload.copy();
        int sendHop = gate.engine().currentHop() + 1;

        boolean sent = gate.post(new Handoff() {
            @Override
            public long chunkKey() {
                return toChunk;
            }

            @Override
            public boolean inStage() {
                return true;
            }

            @Override
            public int hop() {
                return sendHop;
            }

            @Override
            public void run(Region targetOwner) {
                Container dst = HopperBlockEntity.getContainerAt(level, immutableTo);
                ItemStack rest;
                if (dst != null) {
                    int before = copy.getCount();
                    rest = HopperBlockEntity.addItem(null, dst, copy, insertSide);
                    if (rest.getCount() != before) {
                        dst.setChanged();
                    }
                } else {
                    rest = copy;
                }
                ItemStack replyPayload = rest.isEmpty() ? ItemStack.EMPTY : rest.copy();
                int replyHop = gate.engine().currentHop() + 1;

                boolean replySent = gate.post(new Handoff() {
                    @Override
                    public long chunkKey() {
                        return fromChunk;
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
                    public void run(Region sourceOwner) {
                        if (transitId != 0L) {
                            sourceOwner.removeInTransit(transitId);
                        }
                        BlockEntity current = level.getBlockEntity(immutableFrom);
                        if (current == expectedBe && !current.isRemoved()) {
                            if (onReleaseWaiting != null) {
                                onReleaseWaiting.run();
                            }
                            if (replyPayload.isEmpty()) {
                                if (onSuccess != null) {
                                    onSuccess.run();
                                }
                            } else if (current instanceof Container srcContainer) {
                                ItemStack leftover = HopperBlockEntity.addItem(null, srcContainer, replyPayload, null);
                                srcContainer.setChanged();
                                if (!leftover.isEmpty()) {
                                    drop(level, immutableFrom, leftover);
                                }
                            } else {
                                drop(level, immutableFrom, replyPayload);
                            }
                        } else if (!replyPayload.isEmpty()) {
                            drop(level, immutableFrom, replyPayload);
                        }
                    }
                });

                if (!replySent && !replyPayload.isEmpty()) {
                    // Chunk nguồn đã unload trong lúc reply bay về: thả đồ ở đích trên worker đang giữ đích.
                    drop(level, immutableTo, replyPayload);
                }
            }
        });

        if (!sent) {
            if (acting != null && transitId != 0L) {
                acting.removeInTransit(transitId);
            }
            if (onReleaseWaiting != null) {
                onReleaseWaiting.run();
            }
            if (expectedBe instanceof Container srcContainer && !expectedBe.isRemoved()) {
                ItemStack leftover = HopperBlockEntity.addItem(null, srcContainer, payload, null);
                srcContainer.setChanged();
                if (!leftover.isEmpty()) {
                    drop(level, immutableFrom, leftover);
                }
            } else {
                drop(level, immutableFrom, payload);
            }
        }
    }

    /** Hút 1 item từ nửa rương ở chunk khác về hopper nguồn (dùng cho rương đôi vắt biên chunk). */
    public static void pullFromForeignHalfChest(
            RegionGate gate,
            Level level,
            long fromChunk,
            BlockPos hopperPos,
            HopperBlockEntity expectedHopper,
            long otherChunk,
            BlockPos otherChestPos,
            Runnable onReleaseWaiting
    ) {
        BlockPos immutableHopperPos = hopperPos.immutable();
        BlockPos immutableOtherPos = otherChestPos.immutable();
        int sendHop = gate.engine().currentHop() + 1;

        boolean sent = gate.post(new Handoff() {
            @Override
            public long chunkKey() {
                return otherChunk;
            }

            @Override
            public boolean inStage() {
                return true;
            }

            @Override
            public int hop() {
                return sendHop;
            }

            @Override
            public void run(Region targetOwner) {
                if (!(level.getBlockEntity(immutableOtherPos) instanceof Container otherContainer)) {
                    releaseOnly(gate, level, fromChunk, immutableHopperPos, expectedHopper, onReleaseWaiting);
                    return;
                }
                ItemStack pulled = ItemStack.EMPTY;
                for (int i = 0; i < otherContainer.getContainerSize(); i++) {
                    ItemStack s = otherContainer.getItem(i);
                    if (!s.isEmpty()) {
                        pulled = otherContainer.removeItem(i, 1);
                        if (!pulled.isEmpty()) {
                            otherContainer.setChanged();
                            break;
                        }
                    }
                }
                if (pulled.isEmpty()) {
                    releaseOnly(gate, level, fromChunk, immutableHopperPos, expectedHopper, onReleaseWaiting);
                    return;
                }
                ItemStack toSend = pulled.copy();
                int replyHop = gate.engine().currentHop() + 1;
                boolean replySent = gate.post(new Handoff() {
                    @Override
                    public long chunkKey() {
                        return fromChunk;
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
                    public void run(Region sourceOwner) {
                        BlockEntity current = level.getBlockEntity(immutableHopperPos);
                        if (current == expectedHopper && !current.isRemoved()) {
                            if (onReleaseWaiting != null) {
                                onReleaseWaiting.run();
                            }
                            ItemStack rest = HopperBlockEntity.addItem(null, expectedHopper, toSend, null);
                            expectedHopper.setChanged();
                            if (!rest.isEmpty()) {
                                // Hopper đầy lúc reply về: trả lại nửa rương bên kia hoặc drop (không lặp ping-pong vô hạn).
                                ItemStack toReturn = rest.copy();
                                boolean returnSent = gate.post(new Handoff() {
                                    @Override
                                    public long chunkKey() {
                                        return otherChunk;
                                    }

                                    @Override
                                    public boolean inStage() {
                                        return true;
                                    }

                                    @Override
                                    public int hop() {
                                        return gate.engine().currentHop() + 1;
                                    }

                                    @Override
                                    public void run(Region owner) {
                                        if (level.getBlockEntity(immutableOtherPos) instanceof Container dst) {
                                            ItemStack leftover = HopperBlockEntity.addItem(null, dst, toReturn, Direction.UP);
                                            dst.setChanged();
                                            if (!leftover.isEmpty()) {
                                                drop(level, immutableOtherPos, leftover);
                                            }
                                        } else {
                                            drop(level, immutableOtherPos, toReturn);
                                        }
                                    }
                                });
                                if (!returnSent) {
                                    drop(level, immutableHopperPos, toReturn);
                                }
                            }
                        } else {
                            drop(level, immutableHopperPos, toSend);
                        }
                    }
                });
                if (!replySent) {
                    ItemStack leftover = HopperBlockEntity.addItem(null, otherContainer, toSend, null);
                    otherContainer.setChanged();
                    if (!leftover.isEmpty()) {
                        drop(level, immutableOtherPos, leftover);
                    }
                }
            }
        });

        if (!sent && onReleaseWaiting != null) {
            onReleaseWaiting.run();
        }
    }

    private static void releaseOnly(RegionGate gate, Level level, long fromChunk, BlockPos hopperPos,
                                    BlockEntity expectedHopper, Runnable onReleaseWaiting) {
        int replyHop = gate.engine().currentHop() + 1;
        boolean sent = gate.post(new Handoff() {
            @Override
            public long chunkKey() {
                return fromChunk;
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
            public void run(Region sourceOwner) {
                BlockEntity current = level.getBlockEntity(hopperPos);
                if (current == expectedHopper && !current.isRemoved() && onReleaseWaiting != null) {
                    onReleaseWaiting.run();
                }
            }
        });
        if (!sent && onReleaseWaiting != null) {
            onReleaseWaiting.run();
        }
    }

    private static void drop(Level level, BlockPos pos, ItemStack stack) {
        Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack);
    }
}
