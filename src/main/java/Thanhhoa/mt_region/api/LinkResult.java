package Thanhhoa.mt_region.api;

/**
 * Kết quả trả về khi mod ngoài gọi {@link MtRegionApi#linkChunks}.
 */
public enum LinkResult {
    /** Hai chunk đã hoặc đang gộp về cùng một region. */
    LINKED,
    /** Hai chunk vượt giới hạn gộp nhưng đã nối cầu (giao tiếp an toàn qua hàng đợi). */
    SOFT_BRIDGED,
    /** Tạm bận (đang đóng/chuyển vùng), nên thử lại ở tick sau. */
    RETRY_LATER,
    /** Bị từ chối do vượt trần kích thước region. */
    REFUSED,
    /** Level không có MT_Region hoặc chưa chạy đa luồng. */
    UNAVAILABLE
}
