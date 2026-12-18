package hospital.ui;

import javax.swing.SwingWorker;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Runs database work off the screen thread and applies the result back on it.
 * Screens never wait on the database; a refresh that is already loading is not started again.
 */
final class Background {

    private static final Set<Object> loading = ConcurrentHashMap.newKeySet();

    private Background() {
    }

    /** Loads data for a screen. Skipped if this owner is already loading. */
    static <T> void load(Object owner, Supplier<T> work, Consumer<T> apply) {
        if (!loading.add(owner)) {
            return;
        }
        run(owner, work, apply, ex -> System.err.println("Refresh failed: " + ex.getMessage()));
    }

    /** Runs an action (a write) off the screen thread. onError is called on the screen thread. */
    static <T> void run(Object owner, Supplier<T> work, Consumer<T> apply, Consumer<RuntimeException> onError) {
        new SwingWorker<T, Void>() {
            private RuntimeException failure;

            @Override
            protected T doInBackground() {
                try {
                    return work.get();
                } catch (RuntimeException ex) {
                    failure = ex;
                    return null;
                }
            }

            @Override
            protected void done() {
                if (owner != null) {
                    loading.remove(owner);
                }
                if (failure != null) {
                    onError.accept(failure);
                    return;
                }
                try {
                    apply.accept(get());
                } catch (java.util.concurrent.ExecutionException | InterruptedException ex) {
                    onError.accept(new RuntimeException(ex.getMessage(), ex));
                }
            }
        }.execute();
    }
}
