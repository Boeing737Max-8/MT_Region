package Thanhhoa.mt_region.api;

/**
 * Chế độ liên kết giữa 2 chunk cho mod ngoài khi khai báo với {@link MtRegionApi}.
 */
public enum LinkMode {
    /** Yêu cầu 2 chunk nằm chung region (tạo cạnh FAR và gộp nếu trong giới hạn). */
    SAME_REGION,
    /** Chỉ cần gửi task có thứ tự giữa 2 chunk, chấp nhận trễ vài tick mà không gộp region. */
    LATE_OK
}
