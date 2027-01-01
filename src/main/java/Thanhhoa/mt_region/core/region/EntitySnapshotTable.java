package Thanhhoa.mt_region.core.region;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.List;

/**
 * Bảng Double-buffer Snapshot theo bố cục **SoA / ECS** (zero-allocation) cho {@link Entity} giữa các region.
 *
 * <p>Thay vì AoS ({@code Snapshot[]} heap object rời rạc gây 2 lần đuổi con trỏ mỗi lần đọc):
 * <ul>
 *   <li>Bảng băm mở {@code int[] keys -> int[] rows} (-1 = trống) trỏ tới chỉ số hàng dày đặc {@code 0..size-1}.</li>
 *   <li>Các "component" nằm liên tiếp trong các mảng song song: {@code ownerIds[]}, {@code xs[]}, {@code ys[]},
 *       {@code zs[]}, {@code positions[]}, {@code boxes[]}, {@code blockPositions[]}, {@code chunkPositions[]},
 *       {@code flags[]} (bit 0 = alive, bit 1 = removed).</li>
 *   <li>{@link EntitySnapshotReadMixin} đọc thẳng theo {@code int row} (không tạo hay đuổi object {@code Snapshot}).</li>
 * </ul>
 */
public final class EntitySnapshotTable {
    public static final boolean ENABLED =
            Boolean.parseBoolean(System.getProperty("mt_region.entitySnapshot", "true"));

    private static final byte FLAG_ALIVE = 1;
    private static final byte FLAG_REMOVED = 2;

    /** View object cho caller/test không đọc theo row; đường nóng Mixin dùng thẳng {@code findVisibleRow} + getter theo row. */
    public static final class Snapshot {
        public long ownerRegionId;
        public double x;
        public double y;
        public double z;
        public Vec3 position;
        public AABB boundingBox;
        public BlockPos blockPos;
        public ChunkPos chunkPos;
        public boolean alive;
        public boolean removed;

        void loadFrom(Table t, int row) {
            this.ownerRegionId = t.ownerIds[row];
            this.x = t.xs[row];
            this.y = t.ys[row];
            this.z = t.zs[row];
            this.position = t.positions[row];
            this.boundingBox = t.boxes[row];
            this.blockPos = t.blockPositions[row];
            this.chunkPos = t.chunkPositions[row];
            byte f = t.flags[row];
            this.alive = (f & FLAG_ALIVE) != 0;
            this.removed = (f & FLAG_REMOVED) != 0;
        }
    }

    static final class Table {
        // Bảng băm mở: keys[slot] -> dense row index (-1 = empty)
        int[] keys;
        int[] rows;
        int mask;

        // Các cột SoA / ECS dày đặc [0..size)
        long[] ownerIds;
        double[] xs;
        double[] ys;
        double[] zs;
        Vec3[] positions;
        AABB[] boxes;
        BlockPos[] blockPositions;
        ChunkPos[] chunkPositions;
        byte[] flags;

        int size;
        volatile boolean empty = true;

        Table(int initialCap) {
            int cap = 1;
            while (cap < initialCap) {
                cap <<= 1;
            }
            int colCap = Math.max(16, cap >> 1);
            this.keys = new int[cap];
            this.rows = new int[cap];
            Arrays.fill(this.rows, -1);
            this.mask = cap - 1;
            allocColumns(colCap);
        }

        private void allocColumns(int cap) {
            this.ownerIds = new long[cap];
            this.xs = new double[cap];
            this.ys = new double[cap];
            this.zs = new double[cap];
            this.positions = new Vec3[cap];
            this.boxes = new AABB[cap];
            this.blockPositions = new BlockPos[cap];
            this.chunkPositions = new ChunkPos[cap];
            this.flags = new byte[cap];
        }

