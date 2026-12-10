package Thanhhoa.mt_region.core.link;

/**
 * Mức liên kết giữa hai chunk.
 */
public enum EdgeLevel {
    /** Hai chunk kề nhau (kể cả chéo), tự nhả khi idle quá ngưỡng. */
    NEAR,
    /** Hai chunk không kề do mod nối, chỉ nhả khi removeLink hoặc unload. */
    FAR
}
