package Thanhhoa.mt_region.api;

import Thanhhoa.mt_region.core.region.MultiblockCore;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Khai báo {@link NetworkAdapter} bằng tên lớp/method (không cần dependency lúc compile),
 * tương tự {@link DeclaredAdapter} nhưng tối ưu cho mạng ống dẫn/dây dẫn của nhiều mod khác nhau.
 *
 * <pre>{@code
 * DeclaredNetworkAdapter.of("mekanism")
 *     .node("mekanism.common.tile.transmitter.TileEntityTransmitter", "getTransmitterNetwork")
 *     .positions("getTransmitterPositions")
 *     .unstableWhen("needsUpdate")
 *     .register();
 * }</pre>
 */
public final class DeclaredNetworkAdapter implements NetworkAdapter {
    private static final Logger LOGGER = LogUtils.getLogger();

    private final String modId;
    private final Map<String, String> nodes = new HashMap<>();
    private final Set<String> mainOnly = new HashSet<>();
    private String positionsPath;
    private String stableWhenPath;
    private String unstableWhenPath;
    private int haloChunks = 1;
    private volatile boolean warned;

    private DeclaredNetworkAdapter(String modId) {
        this.modId = modId;
    }

    public static DeclaredNetworkAdapter of(String modId) {
        return new DeclaredNetworkAdapter(modId);
    }

    /** BlockEntity thuộc lớp này (hoặc lớp con) lấy object mạng qua {@code networkPath}. */
    public DeclaredNetworkAdapter node(String className, String networkPath) {
        nodes.put(className, networkPath);
        return this;
    }

    /** BlockEntity thuộc lớp này luôn chạy riêng trên Main. */
    public DeclaredNetworkAdapter onMain(String className) {
        mainOnly.add(className);
        return this;
    }

    /** Đường dẫn từ object mạng tới danh sách {@link BlockPos} (hỗ trợ {@code Iterable}, {@code Map}, hoặc mảng). */
    public DeclaredNetworkAdapter positions(String path) {
        this.positionsPath = path;
        return this;
    }

    /** Đường dẫn boolean phải là {@code true} thì mạng mới được chạy song song. */
    public DeclaredNetworkAdapter stableWhen(String path) {
        this.stableWhenPath = path;
        return this;
    }

    /** Đường dẫn boolean phải là {@code false} (ví dụ {@code needsUpdate}) thì mạng mới được chạy song song. */
    public DeclaredNetworkAdapter unstableWhen(String path) {
        this.unstableWhenPath = path;
        return this;
    }

    /** Bán kính halo (theo chunk) quanh footprint để bao trùm máy kề ống. */
    public DeclaredNetworkAdapter haloChunks(int haloChunks) {
        this.haloChunks = Math.max(0, haloChunks);
        return this;
    }

    /** Đăng ký vào {@link MultiblockCore} nếu mod đã được nạp (dùng chung 1 barrier, 0 thêm barrier). */
    public void register() {
        ModList modList = ModList.get();
        if (modList != null && modList.isLoaded(modId)) {
            MultiblockCore.register(this);
        }
    }

    /** Đăng ký không kiểm tra ModList (hữu ích cho unit test headless). */
    public void registerAlways() {
        MultiblockCore.register(this);
    }

    @Override
    public String modId() {
        return modId;
    }

    @Override
    public int haloChunks() {
        return haloChunks;
    }

    @Override
    public Object networkOf(BlockEntity be) {
        for (Class<?> c = be.getClass(); c != null && c != BlockEntity.class && c != Object.class; c = c.getSuperclass()) {
            String name = c.getName();
            if (mainOnly.contains(name)) {
                return be;
            }
            String path = nodes.get(name);
            if (path != null) {
                Object net = read(be, path);
                return net != null ? net : be;
            }
        }
        return null;
    }

    @Override
    public LongSet footprint(Object network) {
        LongSet chunks = new LongOpenHashSet();
        if (network == null || network instanceof BlockEntity || positionsPath == null) {
            return chunks;
        }
        Object raw = read(network, positionsPath);
        if (raw instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                addPosChunk(chunks, item);
            }
        } else if (raw instanceof Map<?, ?> map) {
            for (Object key : map.keySet()) {
                addPosChunk(chunks, key);
            }
        } else if (raw instanceof Object[] arr) {
            for (Object item : arr) {
                addPosChunk(chunks, item);
            }
        }
        return chunks;
    }

    private static void addPosChunk(LongSet out, Object item) {
        if (item instanceof BlockPos pos) {
            out.add(ChunkPos.asLong(pos));
        } else if (item instanceof ChunkPos cp) {
            out.add(cp.toLong());
        }
    }

    @Override
    public boolean unstable(Object network) {
        if (network == null || network instanceof BlockEntity || positionsPath == null) {
            return true;
        }
        if (stableWhenPath != null && !Boolean.TRUE.equals(read(network, stableWhenPath))) {
            return true;
        }
        if (unstableWhenPath != null && Boolean.TRUE.equals(read(network, unstableWhenPath))) {
            return true;
        }
        Object raw = read(network, positionsPath);
        return !(raw instanceof Iterable<?> || raw instanceof Map<?, ?> || raw instanceof Object[]);
    }

    private Object read(Object target, String path) {
        try {
            for (String name : path.split("\\.")) {
                if (target == null) {
                    return null;
                }
                Class<?> type = target.getClass();
                try {
                    target = type.getMethod(name).invoke(target);
                } catch (NoSuchMethodException e) {
                    target = type.getField(name).get(target);
                }
            }
            return target;
        } catch (ReflectiveOperationException e) {
            if (!warned) {
                warned = true;
                LOGGER.error("[MT_Region] khai báo mạng của {} sai ở '{}'", modId, path, e);
            }
            return null;
        }
    }
}
