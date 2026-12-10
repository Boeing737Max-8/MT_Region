package Thanhhoa.mt_region.core.link;

/**
 * Loại liên kết FAR do mod khai báo qua declareLink.
 */
public enum LinkKind {
    /** Cần cùng region bắt buộc (tạo cạnh FAR và gộp). */
    SAME_REGION,
    /** Chỉ cần đến nơi muộn vài tick (không tạo cạnh, chỉ dùng post có thứ tự). */
    LATE_OK
}
