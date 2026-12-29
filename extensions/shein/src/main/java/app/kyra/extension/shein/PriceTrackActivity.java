package app.kyra.extension.shein;

import android.app.Activity;
import android.os.Bundle;

/**
 * Kept only so a notification posted by an older version does not
 * break anything: price checks now run fully in the background
 * (PriceTrackJobService) and this screen opens nothing, shows
 * nothing and closes at once.
 */
@SuppressWarnings("unused")
public final class PriceTrackActivity extends Activity {

    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ErrorLog.log("carrito", "rastreo en segundo plano: "
                + "la revision ya no abre la app");
        finish();
    }
}
