package app.kyra.extension.shein;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Scheduled cart price check. Android does not allow quietly
 * reading the cart in the background, so this small activity opens
 * SHEIN itself, the scan loop taps the cart tab, prices are
 * recorded locally, change notifications are posted per the
 * user's choice, and everything goes back. Without the overlay
 * permission the alarm posts a notification instead; tapping it
 * runs the same check. Declared in the patched manifest.
 */
@SuppressWarnings("unused")
public final class PriceTrackActivity extends Activity {

    private final Handler main = new Handler(Looper.getMainLooper());
    private long startedAt;

    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        startedAt = System.currentTimeMillis();
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFFFFFFFF);
        TextView label = new TextView(this);
        label.setText(SheinExtension.t(
                "Historial de precios: revisando tu carrito…",
                "Price history: checking your cart…"));
        label.setTextSize(16);
        label.setTextColor(0xFF222222);
        label.setPadding(48, 48, 48, 48);
        root.addView(label, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        CartCheckout.beginPriceTrackRun();
        ErrorLog.log("carrito",
                "rastreo en segundo plano: sesion iniciada");
        try {
            Intent launch = getPackageManager()
                    .getLaunchIntentForPackage(getPackageName());
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(launch);
            }
        } catch (Throwable t) {
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "no se pudo abrir SHEIN");
        }
        main.postDelayed(new Runnable() {
            public void run() {
                poll();
            }
        }, 4000);
    }

    private void poll() {
        if (isFinishing() || isDestroyed()) return;
        long elapsed = System.currentTimeMillis() - startedAt;
        if (CartCheckout.priceTrackRunDone() || elapsed > 90000) {
            ErrorLog.log("carrito",
                    "rastreo en segundo plano: sesion terminada");
            finish();
            return;
        }
        main.postDelayed(new Runnable() {
            public void run() {
                poll();
            }
        }, 3000);
    }
}
