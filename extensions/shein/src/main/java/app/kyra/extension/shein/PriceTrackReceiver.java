package app.kyra.extension.shein;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Alarm/boot entry for scheduled cart price tracking. Declared in
 * the patched manifest by the settings patch. Logic and limits
 * live in SheinExtension.onPriceAlarm.
 */
@SuppressWarnings("unused")
public final class PriceTrackReceiver extends BroadcastReceiver {

    public void onReceive(Context context, Intent intent) {
        try {
            SheinExtension.markBackgroundEntry();
            SheinExtension.init(context);
            String action = intent == null ? "" : intent.getAction();
            if ("android.intent.action.BOOT_COMPLETED".equals(action)
                    || "android.intent.action.MY_PACKAGE_REPLACED"
                            .equals(action)) {
                if (SheinExtension.pref("priceTrackBg", false)) {
                    SheinExtension.schedulePriceTracking();
                }
                return;
            }
            PendingResult pending = null;
            try {
                pending = goAsync();
            } catch (Throwable ignored) {
            }
            SheinExtension.onPriceAlarm(context, pending);
        } catch (Throwable ignored) {
        }
    }
}
