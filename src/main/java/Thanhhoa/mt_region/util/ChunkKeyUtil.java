package Thanhhoa.mt_region.util;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;

/**
 * Các hàm tiện ích dùng chung cho chunkKey, footprint và hash cặp region.
 */
public final class ChunkKeyUtil {
    private ChunkKeyUtil() {}

    public static long pairHash(long idA, long idB) {
        long min = Math.min(idA, idB);
        long max = Math.max(idA, idB);
        return (min * 0x9E3779B97F4A7C15L) ^ max;
    }

    public static void addWithAdjacentChunks(LongOpenHashSet out, BlockPos pos) {
        int cx = pos.getX() >> 4;
        int cz = pos.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                out.add(ChunkPos.asLong(cx + dx, cz + dz));
            }
        }
    }

    public static long[] explosionFootprint(double x, double z, float radius) {
        int minCx = Mth.floor(x - radius * 2.0F - 1.0F) >> 4;
        int maxCx = Mth.floor(x + radius * 2.0F + 1.0F) >> 4;
        int minCz = Mth.floor(z - radius * 2.0F - 1.0F) >> 4;
        int maxCz = Mth.floor(z + radius * 2.0F + 1.0F) >> 4;

        LongOpenHashSet chunks = new LongOpenHashSet();
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                chunks.add(ChunkPos.asLong(cx, cz));
            }
        }
        return chunks.toLongArray();
    }

    public static final class Box {
        private int minX = Integer.MAX_VALUE;
        private int minZ = Integer.MAX_VALUE;
        private int maxX = Integer.MIN_VALUE;
        private int maxZ = Integer.MIN_VALUE;

        public void include(BlockPos pos) {
            int x = pos.getX();
            int z = pos.getZ();
            if (x < minX) minX = x;
            if (z < minZ) minZ = z;
            if (x > maxX) maxX = x;
            if (z > maxZ) maxZ = z;
        }

        public long[] chunks(int expandBlocks) {
            if (minX > maxX) {
                return new long[0];
            }
            int minCx = (minX - expandBlocks) >> 4;
            int maxCx = (maxX + expandBlocks) >> 4;
            int minCz = (minZ - expandBlocks) >> 4;
            int maxCz = (maxZ + expandBlocks) >> 4;
            LongOpenHashSet out = new LongOpenHashSet();
            for (int cx = minCx; cx <= maxCx; cx++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    out.add(ChunkPos.asLong(cx, cz));
                }
            }
            return out.toLongArray();
        }
    }
}
