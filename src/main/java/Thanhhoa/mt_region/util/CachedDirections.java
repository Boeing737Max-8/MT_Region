package Thanhhoa.mt_region.util;

import net.minecraft.core.Direction;

/**
 * Mảng {@link Direction} dùng chung bất biến (tương đương {@code alloc.enum_values} của Lithium).
 * Tránh clone mảng mới mỗi lần gọi {@link Direction#values()} trên đường nóng.
 */
public final class CachedDirections {
    public static final Direction[] ALL = Direction.values();

    private CachedDirections() {}
}