        private void ensureColumnCapacity(int expectedItems) {
            int cur = ownerIds.length;
            if (expectedItems <= cur) {
                return;
            }
            int newCap = cur;
            while (newCap < expectedItems) {
                newCap <<= 1;
            }
            ownerIds = Arrays.copyOf(ownerIds, newCap);
            xs = Arrays.copyOf(xs, newCap);
            ys = Arrays.copyOf(ys, newCap);
            zs = Arrays.copyOf(zs, newCap);
            positions = Arrays.copyOf(positions, newCap);
            boxes = Arrays.copyOf(boxes, newCap);
            blockPositions = Arrays.copyOf(blockPositions, newCap);
            chunkPositions = Arrays.copyOf(chunkPositions, newCap);
            flags = Arrays.copyOf(flags, newCap);
        }

        void clearRefs() {
            if (size > 0) {
                Arrays.fill(positions, 0, size, null);
                Arrays.fill(boxes, 0, size, null);
                Arrays.fill(blockPositions, 0, size, null);
                Arrays.fill(chunkPositions, 0, size, null);
            }
            if (!empty) {
                Arrays.fill(rows, -1);
                empty = true;
            }
            size = 0;
        }

        void trimColumns(int prevSize, int usedSize) {
            if (prevSize > usedSize) {
                Arrays.fill(positions, usedSize, prevSize, null);
                Arrays.fill(boxes, usedSize, prevSize, null);
                Arrays.fill(blockPositions, usedSize, prevSize, null);
                Arrays.fill(chunkPositions, usedSize, prevSize, null);
            }
        }

        void resetFor(int expectedItems) {
            int need = expectedItems <= 0 ? 16 : expectedItems * 2;
            if (need > keys.length) {
                int cap = keys.length;
                while (cap < need) {
                    cap <<= 1;
                }
                keys = new int[cap];
                rows = new int[cap];
                mask = cap - 1;
            }
            Arrays.fill(rows, -1);
            ensureColumnCapacity(expectedItems);
            size = 0;
            empty = true;
        }

        void put(int entityId, long ownerRegionId, Vec3 pos, AABB bb, BlockPos blockPos, ChunkPos chunkPos,
                 boolean alive, boolean removed) {
            int slot = mix(entityId) & mask;
            int[] rs = this.rows;
            int[] ks = this.keys;
            while (rs[slot] >= 0 && ks[slot] != entityId) {
                slot = (slot + 1) & mask;
            }
            int row = rs[slot];
            if (row < 0) {
                row = size++;
                ks[slot] = entityId;
                rs[slot] = row;
            }
            ownerIds[row] = ownerRegionId;
            xs[row] = pos.x;
            ys[row] = pos.y;
            zs[row] = pos.z;
            positions[row] = pos;
            boxes[row] = bb;
            blockPositions[row] = blockPos;
            chunkPositions[row] = chunkPos;
            flags[row] = (byte) ((alive ? FLAG_ALIVE : 0) | (removed ? FLAG_REMOVED : 0));
        }

        int findVisibleRow(long actingRegionId, boolean includeSameRegion, int entityId) {
            if (empty) {
                return -1;
            }
            int m = this.mask;
            int slot = mix(entityId) & m;
            int[] rs = this.rows;
            int[] ks = this.keys;
            while (true) {
                int row = rs[slot];
                if (row < 0) {
                    return -1;
                }
                if (ks[slot] == entityId) {
                    return (!includeSameRegion && ownerIds[row] == actingRegionId) ? -1 : row;
                }
                slot = (slot + 1) & m;
            }
        }

        int findRow(int entityId) {
            if (empty) {
                return -1;
            }
            int m = this.mask;
            int slot = mix(entityId) & m;
            int[] rs = this.rows;
            int[] ks = this.keys;
            while (true) {
                int row = rs[slot];
                if (row < 0) {
                    return -1;
                }
                if (ks[slot] == entityId) {
                    return row;
                }
                slot = (slot + 1) & m;
            }
        }

        private static int mix(int x) {
            x ^= (x >>> 16);
            x *= 0x7feb352d;
            x ^= (x >>> 15);
            return x;
        }
    }

