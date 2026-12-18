package hospital.concurrency;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/*
 * Member 4 -  * Shared operations are kept behind one lock.
 * This makes sure a background worker and the Swing screens do not
 * change the same hospital data at the same time.
 */
public class SynchronizationHandler {

    private final ReentrantLock dataLock = new ReentrantLock(true);

    public <T> T read(Supplier<T> operation) {
        dataLock.lock();
        try {
            return operation.get();
        } finally {
            dataLock.unlock();
        }
    }

    public void write(Runnable operation) {
        dataLock.lock();
        try {
            operation.run();
        } finally {
            dataLock.unlock();
        }
    }

    public boolean isBusy() {
        return dataLock.isLocked();
    }
}
