package Thanhhoa.mt_region.util;

/**
 * Bảng tra sin/cos rút gọn 1/4 chu kỳ (tương đương {@code math.sine_lut} của Lithium).
 *
 * <p>Vanilla dùng {@code float[65536]} (256 KB), dễ đẩy dữ liệu khỏi L1/L2 cache khi nhiều worker chạy song song.
 * Bảng này tận dụng tính đối xứng của hàm sin nên chỉ cần {@code float[16385]} (~64 KB, nhỏ hơn 4x),
 * hoàn toàn bất biến và 100% thread-safe.
 */
public final class CompactSineLUT {
    private static final float[] TABLE = new float[16384 + 1];

    static {
        for (int i = 0; i <= 16384; i++) {
            TABLE[i] = (float) Math.sin((double) i * (Math.PI * 2.0) / 65536.0);
        }
    }

    private CompactSineLUT() {}

    public static float sin(float value) {
        return lookup((int) (value * 10430.378F) & 65535);
    }

    public static float cos(float value) {
        return lookup((int) (value * 10430.378F + 16384.0F) & 65535);
    }

    private static float lookup(int index) {
        if (index < 16384) {
            return TABLE[index];
        }
        if (index < 32768) {
            return TABLE[32768 - index];
        }
        if (index < 49152) {
            return -TABLE[index - 32768];
        }
        return -TABLE[65536 - index];
    }
}
