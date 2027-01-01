package Thanhhoa.mt_region.core.region;

import Thanhhoa.mt_region.core.gate.Handoff;
import Thanhhoa.mt_region.core.link.EdgeLevel;
import Thanhhoa.mt_region.core.link.EdgeSet;
import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;

import java.util.List;
import java.util.function.LongPredicate;

/** Các Handoff cấu trúc (cạnh, unload, DIRTY, gộp). Tách nguyên logic từ RegionEngine. */
final class EngineHandoffs {
    private EngineHandoffs() {}

    static final class AddEdgeHandoff implements Handoff {
        private final RegionEngine engine;
        private final long chunkKey;
        private final long a;
        private final long b;
        private final EdgeLevel level;
        private final Object owner;
        private int tries;

        AddEdgeHandoff(RegionEngine engine, long chunkKey, long a, long b, EdgeLevel level, Object owner) {
            this.engine = engine;
            this.chunkKey = chunkKey;
            this.a = a;
            this.b = b;
            this.level = level;
            this.owner = owner;
        }

        @Override
        public long chunkKey() {
            return chunkKey;
        }

        @Override
        public void run(Region region) {
            Region ra = engine.chunkIndex.regionOf(a);
            Region rb = engine.chunkIndex.regionOf(b);
            if (ra == null || rb == null) {
                engine.metrics.dropped.increment(); // một đầu đã unload
                if (region.chunks.size() > 1) {
                    region.splitCheck = true;
                    engine.watch.add(region);
                }
                return;
            }
            if (ra != region || rb != region) {
                // Đầu kia chưa gộp tới (hoặc gộp bị hoãn): thử lại, không ghi cạnh vượt biên (I7).
                if (++tries <= RegionEngine.ADD_EDGE_MAX_TRIES) {
                    engine.defer(1, () -> engine.send(this));
                } else {
                    engine.metrics.staleUse.increment();
                    if (region.chunks.size() > 1) {
                        region.splitCheck = true;
                        engine.watch.add(region);
                    }
                }
                return;
            }
            region.edges.addOrTouch(a, b, level, engine.tick(), owner);
            engine.watch.add(region);
        }
    }

    static final class RemoveEdgeHandoff implements Handoff {
        private final RegionEngine engine;
        private final long chunkKey;
        private final long a;
        private final long b;
        private final Object owner;

        RemoveEdgeHandoff(RegionEngine engine, long chunkKey, long a, long b, Object owner) {
            this.engine = engine;
            this.chunkKey = chunkKey;
            this.a = a;
            this.b = b;
            this.owner = owner;
        }

        @Override
        public long chunkKey() {
            return chunkKey;
        }

        @Override
        public void run(Region region) {
            if (region.edges.remove(a, b, EdgeLevel.FAR, owner)) {
                region.splitCheck = true;
                engine.watch.add(region);
            }
        }
    }

    static final class TouchEdgeHandoff implements Handoff {
        private final RegionEngine engine;
        private final long chunkKey;
        private final long a;
        private final long b;
        private final Object owner;

        TouchEdgeHandoff(RegionEngine engine, long chunkKey, long a, long b, Object owner) {
            this.engine = engine;
            this.chunkKey = chunkKey;
            this.a = a;
            this.b = b;
            this.owner = owner;
        }

        @Override
        public long chunkKey() {
            return chunkKey;
        }

        @Override
        public void run(Region region) {
            region.edges.addOrTouch(a, b, EdgeLevel.FAR, engine.tick(), owner);
        }
    }

    static final class TouchEdgeIfPresentHandoff implements Handoff {
        private final RegionEngine engine;
        private final long a;
        private final long b;

        TouchEdgeIfPresentHandoff(RegionEngine engine, long a, long b) {
            this.engine = engine;
            this.a = a;
            this.b = b;
        }

        @Override
        public long chunkKey() {
            return a;
        }

        @Override
        public void run(Region region) {
            if (engine.chunkIndex.regionOf(b) == region) {
                region.edges.touchIfPresent(a, b, engine.tick());
            }
        }
    }

    static final class UnloadHandoff implements Handoff {
        private final RegionEngine engine;
        private final long chunkKey;
        private final int gen;

        UnloadHandoff(RegionEngine engine, long chunkKey, int gen) {
            this.engine = engine;
            this.chunkKey = chunkKey;
            this.gen = gen;
        }

        @Override
        public long chunkKey() {
            return chunkKey;
        }

