package Thanhhoa.mt_region.manager;

import java.util.concurrent.locks.ReentrantLock;

/**
 * Mục 6.2 (Bước 6): Quản lý khóa cấp Level cho các thao tác ghi hiếm toàn cục
 * (ví dụ: game rule, difficulty).
 */
public final class LevelGlobalStateManager {
    private final ReentrantLock globalWriteLock = new ReentrantLock();

    public void runWithGlobalLock(Runnable action) {
        globalWriteLock.lock();
        try {
            action.run();
        } finally {
            globalWriteLock.unlock();
        }
    }

    public ReentrantLock lock() {
        return globalWriteLock;
    }
}
