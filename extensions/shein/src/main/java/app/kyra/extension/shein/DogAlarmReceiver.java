package app.kyra.extension.shein;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Alarm/boot entry for the scheduled dog-nursery run. Declared in
 * the patched manifest by the settings patch. All the logic (and
 * its limits) lives in SheinExtension.onDogAlarm.
 */
@SuppressWarnings("unused")
public final class DogAlarmReceiver extends BroadcastReceiver {

    public void onReceive(Context context, Intent intent) {
        try {
            SheinExtension.init(context);
            SheinExtension.onDogAlarm(context);
        } catch (Throwable ignored) {
        }
    }
}