        @Override
        public void run(Region region) {
            ChunkIndex.ChunkEntry e = engine.chunkIndex.getEntry(chunkKey);
            if (e == null || e.gen.get() != gen) {
                return; // đã load lại sau yêu cầu unload này
            }
            region.edges.removeAllTouching(chunkKey);
            region.chunks.remove(chunkKey);
            region.bridgeChunks.remove(chunkKey);
            region.pendingChunkInboxes.remove(chunkKey);
            if (e.bridgeInbox != null) {
                engine.metrics.dropped.add(e.bridgeInbox.clearAll());
                e.bridgeInbox = null;
            }
            region.untrackEntitiesInChunk(chunkKey);
            if (region.hasInTransit()) {
                region.inTransit.long2ObjectEntrySet().removeIf(entry -> entry.getValue().chunkKey() == chunkKey);
            }
            region.committed = Math.max(0, region.committed - 1);
            if (!region.dirty.isEmpty()) {
                region.dirty.removeIf((LongPredicate) pos -> ChunkPos.asLong(BlockPos.getX(pos) >> 4, BlockPos.getZ(pos) >> 4) == chunkKey);
            }
            engine.chunkIndex.removeLoadedChunk(chunkKey, e);
            engine.metrics.unloads.increment();
            region.splitCheck = true;
            engine.watch.add(region); // endOfTick sẽ tách hoặc đóng region rỗng
        }
    }

    static final class DirtyBatchHandoff implements Handoff {
        private final RegionEngine engine;
        private final long chunkKey;
        private final long[] positions;

        DirtyBatchHandoff(RegionEngine engine, long chunkKey, long[] positions) {
            this.engine = engine;
            this.chunkKey = chunkKey;
            this.positions = positions;
        }

        @Override
        public long chunkKey() {
            return chunkKey;
        }

        @Override
        public void run(Region region) {
            for (long pos : positions) {
                region.dirty.add(pos);
            }
            engine.active.add(region);
        }
    }

    static final class AbsorbBatchHandoff implements Handoff {
        private final RegionEngine engine;
        private final long anchorChunk;
        private final long[] chunks;
        private final EdgeSet edges;
        private final long[] dirty;
        private final Int2LongOpenHashMap entities;
        private final long[] pendingChunkInboxes;
        private final Long2ObjectOpenHashMap<Region.InTransitItem> movedInTransit;
        private final List<Handoff> pendingTasks;
        Region dest;
        private boolean structureApplied;

        AbsorbBatchHandoff(RegionEngine engine, long anchorChunk, long[] chunks, EdgeSet edges, long[] dirty, Int2LongOpenHashMap entities, long[] pendingChunkInboxes, Long2ObjectOpenHashMap<Region.InTransitItem> movedInTransit, List<Handoff> pendingTasks) {
            this.engine = engine;
            this.anchorChunk = anchorChunk;
            this.chunks = chunks;
            this.edges = edges;
            this.dirty = dirty;
            this.entities = entities;
            this.pendingChunkInboxes = pendingChunkInboxes;
            this.movedInTransit = movedInTransit;
            this.pendingTasks = pendingTasks;
        }

        @Override
        public long chunkKey() {
            return anchorChunk;
        }

        /** Áp chunk, cạnh, DIRTY vào winner và bật ready. Idempotent: gọi sớm (mergeNow) hoặc ở driver. */
        void applyStructure(Region winner) {
            if (structureApplied) {
                return;
            }
            structureApplied = true;
            dest.pendingAbsorb.decrementAndGet();
            for (long ck : chunks) {
                if (engine.chunkIndex.getEntry(ck) == null) {
                    winner.committed = Math.max(0, winner.committed - 1); // chunk đã unload trong lúc bay
                    continue;
                }
                winner.chunks.add(ck);
                engine.chunkIndex.markReady(ck);
            }
            winner.edges.absorbFrom(edges);
            for (long pos : dirty) {
                winner.dirty.add(pos);
            }
            if (entities != null) {
                for (Int2LongMap.Entry e : entities.int2LongEntrySet()) {
                    if (winner.chunks.contains(e.getLongValue())) {
                        winner.entityChunks.put(e.getIntKey(), e.getLongValue());
                    }
                }
            }
            if (pendingChunkInboxes != null) {
                for (long ck : pendingChunkInboxes) {
                    if (winner.chunks.contains(ck)) {
                        winner.pendingChunkInboxes.add(ck);
                    }
                }
            }
            if (movedInTransit != null) {
                if (winner.inTransit == null) {
                    winner.inTransit = new Long2ObjectOpenHashMap<>(movedInTransit.size());
                }
                for (Long2ObjectMap.Entry<Region.InTransitItem> e : movedInTransit.long2ObjectEntrySet()) {
                    if (winner.chunks.contains(e.getValue().chunkKey())) {
                        winner.inTransit.put(e.getLongKey(), e.getValue());
                    }
                }
            }
            if (winner.edges.size() > 0 || winner.chunks.size() > 1) {
                if (winner.chunks.size() > 1) {
                    winner.splitCheck = true;
                }
                engine.watch.add(winner);
            }
        }

        @Override
        public void run(Region winner) {
            applyStructure(winner);
            for (Handoff task : pendingTasks) {
                engine.runTask(task, winner);
            }
        }
    }
}
