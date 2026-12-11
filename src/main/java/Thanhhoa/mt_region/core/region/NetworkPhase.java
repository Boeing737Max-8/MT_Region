package Thanhhoa.mt_region.core.region;

import Thanhhoa.mt_region.api.MultiblockAdapter;
import Thanhhoa.mt_region.core.gate.RegionGateProvider;
import Thanhhoa.mt_region.manager.RegionManager;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;

/** Đưa tick mạng ống Mekanism vào cùng cơ chế mượn chunk của multiblock. Chỉ Main gọi offer/run. */
public final class NetworkPhase {
    private static final Map<ServerLevel, MultiblockCore> PENDING = new LinkedHashMap<>();

    private static final MultiblockAdapter ADAPTER = new MultiblockAdapter() {
        @Override
        public Object groupOf(BlockEntity be) {
            return null;
        }

        @Override
        public LongSet footprint(Object network) {
            LongSet chunks = new LongOpenHashSet();
            for (long pos : ((Long2ObjectMap<?>) field(network, "positionedTransmitters")).keySet()) {
                chunks.add(ChunkPos.asLong(BlockPos.of(pos)));
            }
            return chunks;
        }

        @Override
        public boolean unstable(Object network) {
            return false;
        }
    };

    private NetworkPhase() {}

    public static void offer(Object network) {
        Long2ObjectMap<?> pipes = (Long2ObjectMap<?>) field(network, "positionedTransmitters");
        if (!(field(network, "world") instanceof ServerLevel level) || pipes.isEmpty()) {
            update(network);
            return;
        }
        BlockPos anchor = BlockPos.of(pipes.keySet().iterator().nextLong());
        PENDING.computeIfAbsent(level, l -> new MultiblockCore()).offerGroup(network, ADAPTER, new TickingBlockEntity() {
            @Override
            public void tick() {
                update(network);
            }

            @Override
            public boolean isRemoved() {
                return false;
            }

            @Override
            public BlockPos getPos() {
                return anchor;
            }

            @Override
            public String getType() {
                return "mt_region:network";
            }
        });
    }

    public static void run() {
        PENDING.forEach((level, core) -> {
            RegionGateProvider provider = (RegionGateProvider) level;
            RegionManager m = provider.mt_region$getManager();
            core.run(m == null ? null : m.driver(), provider.mt_region$getGate().engine());
        });
        PENDING.clear();
    }

    private static void update(Object network) {
        try {
            network.getClass().getMethod("onUpdate").invoke(network);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Mạng ống tick lỗi", e);
        }
    }

    private static Object field(Object target, String name) {
        for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException e) {
                // tìm tiếp ở lớp cha
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException("Mekanism đổi API: " + name);
    }
}
