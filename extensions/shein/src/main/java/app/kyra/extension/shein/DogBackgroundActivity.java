package app.kyra.extension.shein;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Scheduled dog-nursery run. Android does not let an app quietly
 * farm in the background: a WebView in a service is throttled and
 * native taps on an unattached view are unreliable, and starting
 * an activity from the background is blocked unless the user
 * granted the overlay permission or taps the notification. So the
 * honest route is this small activity: it opens the nursery page
 * (same app, same WebView cookie store, so the SHEIN session is
 * the user's own), the normal foreground care session runs, and
 * the activity closes itself when the session ends or after a
 * timeout. Declared in the patched manifest by the settings patch.
 */
@SuppressWarnings("unused")
public final class DogBackgroundActivity extends Activity {

    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView web;
    private long startedAt;

    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        startedAt = System.currentTimeMillis();
        if (SheinExtension.DOG_DISABLED) {
            ErrorLog.log("guarderia",
                    "desactivada por completo, sesion no iniciada");
            finish();
            return;
        }
        SheinExtension.resetDogEntry();
        String url = SheinExtension.dogUrl();
        FrameLayout root = new FrameLayout(this);
        TextView label = new TextView(this);
        label.setText(SheinExtension.t(
                "Guardería Canina: cuidando a tu perrito…",
                "Dog nursery: looking after your puppy…"));
        label.setTextSize(16);
        label.setPadding(48, 48, 48, 48);
        root.addView(label, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        if (url == null || url.isEmpty()) {
            ErrorLog.log("guarderia",
                    "segundo plano: abre la Guarderia una vez "
                    + "para guardar su direccion");
            setContentView(root);
            main.postDelayed(new Runnable() {
                public void run() {
                    finish();
                }
            }, 2500);
            return;
        }
        web = new WebView(this);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance()
                .setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient());
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        ErrorLog.log("guarderia",
                "segundo plano: sesion programada iniciada");
        web.loadUrl(url);
        main.postDelayed(new Runnable() {
            public void run() {
                poll();
            }
        }, 4000);
    }

    private void poll() {
        if (isFinishing() || isDestroyed()) return;
        long elapsed = System.currentTimeMillis() - startedAt;
        boolean done = SheinExtension.dogSessionDone()
                && elapsed > 8000;
        if (done || elapsed > 120000) {
            ErrorLog.log("guarderia",
                    "segundo plano: sesion programada terminada");
            finish();
            return;
        }
        main.postDelayed(new Runnable() {
            public void run() {
                poll();
            }
        }, 3000);
    }

    protected void onDestroy() {
        try {
            if (web != null) {
                web.stopLoading();
                web.destroy();
            }
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }
}
