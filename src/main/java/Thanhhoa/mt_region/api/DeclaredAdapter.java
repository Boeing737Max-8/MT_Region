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
 * Khai báo multiblock của một mod bằng tên, không cần dependency lúc compile.
 * Đường dẫn như "getMultiblockData.locations": mỗi đoạn là method không tham số hoặc field public.
 */
public final class DeclaredAdapter implements MultiblockAdapter {
    private static final Logger LOGGER = LogUtils.getLogger();

    private final String modId;
    private final Map<String, String> members = new HashMap<>();
    private final Set<String> alone = new HashSet<>();
    private String positions;
    private String formed;
    private volatile boolean warned;

    private DeclaredAdapter(String modId) {
        this.modId = modId;
    }

    public static DeclaredAdapter of(String modId) {
        return new DeclaredAdapter(modId);
    }

    /** BE thuộc lớp này (kể cả lớp con), lấy cụm qua groupPath. */
    public DeclaredAdapter member(String className, String groupPath) {
        members.put(className, groupPath);
        return this;
    }

    /** BE thuộc lớp này tick riêng trên Main. */
    public DeclaredAdapter onMain(String className) {
        alone.add(className);
        return this;
    }

    /** Từ cụm tới danh sách BlockPos. */
    public DeclaredAdapter positions(String path) {
        positions = path;
        return this;
    }

    /** Từ cụm tới boolean "đã hình thành". */
    public DeclaredAdapter formedWhen(String path) {
        formed = path;
        return this;
    }

    public void register() {
        if (ModList.get().isLoaded(modId)) {
            MultiblockCore.register(this);
        }
    }

    @Override
    public Object groupOf(BlockEntity be) {
        for (Class<?> c = be.getClass(); c != null; c = c.getSuperclass()) {
            if (alone.contains(c.getName())) {
                return be;
            }
            String path = members.get(c.getName());
            if (path != null) {
                return read(be, path);
            }
        }
        return null;
    }

    @Override
    public LongSet footprint(Object group) {
        LongSet chunks = new LongOpenHashSet();
        if (read(group, positions) instanceof Iterable<?> list) {
            for (Object pos : list) {
                chunks.add(ChunkPos.asLong((BlockPos) pos));
            }
        }
        return chunks;
    }

    @Override
    public boolean unstable(Object group) {
        // Thiếu khai báo hoặc đọc lỗi thì coi là chưa ổn định: về Main cho an toàn.
        return group instanceof BlockEntity || positions == null || formed == null
                || !Boolean.TRUE.equals(read(group, formed))
                || !(read(group, positions) instanceof Iterable<?>);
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
                LOGGER.error("[MT_Region] khai báo của {} sai ở '{}'", modId, path, e);
            }
            return null;
        }
    }
}
