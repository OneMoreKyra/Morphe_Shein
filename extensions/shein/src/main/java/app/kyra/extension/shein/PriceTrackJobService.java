package app.kyra.extension.shein;

import android.app.job.JobParameters;
import android.app.job.JobService;

/**
 * Background cart price check. Runs with no UI: SHEIN's own cart
 * request is invoked inside the process and the fresh prices are
 * recorded locally. The app is never opened and no notification
 * is posted unless a price changed and the user asked for those
 * notifications. Declared in the patched manifest.
 */
@SuppressWarnings("unused")
public final class PriceTrackJobService extends JobService {

    private volatile Thread worker;

    public boolean onStartJob(final JobParameters params) {
        SheinExtension.markBackgroundEntry();
        SheinExtension.init(getApplicationContext());
        if (!SheinExtension.pref("priceTrackBg", false)) {
            return false;
        }
        if (CartCheckout.isBgCheckRunning()) {
            return false;
        }
        final boolean oneShot =
                params.getJobId() == SheinExtension.PRICE_JOB_ONESHOT_ID;
        if (!SheinExtension.isNetworkConnected(getApplicationContext())) {
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "sin conexion, se reintentara cuando vuelva");
            jobFinished(params, oneShot);
            return true;
        }
        worker = new Thread(new Runnable() {
            public void run() {
                boolean fresh = false;
                try {
                    fresh = CartCheckout.runBackgroundPriceCheck(
                            getApplicationContext(), 45000L);
                    SheinExtension.onPriceCheckFinished(fresh);
                } finally {
                    worker = null;
                    jobFinished(params, oneShot && !fresh);
                }
            }
        }, "morphe-price-check");
        worker.start();
        return true;
    }

    public boolean onStopJob(JobParameters params) {
        Thread t = worker;
        if (t != null) t.interrupt();
        worker = null;
        // Let Android reschedule the one-shot check cleanly;
        // the periodic slot keeps its own schedule.
        ErrorLog.log("carrito", "rastreo en segundo plano: "
                + "revision pospuesta por el telefono");
        return params.getJobId() == SheinExtension.PRICE_JOB_ONESHOT_ID;
    }
}
