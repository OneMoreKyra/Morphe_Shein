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
        worker = new Thread(new Runnable() {
            public void run() {
                boolean fresh = CartCheckout.runBackgroundPriceCheck(
                        getApplicationContext());
                SheinExtension.onPriceCheckFinished(fresh);
                jobFinished(params, false);
            }
        }, "morphe-price-check");
        worker.start();
        return true;
    }

    public boolean onStopJob(JobParameters params) {
        // Let Android reschedule; the check itself never opens UI.
        ErrorLog.log("carrito", "rastreo en segundo plano: "
                + "revision pospuesta por el telefono");
        return true;
    }
}
