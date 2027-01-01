package Thanhhoa.mt_region.core.region;

import Thanhhoa.mt_region.core.gate.Handoff;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

/**
 * Hàng đợi 2 chiều (ping-pong double buffer) gắn lười trên {@link ChunkIndex.ChunkEntry}
 * cho giao tiếp chéo biên giữa các region khác nhau.
 *
 * <p>Cơ chế so le theo pha:
 * <ul>
 *   <li>Bên gửi luôn đẩy vào ngăn ghi ({@code writeBuf = 1 - readPhase}).</li>
 *   <li>Bên nhận chỉ rút từ ngăn đọc ({@code readBuf = readPhase}), sau đó gọi {@link #flip()}.</li>
 *   <li>Nhờ tách biệt ngăn đọc/ghi, hai chiều giao tiếp không đụng nhau trên cùng một queue.</li>
 * </ul>
 */
public final class ChunkInbox {
    private final ConcurrentLinkedQueue<Handoff> buf0 = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<Handoff> buf1 = new ConcurrentLinkedQueue<>();
    private volatile int readPhase = 0;

    /** Đẩy task vào ngăn ghi hiện tại (khác ngăn đang đọc). */
    public void post(Handoff task) {
        ConcurrentLinkedQueue<Handoff> writeBuf = (readPhase == 0) ? buf1 : buf0;
        writeBuf.add(task);
    }

    /** Lấy 1 task từ ngăn đọc hiện tại; null nếu ngăn đọc đang trống. Dùng ở đường nóng để không tạo lambda. */
    public Handoff pollReadPhase() {
        ConcurrentLinkedQueue<Handoff> readBuf = (readPhase == 0) ? buf0 : buf1;
        return readBuf.poll();
    }

    /** Rút tối đa {@code budget} task từ ngăn đọc hiện tại. */
    public int drainReadPhase(int budget, Consumer<Handoff> runner) {
        ConcurrentLinkedQueue<Handoff> readBuf = (readPhase == 0) ? buf0 : buf1;
        int ran = 0;
        while (ran < budget) {
            Handoff h = readBuf.poll();
            if (h == null) {
                break;
            }
            runner.accept(h);
            ran++;
        }
        return ran;
    }

    /** Lật pha đọc/ghi sau khi rút xong một lượt. */
    public void flip() {
        readPhase ^= 1;
    }

    public boolean hasPending() {
        return !buf0.isEmpty() || !buf1.isEmpty();
    }

    /** Dọn sạch cả 2 ngăn khi chunk unload; trả về số task bị bỏ. */
    public int clearAll() {
        int dropped = 0;
        while (buf0.poll() != null) {
            dropped++;
        }
        while (buf1.poll() != null) {
            dropped++;
        }
        return dropped;
    }
}