    private volatile Table front = new Table(64);
    private Table back = new Table(64);

    /**
     * Chỉ gọi trên Main ngay trước khi mở barrier {@code STAGE_POST}.
     * Đếm tổng số entity trước để reset bảng đúng kích thước 1 lần, không rehash giữa chừng.
     */
    public void captureStage(List<Region> stageRegions) {
        if (!ENABLED) {
            return;
        }
        int total = 0;
        for (int i = 0, rn = stageRegions.size(); i < rn; i++) {
            Region r = stageRegions.get(i);
            if (!r.closed && r.state == RegionState.ACTIVE) {
                total += r.entityTickQueue.size();
            }
        }
        Table next = this.back;
        if (total == 0) {
            next.clearRefs();
            this.back = this.front;
            this.front = next;
            return;
        }
        int prevSize = next.size;
        next.resetFor(total);
        for (int i = 0, rn = stageRegions.size(); i < rn; i++) {
            Region r = stageRegions.get(i);
            if (r.closed || r.state != RegionState.ACTIVE) {
                continue;
            }
            List<Entity> q = r.entityTickQueue;
            int en = q.size();
            if (en == 0) {
                continue;
            }
            long rid = r.id;
            for (int j = 0; j < en; j++) {
                Entity e = q.get(j);
                if (e != null) {
                    next.put(e.getId(), rid, e.position(), e.getBoundingBox(),
                            e.blockPosition(), e.chunkPosition(), e.isAlive(), e.isRemoved());
                }
            }
        }
        next.trimColumns(prevSize, next.size);
        next.empty = (next.size == 0);
        Table prev = this.front;
        this.front = next;
        this.back = prev;
    }

    // ---- Đường nóng SoA / ECS (zero pointer-chase vào object Snapshot) ----

    public int findVisibleRow(long actingRegionId, boolean actingEntitySharded, int entityId) {
        return this.front.findVisibleRow(actingRegionId, actingEntitySharded, entityId);
    }

    public double x(int row) {
        return this.front.xs[row];
    }

    public double y(int row) {
        return this.front.ys[row];
    }

    public double z(int row) {
        return this.front.zs[row];
    }

    public Vec3 position(int row) {
        return this.front.positions[row];
    }

    public AABB boundingBox(int row) {
        return this.front.boxes[row];
    }

    public BlockPos blockPos(int row) {
        return this.front.blockPositions[row];
    }

    public ChunkPos chunkPos(int row) {
        return this.front.chunkPositions[row];
    }

    public boolean isAlive(int row) {
        return (this.front.flags[row] & FLAG_ALIVE) != 0;
    }

    public boolean isRemoved(int row) {
        return (this.front.flags[row] & FLAG_REMOVED) != 0;
    }

    // ---- API tương thích cho caller/test ----

    public Snapshot getVisible(long actingRegionId, boolean actingEntitySharded, int entityId) {
        Table t = this.front;
        int row = t.findVisibleRow(actingRegionId, actingEntitySharded, entityId);
        if (row < 0) {
            return null;
        }
        Snapshot s = new Snapshot();
        s.loadFrom(t, row);
        return s;
    }

    public Snapshot getForeign(long actingRegionId, int entityId) {
        return getVisible(actingRegionId, false, entityId);
    }

    public Snapshot getForeign(Region actingRegion, int entityId) {
        if (!ENABLED || actingRegion == null) {
            return null;
        }
        return getVisible(actingRegion.id, actingRegion.entitySharded, entityId);
    }

    public Snapshot get(int entityId) {
        if (!ENABLED) {
            return null;
        }
        Table t = this.front;
        int row = t.findRow(entityId);
        if (row < 0) {
            return null;
        }
        Snapshot s = new Snapshot();
        s.loadFrom(t, row);
        return s;
    }

    public int size() {
        return this.front.size;
    }

    public void clear() {
        this.front = new Table(64);
        this.back = new Table(64);
    }
}
