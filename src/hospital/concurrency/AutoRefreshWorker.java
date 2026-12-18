package hospital.concurrency;

import javax.swing.Timer;
import javax.swing.SwingUtilities;
import java.awt.event.ActionListener;

/*
 * Member 4 -  * Swing Timer already fires on the Event Dispatch Thread.
 * The refresh code can therefore safely update Swing tables and labels.
 */
public class AutoRefreshWorker {

    private final Timer timer;

    public AutoRefreshWorker(Runnable refreshAction) {
        if (refreshAction == null) {
            throw new IllegalArgumentException("Refresh action cannot be null.");
        }

        ActionListener listener = event -> {
            if (SwingUtilities.isEventDispatchThread()) {
                refreshAction.run();
            } else {
                SwingUtilities.invokeLater(refreshAction);
            }
        };

        timer = new Timer(2000, listener);
        timer.setCoalesce(true);
    }

    public void start() {
        if (SwingUtilities.isEventDispatchThread()) {
            timer.start();
        } else {
            SwingUtilities.invokeLater(timer::start);
        }
    }

    public void stop() {
        if (SwingUtilities.isEventDispatchThread()) {
            timer.stop();
        } else {
            SwingUtilities.invokeLater(timer::stop);
        }
    }

    public boolean isRunning() {
        return timer.isRunning();
    }
}
