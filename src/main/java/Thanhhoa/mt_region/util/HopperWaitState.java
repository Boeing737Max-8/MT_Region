package Thanhhoa.mt_region.util;

/**
 * Giao diện đánh dấu trạng thái chờ reply cho {@code HopperCrossRegionMixin}
 * (tránh cast trực tiếp sang lớp @Mixin trong lambda).
 */
public interface HopperWaitState {
    boolean mt_region$isEjectWaiting();

    void mt_region$setEjectWaiting(boolean waiting);

    boolean mt_region$isSuckWaiting();

    void mt_region$setSuckWaiting(boolean waiting);
}
