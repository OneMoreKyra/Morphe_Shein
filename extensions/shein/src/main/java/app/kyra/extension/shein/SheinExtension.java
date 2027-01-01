package app.kyra.extension.shein;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Application;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runtime logic for the Morphe SHEIN patches, ported from the tested
 * SHEIN Helper module. Everything runs in the foreground only, while the
 * user is using the app: no background farming, no captcha/payment bypass,
 * coupons are tried with pauses and limits.
 *
 * Each patch enables its feature bit; the in-app settings screen can then
 * turn features on/off without re-patching (saved in app preferences).
 */
@SuppressWarnings("unused")
public final class SheinExtension {
    public static final int FEATURE_PROMO_POPUPS = 1;
    public static final int FEATURE_COUPONS = 2;
    public static final int FEATURE_DAILY_REWARDS = 4;
    public static final int FEATURE_REWARD_WIDGET_POPUPS = 8;
    public static final int FEATURE_CLEANER_HOME = 16;
    public static final int FEATURE_SETTINGS = 32;
    public static final int FEATURE_CUSTOMIZE = 64;
    public static final int FEATURE_HIDE_EMAIL_BANNER = 128;
    public static final int FEATURE_HIDE_PROMOTED = 256;
    public static final int FEATURE_DOG_NURSERY = 512;
    // Dog nursery is fully disabled (user order 2026-12-28): no
    // foreground session, no background alarm, switches locked off.
    static final boolean DOG_DISABLED = true;
    public static final int FEATURE_NO_TELEMETRY = 1024;
    public static final int FEATURE_CHECKOUT_EXIT = 2048;
    public static final int FEATURE_SHIPPING_INSURANCE_OFF = 4096;
    public static final int FEATURE_CART_PRICE_HISTORY = 8192;
    public static final int FEATURE_LINK_CLEANUP = 16384;

    // Individual status-toast switches (Settings > Toasts). The master
    // "show toast as status" switch silences all of them at once.
    static final String TOAST_PROMO_POPUP = "toastPromoPopup";
    static final String TOAST_COUPON_TRYING = "toastCouponTrying";
    static final String TOAST_COUPON_BEST = "toastCouponBest";
    static final String TOAST_REWARD_CLAIMED = "toastRewardClaimed";
    static final String TOAST_GAMES_SEARCHING = "toastGamesSearching";
    static final String TOAST_REWARD_WIDGET_POPUP = "toastRewardWidgetPopup";
    static final String TOAST_DOG_NURSERY = "toastDogNursery";

    private static final String TAG = "MorpheShein";
    private static final String PREFS = "morphe_shein";
    static final int SETTINGS_ENTRY_TAG = 7712401;
    private static final String[] BUNDLED_CODES = {"M5965V7", "ZBCMKM4", "TLRC33H", "362P265"};

    private static volatile int features;
    private static volatile boolean initialized;
    private static volatile Context ctx;
    private static volatile SharedPreferences prefs;
    private static volatile WeakReference<Activity> current = new WeakReference<>(null);
    private static volatile WeakReference<Activity> lastMainTabs = new WeakReference<>(null);
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static long lastToastAt;
    private static volatile boolean gamesRunning;
    private static volatile long lastGamesStart;
    private static volatile boolean gamesToastShown;
    private static volatile boolean gamesNoButtonsToastShown;
    // Per-run guard, not per-window forever: SHEIN reuses the
    // sheet root between openings, and remembering it forever
    // meant the tester (and its panel) never started again.
    private static final Map<Object, Long> handledSheets =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<Object> runningSheets =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static volatile long lastGiftBoxClickAt;
    private static volatile boolean dogRunning;
    private static volatile long lastDogStart;
    private static volatile boolean dogToastShown;
    private static volatile boolean dogNoEffect;
    private static volatile boolean dogDoneEntry;
    private static volatile long lastRewardClaimToastAt;
    private static volatile int couponCheckoutActivity;
    private static volatile int couponCheckoutScans;
    private static volatile int couponCheckoutMissing;
    private static volatile int couponAutoOpenAttempts;
    private static volatile boolean couponAutoOpenDone;
    private static volatile boolean couponAutoOpenLogged;
    private static volatile boolean backgroundEntry;
    private static volatile long initializedAt;
    static final int PRICE_JOB_ONESHOT_ID = 7712414;
    static final int PRICE_JOB_PERIODIC_ID = 7712415;
    // Coupons run in the checkout itself: the sheet is opened
    // by us, hidden (alpha 0, no dim, no touches) while the
    // tester drives it, and the panel lives on the checkout.
    private static volatile boolean couponAutoPending;
    private static volatile boolean couponSheetHidden;
    private static volatile boolean couponManualOpen;
    // One batch at a time, however it was started (directly
    // after our click, by network, or by the scan finding a
    // sheet opened by hand): the scan must never start a
    // second tester over the direct one.
    private static volatile boolean couponBatchRunning;
    private static volatile WeakReference<View> couponHiddenRoot =
            new WeakReference<>(null);
    private static volatile View couponPayShield;
    private static final int COUPON_SHIELD_TAG = 7712404;

    private SheinExtension() {
    }

    // ---------- entry points called from the patches ----------

    public static void enableFeature(int feature) {
        features |= feature;
    }

    public static void init(Context context) {
        if (initialized || context == null) return;
        initialized = true;
        initializedAt = System.currentTimeMillis();
        try {
            ctx = context.getApplicationContext();
            prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            ErrorLog.log("inicio", "mod iniciado, SHEIN "
                    + ErrorLog.appVersion() + ", funciones " + features);
            applyNoTelemetrySoon();
            registerLinkCleanup();
            // Defer scheduling slightly: Application.onCreate() runs
            // before PriceTrackJobService.onStartJob() and
            // PriceTrackReceiver.onReceive(), so markBackgroundEntry()
            // has not executed yet at this point.
            main.postDelayed(new Runnable() {
                public void run() {
                    if (pref("priceTrackBg", false)
                            && !backgroundEntry
                            && !CartCheckout.isBgCheckRunning()) {
                        schedulePriceTracking();
                    }
                }
            }, 2000L);
            if (DOG_DISABLED) {
                prefs.edit().putBoolean("dogNursery", false)
                        .putBoolean("dogBackground", false).apply();
                cancelDogBackground();
            } else if (pref("dogBackground", false)) {
                scheduleDogBackground();
            }
            if (context instanceof Application) {
                ((Application) context).registerActivityLifecycleCallbacks(
                        new Application.ActivityLifecycleCallbacks() {
                            public void onActivityCreated(Activity a, Bundle b) {
                                if (isMainTabsActivity(a)) {
                                    lastMainTabs = new WeakReference<>(a);
                                }
                            }

                            public void onActivityStarted(Activity a) {
                                if (isMainTabsActivity(a)) {
                                    lastMainTabs = new WeakReference<>(a);
                                }
                            }

                            public void onActivityResumed(Activity a) {
                                current = new WeakReference<>(a);
                                if (isMainTabsActivity(a)) {
                                    lastMainTabs = new WeakReference<>(a);
                                }
                                startScanLoop();
                                if ((features & FEATURE_CUSTOMIZE) != 0) {
                                    LayoutCustomizer.onActivityResumed(a);
                                }
                            }

                            public void onActivityPaused(Activity a) {
                                if (current.get() == a) current = new WeakReference<>(null);
                                removeSettingsEntry(a);
                            }

                            public void onActivityStopped(Activity a) {
                            }

                            public void onActivitySaveInstanceState(Activity a, Bundle b) {
                            }

                            public void onActivityDestroyed(Activity a) {
                                if (lastMainTabs.get() == a) {
                                    lastMainTabs = new WeakReference<>(null);
                                }
                            }
                        });
            }
        } catch (Throwable t) {
            Log.w(TAG, "init fail", t);
        }
    }

    static boolean isMainTabsActivity(Activity a) {
        return a != null && a.getClass().getName().contains("MainTabsActivity");
    }

    static Activity currentActivity() {
        Activity a = current.get();
        if (a == null || a.isFinishing() || a.isDestroyed()) return null;
        return a;
    }

    static Activity lastMainTabsActivity() {
        Activity a = lastMainTabs.get();
        if (a == null || a.isFinishing() || a.isDestroyed()) return null;
        return a;
    }

    /** Called at the start of SHEIN's promo popup entry points. */
    public static boolean shouldBlockPromoPopup() {
        boolean block = featureOn(FEATURE_PROMO_POPUPS, "promoPopups");
        if (block) {
            ErrorLog.log("popup", "bloqueado en la entrada promocional");
            toast(t("Popup omitido", "Popup skipped"), true, TOAST_PROMO_POPUP);
        }
        return block;
    }


    // ---------- no telemetry ----------
    private static volatile boolean telemetryLogged;

    public static boolean telemetryBlocked() {
        return featureOn(FEATURE_NO_TELEMETRY, "noTelemetry");
    }

    static boolean networkInsuranceOn() {
        return featureOn(FEATURE_SHIPPING_INSURANCE_OFF,
                "shippingInsuranceOff");
    }

    static boolean promoPopupsOn() {
        return featureOn(FEATURE_PROMO_POPUPS, "promoPopups");
    }

    private static void applyNoTelemetrySoon() {
        if (!telemetryBlocked()) return;
        for (long delay : new long[]{0, 3000, 15000}) {
            main.postDelayed(new Runnable() {
                public void run() { applyNoTelemetry(); }
            }, delay);
        }
    }

    /**
     * Stops third-party analytics/attribution found in SHEIN 15.0.1
     * (Firebase Analytics, AppsFlyer, Facebook App Events and the
     * Sensors-based ad analytics) at their own off switches, by
     * reflection so a missing SDK never breaks the app. Login,
     * payment, anti-fraud and SHEIN's own functional services are
     * deliberately not touched. Only category counts are logged.
     */
    private static void applyNoTelemetry() {
        if (!telemetryBlocked() || ctx == null) return;
        int stopped = 0;
        // Firebase Analytics (not Messaging/Remote Config).
        try {
            Class<?> fa = Class.forName(
                    "com.google.firebase.analytics.FirebaseAnalytics");
            Object inst = fa.getMethod("getInstance", Context.class)
                    .invoke(null, ctx);
            fa.getMethod("setAnalyticsCollectionEnabled", boolean.class)
                    .invoke(inst, false);
            try {
                Class<?> type = Class.forName(
                        "com.google.firebase.analytics.FirebaseAnalytics$ConsentType");
                Class<?> status = Class.forName(
                        "com.google.firebase.analytics.FirebaseAnalytics$ConsentStatus");
                Object denied = Enum.valueOf((Class<Enum>) status, "DENIED");
                java.util.Map<Object, Object> consent =
                        new java.util.HashMap<>();
                for (String name : new String[]{"ANALYTICS_STORAGE",
                        "AD_STORAGE", "AD_USER_DATA",
                        "AD_PERSONALIZATION"}) {
                    try {
                        consent.put(Enum.valueOf((Class<Enum>) type, name),
                                denied);
                    } catch (Throwable ignored) {
                    }
                }
                fa.getMethod("setConsent", java.util.Map.class)
                        .invoke(inst, consent);
            } catch (Throwable ignored) {
            }
            stopped++;
        } catch (Throwable ignored) {
        }
        // AppsFlyer attribution.
        try {
            Class<?> af = Class.forName("com.appsflyer.AppsFlyerLib");
            Object inst = af.getMethod("getInstance").invoke(null);
            try {
                af.getMethod("anonymizeUser", boolean.class)
                        .invoke(inst, true);
            } catch (Throwable ignored) {
            }
            af.getMethod("stop", boolean.class, Context.class)
                    .invoke(inst, true, ctx);
            stopped++;
        } catch (Throwable ignored) {
        }
        // Facebook App Events auto-logging + advertiser ID; the SDK
        // itself stays initialised so Facebook login still works.
        try {
            Class<?> fb = Class.forName("com.facebook.FacebookSdk");
            boolean any = false;
            for (String m : new String[]{"setAutoLogAppEventsEnabled",
                    "setAdvertiserIDCollectionEnabled"}) {
                try {
                    fb.getMethod(m, boolean.class).invoke(null, false);
                    any = true;
                } catch (Throwable ignored) {
                }
            }
            if (any) stopped++;
        } catch (Throwable ignored) {
        }
        // Sensors-based ad analytics (repackaged by SHEIN): use any
        // public opt-out/disable switch it exposes.
        for (String cls : new String[]{
                "com.shein.ad_analytics.AdAnalyticsSdk",
                "com.zzkko.base.statistics.other.SINAdAnalytics"}) {
            try {
                Class<?> c = Class.forName(cls);
                boolean any = false;
                for (java.lang.reflect.Method m : c.getMethods()) {
                    String n = m.getName().toLowerCase();
                    if ((n.contains("optout") || n.contains("disable")
                            || n.contains("setenable"))
                            && m.getParameterTypes().length == 1
                            && m.getParameterTypes()[0] == boolean.class
                            && java.lang.reflect.Modifier.isStatic(
                                    m.getModifiers())) {
                        m.invoke(null, n.contains("setenable")
                                ? false : true);
                        any = true;
                    }
                }
                if (any) stopped++;
            } catch (Throwable ignored) {
            }
        }
        if (!telemetryLogged) {
            telemetryLogged = true;
            ErrorLog.log("privacidad", "telemetria de terceros detenida, "
                    + "categorias: " + stopped);
        }
    }

    // ---------- preferences / helpers ----------

    static boolean featureOn(int feature, String prefKey) {
        if (DOG_DISABLED && feature == FEATURE_DOG_NURSERY) return false;
        if ((features & feature) == 0) return false;
        SharedPreferences p = prefs;
        return p == null || p.getBoolean(prefKey, true);
    }

    static int featuresMask() {
        return features;
    }

    static SharedPreferences prefs() {
        return prefs;
    }

    static Context appContext() {
        return ctx;
    }

    static String userCodes() {
        SharedPreferences p = prefs;
        return p == null ? "" : p.getString("userCodes", "");
    }

    static void saveUserCodes(String codes) {
        SharedPreferences p = prefs;
        if (p != null) p.edit().putString("userCodes", codes).apply();
    }

    // Cooldown between automatic coupon runs, in minutes. Default 10;
    // 0 (or the switch off) means no cooldown. Set from Settings > Coupons,
    // where a warning explains the account risk of trying too often.
    static int couponCooldownMinutes() {
        SharedPreferences p = prefs;
        if (p == null) return 10;
        if (!p.getBoolean("couponCooldownEnabled", true)) return 0;
        int mins = p.getInt("couponCooldownMinutes", 10);
        return Math.max(0, Math.min(1440, mins));
    }

    static int savedCouponCooldownMinutes() {
        SharedPreferences p = prefs;
        if (p == null) return 10;
        return Math.max(0, Math.min(1440, p.getInt("couponCooldownMinutes", 10)));
    }

    static void saveCouponCooldown(boolean enabled, int minutes) {
        SharedPreferences p = prefs;
        if (p != null) {
            p.edit().putBoolean("couponCooldownEnabled", enabled && minutes > 0)
                    .putInt("couponCooldownMinutes",
                            Math.max(0, Math.min(1440, minutes)))
                    .apply();
        }
    }

    static boolean pref(String key, boolean def) {
        SharedPreferences p = prefs;
        return p == null ? def : p.getBoolean(key, def);
    }

    static void setPref(String key, boolean value) {
        if (DOG_DISABLED && ("dogNursery".equals(key)
                || "dogBackground".equals(key))) {
            value = false;
        }
        SharedPreferences p = prefs;
        if (p != null) p.edit().putBoolean(key, value).apply();
        if ("dogBackground".equals(key)) {
            if (value) {
                scheduleDogBackground();
            } else {
                cancelDogBackground();
            }
        }
        if ("priceTrackBg".equals(key)) {
            if (value) {
                // First check soon after turning it on, then at
                // the chosen interval; never a whole interval of
                // silence before the first one.
                if (p != null) {
                    p.edit().putLong("priceTrackNextAt",
                            System.currentTimeMillis() + 120000L)
                            .apply();
                }
                schedulePriceTracking();
            } else {
                cancelPriceTracking();
            }
        }
    }

    // ---------- scheduled dog nursery ----------
    //
    // Android will not farm quietly in the background: a service
    // WebView is throttled, taps on an unattached view are
    // unreliable, and starting an activity from the background is
    // blocked on Android 10+ unless the user granted the overlay
    // permission (or taps a notification). So scheduled runs open
    // DogBackgroundActivity, which loads the nursery in the same
    // app/session, lets the normal care session run and closes
    // itself. Without the overlay permission the alarm posts a
    // notification instead; tapping it runs the same session.

    static String dogUrl() {
        SharedPreferences p = prefs;
        return p == null ? null : p.getString("dogUrl", null);
    }

    static void resetDogEntry() {
        dogDoneEntry = false;
        dogRunning = false;
    }

    static boolean dogSessionDone() {
        return dogDoneEntry && !dogRunning;
    }

    private static PendingIntent dogAlarmIntent(Context c) {
        Intent intent = new Intent(c, DogAlarmReceiver.class);
        intent.setAction("app.kyra.shein.DOG_ALARM");
        return PendingIntent.getBroadcast(c, 7712402, intent,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }

    static void scheduleDogBackground() {
        if (DOG_DISABLED) {
            cancelDogBackground();
            return;
        }
        Context c = ctx;
        if (c == null) return;
        try {
            long hours = 6;
            SharedPreferences p = prefs;
            if (p != null) hours = Math.max(1, Math.min(24,
                    p.getInt("dogBgHours", 6)));
            AlarmManager am = (AlarmManager) c.getSystemService(
                    Context.ALARM_SERVICE);
            if (am == null) return;
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                    System.currentTimeMillis() + hours * 3600000L,
                    dogAlarmIntent(c));
            ErrorLog.log("guarderia",
                    "segundo plano: proxima sesion en " + hours + " h");
        } catch (Throwable t) {
            ErrorLog.log("guarderia",
                    "segundo plano: no se pudo programar");
        }
    }

    static void cancelDogBackground() {
        Context c = ctx;
        if (c == null) return;
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(
                    Context.ALARM_SERVICE);
            if (am != null) am.cancel(dogAlarmIntent(c));
            // No log line: this runs on every start while the dog
            // nursery is fully disabled and only confused the log.
        } catch (Throwable ignored) {
        }
    }

    static void onDogAlarm(Context context) {
        Context c = context.getApplicationContext();
        if (ctx == null) ctx = c;
        if (prefs == null) {
            prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        }
        if (DOG_DISABLED) {
            if (prefs != null) {
                prefs.edit().putBoolean("dogNursery", false)
                        .putBoolean("dogBackground", false).apply();
            }
            cancelDogBackground();
            ErrorLog.log("guarderia",
                    "desactivada por completo, alarma cancelada");
            return;
        }
        if (!pref("dogBackground", false)) return;
        // Chain the next run first, so one failure never stops it.
        scheduleDogBackground();
        boolean overlay = Build.VERSION.SDK_INT < 23
                || Settings.canDrawOverlays(c);
        if (overlay) {
            try {
                Intent intent = new Intent(c,
                        DogBackgroundActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(intent);
                ErrorLog.log("guarderia",
                        "segundo plano: abriendo la Guarderia");
                return;
            } catch (Throwable t) {
                ErrorLog.log("guarderia",
                        "segundo plano: Android bloqueo la apertura, "
                        + "se avisa con notificacion");
            }
        }
        notifyDogRun(c);
    }

    private static void notifyDogRun(Context c) {
        try {
            NotificationManager nm = (NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            String channel = "morphe_shein_dog";
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(
                        channel,
                        t("Guardería Canina", "Dog nursery"),
                        NotificationManager.IMPORTANCE_DEFAULT));
            }
            Intent intent = new Intent(c, DogBackgroundActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent tap = PendingIntent.getActivity(c, 7712403,
                    intent, PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, channel)
                    : new Notification.Builder(c);
            b.setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(t("Guardería Canina",
                            "Dog nursery"))
                    .setContentText(t(
                            "Toca para cuidar a tu perrito ahora",
                            "Tap to look after your puppy now"))
                    .setContentIntent(tap)
                    .setAutoCancel(true);
            nm.notify(7712404, b.build());
            ErrorLog.log("guarderia",
                    "segundo plano: notificacion enviada "
                    + "(sin permiso de ventana flotante)");
        } catch (Throwable t) {
            ErrorLog.log("guarderia",
                    "segundo plano: no se pudo notificar");
        }
    }

    // ---------- scheduled cart price tracking ----------
    // Fully in the background: an alarm enqueues a background job
    // that asks SHEIN itself for fresh cart data inside the
    // process and records prices locally. No activity is opened,
    // the cart is never shown and there is no "tap to check"
    // notification; the only notifications are price changes, per
    // the user's choice. If fresh data does not arrive, the check
    // retries quietly a few times and then waits for the next
    // scheduled run.

    static long processAgeMs() {
        return initializedAt > 0
                ? System.currentTimeMillis() - initializedAt : Long.MAX_VALUE;
    }

    static long priceTrackLastAt() {
        SharedPreferences p = prefs;
        return p == null ? 0L : p.getLong("priceTrackLastAt", 0L);
    }

    static long priceTrackNextAt() {
        SharedPreferences p = prefs;
        return p == null ? 0L : p.getLong("priceTrackNextAt", 0L);
    }

    static String priceTrackLastStatus() {
        SharedPreferences p = prefs;
        return p == null ? "" : p.getString("priceTrackLastStatus", "");
    }

    static int priceTrackHours() {
        SharedPreferences p = prefs;
        int h = p == null ? 6 : p.getInt("priceTrackHours", 6);
        return h == 1 || h == 3 || h == 6 || h == 12 || h == 24 ? h : 6;
    }

    static String priceNotifyMode() {
        SharedPreferences p = prefs;
        String m = p == null ? "down"
                : p.getString("priceNotifyMode", "down");
        return m == null ? "down" : m;
    }

    static void savePriceTrackSettings(int hours, String mode) {
        SharedPreferences p = prefs;
        if (p != null) {
            p.edit().putInt("priceTrackHours", hours)
                    .putString("priceNotifyMode", mode).apply();
        }
        if (pref("priceTrackBg", false)) {
            // Interval may have changed: rebuild the periodic job,
            // but never push an already-due check further away.
            if (p != null) p.edit().remove("priceTrackJobHours").apply();
            schedulePriceTracking();
        }
    }

    static boolean isNetworkConnected(Context c) {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) c.getSystemService(
                            Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            if (Build.VERSION.SDK_INT >= 23) {
                android.net.Network net = cm.getActiveNetwork();
                if (net == null) return false;
                android.net.NetworkCapabilities caps =
                        cm.getNetworkCapabilities(net);
                return caps != null && caps.hasCapability(
                        android.net.NetworkCapabilities
                                .NET_CAPABILITY_INTERNET);
            }
            android.net.NetworkInfo info = cm.getActiveNetworkInfo();
            return info != null && info.isConnected();
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static PendingIntent priceAlarmIntent(Context c) {
        Intent intent = new Intent(c, PriceTrackReceiver.class);
        intent.setAction("app.kyra.shein.PRICE_ALARM");
        return PendingIntent.getBroadcast(c, 7712410, intent,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void scheduleAlarmAt(Context c, long triggerAt) {
        AlarmManager am = (AlarmManager) c.getSystemService(
                Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = priceAlarmIntent(c);
        try {
            boolean canExact = Build.VERSION.SDK_INT < 31
                    || am.canScheduleExactAlarms();
            if (canExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                        triggerAt, pi);
                return;
            }
        } catch (Throwable ignored) {
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
    }

    /**
     * Keep the background price check scheduled. The next check
     * time is persisted, so opening the app, rebooting or updating
     * never pushes it a whole interval further away (that was why
     * a whole day could pass with no check at all). A persisted
     * periodic job is the main mechanism, like other apps that
     * work in the background; an alarm at the same persisted time
     * is the backup, and an overdue check runs at once, still
     * with no UI and nothing to tap.
     */
    /** Job/receiver entry: init must not reschedule its own run. */
    static void markBackgroundEntry() {
        backgroundEntry = true;
    }

    static void schedulePriceTracking() {
        Context c = ctx;
        if (c == null || !pref("priceTrackBg", false)) return;
        SharedPreferences p = prefs;
        long now = System.currentTimeMillis();
        long interval = priceTrackHours() * 3600000L;
        long next = p == null ? 0 : p.getLong("priceTrackNextAt", 0);
        boolean overdue = next > 0 && next <= now;
        if (next <= 0) {
            next = now + interval;
            if (p != null) {
                p.edit().putLong("priceTrackNextAt", next).commit();
            }
        }
        schedulePeriodicPriceJob(c);
        try {
            scheduleAlarmAt(c, overdue ? now + 60000L : next);
        } catch (Throwable t) {
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "alarma no programada ("
                    + t.getClass().getSimpleName() + ")");
        }
        if (overdue) {
            // Do not advance the next check time here: it only
            // moves once a check actually finishes, so a process
            // death cannot skip the run silently.
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "revision vencida, se revisa ahora");
            enqueuePriceCheckJob(c, false);
        } else {
            long mins = Math.max(1, (next - now) / 60000L);
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "proxima revision en " + mins + " min");
        }
    }

    /** Persisted periodic job: survives reboot and app updates. */
    private static void schedulePeriodicPriceJob(Context c) {
        try {
            SharedPreferences p = prefs;
            int hours = priceTrackHours();
            android.app.job.JobScheduler scheduler =
                    (android.app.job.JobScheduler) c.getSystemService(
                            Context.JOB_SCHEDULER_SERVICE);
            if (scheduler == null) return;
            boolean already = scheduler.getPendingJob(PRICE_JOB_PERIODIC_ID) != null
                    && p != null
                    && p.getInt("priceTrackJobHours", 0) == hours;
            if (already) return;
            long interval = hours * 3600000L;
            long flex = Math.min(interval / 4, 15 * 60 * 1000L);
            android.app.job.JobInfo job =
                    new android.app.job.JobInfo.Builder(PRICE_JOB_PERIODIC_ID,
                            new android.content.ComponentName(c,
                                    PriceTrackJobService.class))
                            .setRequiredNetworkType(
                                    android.app.job.JobInfo
                                            .NETWORK_TYPE_ANY)
                            .setPeriodic(interval, flex)
                            .setPersisted(true)
                            .build();
            if (scheduler.schedule(job)
                    == android.app.job.JobScheduler.RESULT_SUCCESS) {
                if (p != null) {
                    p.edit().putInt("priceTrackJobHours", hours)
                            .apply();
                }
                ErrorLog.log("carrito", "rastreo en segundo plano: "
                        + "trabajo periodico cada " + hours + " h");
            } else {
                ErrorLog.log("carrito", "rastreo en segundo plano: "
                        + "trabajo periodico rechazado");
            }
        } catch (Throwable t) {
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "trabajo periodico no programado ("
                    + t.getClass().getSimpleName() + ")");
        }
    }

    static void cancelPriceTracking() {
        Context c = ctx;
        if (c == null) return;
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(
                    Context.ALARM_SERVICE);
            if (am != null) am.cancel(priceAlarmIntent(c));
            android.app.job.JobScheduler scheduler =
                    (android.app.job.JobScheduler) c.getSystemService(
                            Context.JOB_SCHEDULER_SERVICE);
            if (scheduler != null) {
                scheduler.cancel(PRICE_JOB_ONESHOT_ID);
                scheduler.cancel(PRICE_JOB_PERIODIC_ID);
            }
            SharedPreferences p = prefs;
            if (p != null) {
                p.edit().remove("priceTrackNextAt")
                        .remove("priceTrackJobHours")
                        .remove("priceTrackRetries").apply();
            }
            ErrorLog.log("carrito",
                    "rastreo en segundo plano: desactivado");
        } catch (Throwable ignored) {
        }
    }

    static void onPriceAlarm(Context context,
            final android.content.BroadcastReceiver.PendingResult pending) {
        final Context c = context.getApplicationContext();
        if (ctx == null) ctx = c;
        if (prefs == null) {
            prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        }
        if (!pref("priceTrackBg", false)) {
            if (pending != null) {
                try {
                    pending.finish();
                } catch (Throwable ignored) {
                }
            }
            return;
        }
        // Always arm a safety-net alarm right away so a killed process
        // or deferred job can never break the background schedule.
        // onPriceCheckFinished(true) pushes it to now + interval.
        try {
            scheduleAlarmAt(c, System.currentTimeMillis() + 30 * 60 * 1000L);
        } catch (Throwable ignored) {
        }
        schedulePeriodicPriceJob(c);

        if (CartCheckout.isBgCheckRunning()) {
            if (pending != null) {
                try {
                    pending.finish();
                } catch (Throwable ignored) {
                }
            }
            return;
        }
        if (!isNetworkConnected(c)) {
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "alarma sin conexion, queda pendiente para cuando vuelva");
            enqueuePriceCheckJob(c, true);
            if (pending != null) {
                try {
                    pending.finish();
                } catch (Throwable ignored) {
                }
            }
            return;
        }
        if (pending == null) {
            enqueuePriceCheckJob(c, true);
            return;
        }
        // Try a quick direct check inside the alarm's goAsync wake
        // lock (up to 8s) so Doze/Standby deferral of JobScheduler
        // does not wait until the user opens the app. If it does not
        // finish in time, hand off to JobScheduler for a full 45s run.
        final java.util.concurrent.atomic.AtomicBoolean finished =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final Runnable release = new Runnable() {
            public void run() {
                if (finished.compareAndSet(false, true)) {
                    try {
                        pending.finish();
                    } catch (Throwable ignored) {
                    }
                }
            }
        };
        main.postDelayed(release, 8500L);
        new Thread(new Runnable() {
            public void run() {
                try {
                    boolean fresh = CartCheckout.runBackgroundPriceCheck(
                            c, 7500L);
                    if (fresh) {
                        onPriceCheckFinished(true);
                    } else {
                        enqueuePriceCheckJob(c, true);
                    }
                } catch (Throwable ignored) {
                    enqueuePriceCheckJob(c, true);
                } finally {
                    main.removeCallbacks(release);
                    release.run();
                }
            }
        }, "morphe-price-alarm").start();
    }

    /**
     * Run the check as a background job (network constraint, no
     * UI). Android may delay it when the phone restricts the app
     * in battery settings; it never opens the app to compensate.
     */
    private static void enqueuePriceCheckJob(Context c,
            boolean replaceIfPending) {
        try {
            android.app.job.JobScheduler scheduler =
                    (android.app.job.JobScheduler) c.getSystemService(
                            Context.JOB_SCHEDULER_SERVICE);
            if (scheduler == null) throw new IllegalStateException();
            if (!replaceIfPending
                    && scheduler.getPendingJob(PRICE_JOB_ONESHOT_ID) != null) {
                return;
            }
            if (CartCheckout.isBgCheckRunning()) return;
            android.content.ComponentName service =
                    new android.content.ComponentName(c,
                            PriceTrackJobService.class);
            // Expedited first so a due check is not deferred for
            // hours with the app closed; Android quotas it, so a
            // normal job is the fallback when it is rejected.
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    android.app.job.JobInfo expedited =
                            new android.app.job.JobInfo.Builder(
                                    PRICE_JOB_ONESHOT_ID, service)
                                    .setRequiredNetworkType(
                                            android.app.job.JobInfo
                                                    .NETWORK_TYPE_ANY)
                                    .setExpedited(true)
                                    .build();
                    if (scheduler.schedule(expedited)
                            == android.app.job.JobScheduler
                                    .RESULT_SUCCESS) {
                        ErrorLog.log("carrito",
                                "rastreo en segundo plano: "
                                        + "revision en segundo plano "
                                        + "programada");
                        return;
                    }
                } catch (Throwable ignored) {
                }
            }
            android.app.job.JobInfo job =
                    new android.app.job.JobInfo.Builder(PRICE_JOB_ONESHOT_ID,
                            service)
                            .setRequiredNetworkType(
                                    android.app.job.JobInfo
                                            .NETWORK_TYPE_ANY)
                            .setMinimumLatency(0)
                            .setOverrideDeadline(20 * 60 * 1000L)
                            .build();
            if (scheduler.schedule(job)
                    == android.app.job.JobScheduler.RESULT_SUCCESS) {
                ErrorLog.log("carrito", "rastreo en segundo plano: "
                        + "revision en segundo plano programada");
                return;
            }
            throw new IllegalStateException();
        } catch (Throwable t) {
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "no se pudo programar el trabajo ("
                    + t.getClass().getSimpleName() + ")");
        }
    }

    /** After a check: reset retries, or retry quietly later. */
    static void onPriceCheckFinished(boolean fresh) {
        Context c = ctx;
        if (c == null) return;
        if (prefs == null) {
            prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        }
        String status = CartCheckout.lastBgCheckStatus();
        long now = System.currentTimeMillis();
        if (fresh) {
            prefs.edit().putInt("priceTrackRetries", 0)
                    .putLong("priceTrackLastAt", now)
                    .putLong("priceTrackNextAt",
                            now + priceTrackHours() * 3600000L)
                    .putString("priceTrackLastStatus",
                            status.isEmpty() ? "ok" : status)
                    .commit();
            schedulePriceTracking();
            return;
        }
        if (!pref("priceTrackBg", false)) return;
        int retries = prefs.getInt("priceTrackRetries", 0);
        if (retries >= 3) {
            prefs.edit().putInt("priceTrackRetries", 0)
                    .putLong("priceTrackNextAt",
                            now + priceTrackHours() * 3600000L)
                    .putString("priceTrackLastStatus",
                            status.isEmpty() ? "sin datos" : status)
                    .commit();
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "se espera a la proxima revision");
            schedulePriceTracking();
            return;
        }
        prefs.edit().putInt("priceTrackRetries", retries + 1)
                .putString("priceTrackLastStatus",
                        status.isEmpty() ? "reintento" : status)
                .apply();
        try {
            scheduleAlarmAt(c, now + 30 * 60 * 1000L);
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "reintento en 30 min");
        } catch (Throwable ignored) {
        }
    }

    static boolean spanish() {
        return "es".equals(Locale.getDefault().getLanguage());
    }

    static String t(String es, String en) {
        return spanish() ? es : en;
    }

    /**
     * Status toast; silent when "show toast as status" is off. Toasts are
     * OFF by default: they only show if the user turned them on in
     * Settings > Toasts (a saved choice always wins over the default).
     */
    static void toast(final String msg, boolean throttle) {
        toast(msg, throttle, null);
    }

    /** Status toast of one kind; also silent when that kind is switched off. */
    static void toast(final String msg, boolean throttle, String type) {
        if (!pref("showToastStatus", false)) return;
        if (type != null && !pref(type, false)) return;
        long now = System.currentTimeMillis();
        if (throttle && now - lastToastAt < 3000) return;
        lastToastAt = now;
        final Context c = ctx;
        if (c == null) return;
        main.post(new Runnable() {
            public void run() {
                try {
                    Toast.makeText(c, msg, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    static String norm(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase(Locale.ROOT).trim();
    }

    // ---------- foreground scan loop ----------

    private static volatile boolean scanLoopRunning;

    private static void startScanLoop() {
        if (scanLoopRunning) return;
        scanLoopRunning = true;
        main.postDelayed(new Runnable() {
            public void run() {
                Activity a = current.get();
                if (a == null || a.isFinishing()) {
                    scanLoopRunning = false;
                    return;
                }
                try {
                    scan(a);
                } catch (Throwable t) {
                    Log.w(TAG, "scan fail", t);
                    ErrorLog.log("error", "scan: "
                            + t.getClass().getSimpleName());
                }
                main.postDelayed(this, 900);
            }
        }, 600);
    }

    private static void scan(Activity a) {
        // Never scan the mod's own settings: the Errors tab shows the
        // log, whose promo wording the popup detector read as a popup.
        if (a instanceof SettingsActivity) return;
        if (a.getWindow() == null) return;
        View decor = a.getWindow().getDecorView();
        String decorText = viewText(decor);
        updateSettingsEntry(a, decor, decorText);

        boolean couponSheetOpen = false;
        for (View root : allWindowRoots()) {
            String text = viewText(root);
            if (isCouponSheet(root, text)) couponSheetOpen = true;
            if (featureOn(FEATURE_COUPONS, "coupons") && isCouponSheet(root, text)) {
                if (couponAutoPending && !couponManualOpen) {
                    hideCouponSheet(root);
                }
                onCouponSheetFound(root);
                continue;
            }
            if (featureOn(FEATURE_REWARD_WIDGET_POPUPS, "rewardWidgetPopups")) {
                if (handleRewardPopup(root, text)) continue;
                if (isWidgetPromo(text) && root != decor) {
                    if (clickExact(root, "cerrar") || clickExact(root, "close")
                            || clickExact(root, "x") || clickExact(root, "×")) {
                        toast(t("Popup omitido: widget", "Popup skipped: widget"), true, TOAST_REWARD_WIDGET_POPUP);
                        continue;
                    }
                }
                hideLureIn(root, 0);
                hideWidgetBanner(root);
            }
            if (featureOn(FEATURE_PROMO_POPUPS, "promoPopups")) {
                handlePromoOverlay(root, decor);
            }
        }
        if (couponPanel != null) {
            // The sheet can flicker while it re-renders after applying a
            // code; only drop the panel once the sheet is really gone.
            if (couponSheetOpen || !runningSheets.isEmpty()
                    || couponAutoPending || couponBatchRunning
                    || System.currentTimeMillis()
                            < couponPanelKeepUntil) {
                couponPanelMissingScans = 0;
            } else if (!couponPanel.isAttachedToWindow()
                    || ++couponPanelMissingScans >= 3) {
                removeCouponPanel();
                couponPanelMissingScans = 0;
            }
        }
        maybeAutoOpenCoupons(a, decor, decorText, couponSheetOpen);
        // Cleaner-home must never run on the profile tab: it hid
        // profile sections without registering them, so the layout
        // reconciler lost their identity and could not restore them.
        // Cleaner-home also stays out of the cart and checkout:
        // promo wording on a cart product ("ultimo dia", free
        // shipping) must never hide the product row itself.
        String visible = visibleText(decor);
        boolean cartOrCheckout = visible.contains("ofertas del carrito")
                || visible.contains("articulos seleccionados")
                || visible.contains("forma de pago")
                || visible.contains("realizar el pedido")
                || ((visible.contains("carrito")
                        || visible.contains("cesta"))
                        && (visible.contains("envio nacional")
                                || visible.contains("internacional")));
        if (featureOn(FEATURE_CLEANER_HOME, "cleanerHome")
                && a.getClass().getName().contains("MainTabsActivity")
                && !cartOrCheckout
                && !LayoutCustomizer.isProfileScreen(a, decor)) {
            hidePromoBanners(decor, 0);
        }
        if ((features & (FEATURE_CUSTOMIZE | FEATURE_CLEANER_HOME
                | FEATURE_HIDE_EMAIL_BANNER | FEATURE_HIDE_PROMOTED)) != 0) {
            LayoutCustomizer.handle(a, decor);
        }
        if (featureOn(FEATURE_REWARD_WIDGET_POPUPS, "rewardWidgetPopups")
                || featureOn(FEATURE_PROMO_POPUPS, "promoPopups")) scanWebPopups();
        captureProductLink(a, decorText);
        CartCheckout.handle(a, decor, decorText);
        boolean rawDogScreen = isDogScreen(decorText);
        if (!rawDogScreen) { dogNoEffect = false; dogDoneEntry = false; }
        boolean dogScreen = featureOn(FEATURE_DOG_NURSERY, "dogNursery")
                && rawDogScreen;
        if (dogScreen) maybeStartDogNursery(a);
        if (!dogScreen && featureOn(FEATURE_DAILY_REWARDS, "dailyRewards")) {
            maybeStartGames(a);
        }
    }

    // ---------- generic view helpers ----------

    static void collectViews(View v, List<View> out, int depth) {
        if (v == null || depth > 22 || out.size() > 3000) return;
        // Never read our own coupon panel back as if it were SHEIN's text:
        // its "ahorro $X" rows would fake the saving of every later code.
        Object tag = v.getTag();
        if (tag instanceof Integer && (Integer) tag == COUPON_PANEL_TAG) return;
        out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collectViews(g.getChildAt(i), out, depth + 1);
        }
    }

    static String viewText(View v) {
        StringBuilder s = new StringBuilder();
        List<View> all = new ArrayList<>();
        collectViews(v, all, 0);
        for (View x : all) {
            if (x instanceof TextView) {
                CharSequence t = ((TextView) x).getText();
                if (t != null) s.append(t).append(' ');
            }
            CharSequence cd = x.getContentDescription();
            if (cd != null) s.append(cd).append(' ');
        }
        return norm(s.toString());
    }

    /** Every window of the process (activity, dialogs, bottom sheets). Main thread only. */
    static List<View> allWindowRoots() {
        LinkedHashSet<View> roots = new LinkedHashSet<>();
        Activity a = current.get();
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Object inst = wmg.getMethod("getInstance").invoke(null);
            Field f = wmg.getDeclaredField("mViews");
            f.setAccessible(true);
            Object views = f.get(inst);
            if (views instanceof List) {
                for (Object v : new ArrayList<>((List<?>) views)) {
                    if (v instanceof View) roots.add((View) v);
                }
            }
        } catch (Throwable ignored) {
        }
        if (a != null && a.getWindow() != null) roots.add(a.getWindow().getDecorView());
        return new ArrayList<>(roots);
    }

    static List<String> captureTextsMain() {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (View r : allWindowRoots()) {
            List<View> all = new ArrayList<>();
            collectViews(r, all, 0);
            for (View x : all) {
                if (x.getVisibility() == View.GONE) continue;
                if (x instanceof TextView) {
                    CharSequence t = ((TextView) x).getText();
                    if (t != null) {
                        String v = t.toString().trim().replaceAll("\\s+", " ");
                        if (v.length() >= 2 && v.length() <= 300) out.add(v);
                    }
                }
                CharSequence cd = x.getContentDescription();
                if (cd != null && cd.length() >= 2 && cd.length() <= 300) out.add(cd.toString().trim());
            }
        }
        return new ArrayList<>(out);
    }

    static List<String> rawTexts() {
        if (Looper.myLooper() == Looper.getMainLooper()) return captureTextsMain();
        final List<String>[] box = new List[1];
        final CountDownLatch latch = new CountDownLatch(1);
        main.post(new Runnable() {
            public void run() {
                try {
                    box[0] = captureTextsMain();
                } catch (Throwable ignored) {
                }
                latch.countDown();
            }
        });
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (Throwable ignored) {
        }
        return box[0] == null ? new ArrayList<String>() : box[0];
    }

    static String screenText() {
        StringBuilder sb = new StringBuilder();
        for (String s : rawTexts()) sb.append(s).append(" | ");
        return norm(sb.toString());
    }

    static View findClickableExact(View root, String exact) {
        List<View> all = new ArrayList<>();
        collectViews(root, all, 0);
        for (View x : all) {
            if (x.getVisibility() != View.VISIBLE || !x.isShown()) continue;
            String t = "";
            if (x instanceof TextView) t = norm(String.valueOf(((TextView) x).getText()));
            if (t.isEmpty()) t = norm(String.valueOf(x.getContentDescription()));
            if (!t.equals(exact)) continue;
            View cur = x;
            for (int i = 0; i < 5 && cur != null; i++) {
                if (cur.isClickable() && cur.isEnabled()) return cur;
                cur = cur.getParent() instanceof View ? (View) cur.getParent() : null;
            }
            return x;
        }
        return null;
    }

    static boolean clickExact(View root, String exact) {
        View v = findClickableExact(root, exact);
        if (v == null) return false;
        try {
            return v.performClick();
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean functional(String t) {
        String[] ok = {"login", "iniciar sesion", "password", "contrasena", "privacy", "privacidad",
                "payment", "pago", "tarjeta", "captcha", "verific", "permission", "permiso",
                "mis cupones", "aplicar cupon", "recomendado para ti", "cupon de producto"};
        for (String k : ok) if (t.contains(k)) return true;
        return false;
    }

    static boolean promoText(String t) {
        String[] k = {"ahorros maximos", "ver en el carrito", "ruleta", "gira y gana",
                "iphone dou", "sorteo", "regalo sorpresa", "cupon sorpresa",
                "oferta exclusiva para ti", "elige tu regalo", "creditos de recompensa",
                "hasta 60%", "producto gratis", "tu regalo especial",
                "devolucion de credito", "gira recomp", "jackpot",
                "usuarios preferenciales", "cupones de alto valor"};
        for (String s : k) if (t.contains(s)) return true;
        return false;
    }

    /**
     * Strong promotional wording for a popup overlay (ES/EN). The two
     * popups that escaped on a real phone -- "Tu regalo especial" with
     * coupons/credit/countdown on home and the green "Gira recomp
     * grandes" wheel on profile -- match none of the old narrow phrases,
     * and their close X is a picture with no text, so detection cannot
     * rely on the old phrase list or on a text close button.
     */
    static boolean strongPromoText(String t) {
        if (promoText(t)) return true;
        String[] k = {"tu regalo", "regalo especial", "special gift", "free gift",
                "regalo gratis", "devolucion de credito", "credit back",
                "vence en", "expires in", "gira recomp", "spin to win",
                "spin and win", "jackpot", "usuarios preferenciales",
                "preferred users", "solo para ti", "just for you",
                "cupones de alto valor", "high-value coupons",
                "shein saver", "shein club", "unete ahora", "join now",
                "oferta exclusiva", "exclusive offer", "descuento extra",
                "extra discount", "% apagado", "% off", "comprar ahora",
                "shop now", "buy now", "promocion", "promotion",
                "recompensas grandes", "big rewards", "gira y gana",
                "ruleta", "lucky draw", "sorteo", "producto gratis",
                "free item", "credito de", "hasta $", "up to $",
                "felicidades", "congratulations", "% de descuento",
                "% discount", "ultimo dia", "last day",
                "mejor oferta actual", "best current offer",
                "no te pierdas", "dont miss", "don't miss",
                "disfruta esta oferta", "enjoy this offer",
                "omitir por ahora", "skip for now", "total ahorrado",
                "total saved", "ofertas del carrito", "cart offers",
                "aplica automaticamente los mejores descuentos",
                "best discounts applied automatically"};
        int hits = 0;
        for (String s : k) if (t.contains(s)) hits++;
        // One unmistakable phrase, or two weaker ones together, so a
        // normal product card ("Promocion" label alone) is not enough
        // unless it sits in an overlay with a close X (checked by caller
        // through the overlay shape, not by text alone).
        return hits >= 2
                || t.contains("tu regalo especial")
                || t.contains("gira recomp")
                || t.contains("jackpot")
                || t.contains("devolucion de credito")
                || t.contains("cupones de alto valor")
                || t.contains("usuarios preferenciales")
                || t.contains("tu regalo")
                || t.contains("mejor oferta actual")
                || t.contains("disfruta esta oferta")
                || t.contains("omitir por ahora")
                || t.contains("best current offer")
                || t.contains("enjoy this offer")
                || t.contains("skip for now")
                || (t.contains("felicidades")
                        && t.contains("de descuento"))
                || (t.contains("congratulations")
                        && t.contains("discount"));
    }

    /**
     * Dialogs that must never be auto-closed: anything functional or
     * user-started (login, privacy, payment/checkout, captcha,
     * permissions, coupon sheet, the mod's own settings, confirmations).
     */
    static boolean functionalDialog(String t) {
        String[] ok = {"iniciar sesion", "log in", "login", "contrasena", "password",
                "privacidad", "privacy", "terminos", "terms of",
                "finalizar compra", "checkout", "confirmar pedido", "place order",
                "metodo de pago", "payment method", "pagar ahora", "pay now",
                "captcha", "codigo de verificacion", "verification code",
                "verifica tu identidad", "verify your identity",
                "permiso", "permission", "mis cupones", "my coupons",
                "aplicar cupon", "apply coupon", "recomendado para ti",
                "morphe shein", "direccion de envio", "shipping address",
                "cerrar sesion", "sign out", "eliminar cuenta", "delete account",
                "eliminar producto", "remove item", "pedido confirmado",
                "anadir al carrito", "add to bag", "add to cart",
                "comprar ahora", "buy now", "selecciona talla",
                "select size", "guia de tallas", "size guide",
                "order confirmed", "actualizar la app", "update the app",
                "atencion al cliente", "servicio al cliente",
                "customer service", "customer support"};
        for (String k : ok) if (t.contains(k)) return true;
        return false;
    }

    /** View classes that are promotional dialogs/overlays by construction. */
    static boolean promoDialogClass(String cn) {
        if (cn.contains("Cashier") || cn.contains("SuiAlertDialog")
                || cn.contains("VerifyWebDialog")
                || cn.contains("AgeVerification")) return false;
        // Plain checkout/payment dialogs are functional, but the
        // retention/offer sheets shown over cart and checkout are
        // promotional even when their class name says Checkout.
        if (cn.contains("Checkout") && !cn.contains("Retention")
                && !cn.contains("Promotion") && !cn.contains("Benefit")
                && !cn.contains("Offer") && !cn.contains("Detainment")) {
            return false;
        }
        String[] k = {"StaticPopupComponent", "pop/render/component/WebViewComponent",
                "MeFreeGiftDialog", "MeMemberPaybackDialog", "MeOrderRetentionDialog",
                "MemberCardRenewDialog", "JoinClubBottomPopupDialog",
                "SuperSaverDialog", "PrimeClubPurchaseDialog", "SurpriseCouponPopup",
                "TrendNewUserGuideDialog", "ExclusiveGuideADialog",
                "ExclusiveGuideBDialog", "NotificationSubscribeBindDialog",
                "WidgetCommonDialog", "DetainmentDialog", "LiveCouponDialogFragment",
                "ShopBagPromotionDialog", "NewPromotionAddOnDialog",
                "MixPromotionAddOnDialog", "UrgentBenefitDialog", "LowStockDialog",
                "CartCheckoutGuideDialog", "CouponReceiveTipDialog",
                "ShopCartGiftRententionDialog", "NewProductRecommendDialog",
                "FloatingLure", "CartLure", "LureWidget", "HomeFloating",
                "FloatingLayer", "RetentionDialog", "ExitBenefitDialog",
                "LiveRetainDialog", "StrategyPopupLayer",
                "PopupLayerDialogTask", "CartPopupCoordinator",
                "TradeFlowCouponNonBlockingDialog"};
        for (String s : k) if (cn.contains(s)) return true;
        return false;
    }

    /** Text of the views actually shown inside a subtree. */
    static String visibleViewText(View root) {
        StringBuilder sb = new StringBuilder();
        List<View> all = new ArrayList<>();
        collectViews(root, all, 0);
        for (View x : all) {
            if (!x.isShown()) continue;
            if (x instanceof TextView) {
                CharSequence t = ((TextView) x).getText();
                if (t != null) sb.append(t).append(' ');
            }
            CharSequence cd = x.getContentDescription();
            if (cd != null) sb.append(cd).append(' ');
        }
        return norm(sb.toString());
    }

    /**
     * Generic safety net for every promotional popup route, not only the
     * pop engine patched at bytecode level: profile/home dialog jobs,
     * club/saver dialogs, cart lure/recommend dialogs, H5 overlays and
     * timed campaigns all end up as either a separate dialog window or
     * an overlay inside the activity window. The old code only looked
     * at separate windows, only for a narrow phrase list, and only
     * clicked a text "cerrar/x" -- the escaped popups are overlays
     * whose X is a picture, so all three checks missed them.
     *
     * Only the close X is ever tapped (a small clickable in the
     * overlay's top-right corner with no call-to-action text); if there
     * is none, the overlay itself is hidden. Buy/spin/join controls are
     * never touched, and functional dialogs are allowlisted.
     */
    private static final Map<String, Long> recentPopupLogs = new HashMap<>();

    private static void logPopupOnce(String message) {
        long now = System.currentTimeMillis();
        Long last = recentPopupLogs.get(message);
        if (last != null && now - last < 60000) return;
        recentPopupLogs.put(message, now);
        ErrorLog.log("popup", message);
    }

    /** Safe log label for a popup: category keywords only. */
    static String promoCategory(String t) {
        if (t == null) return "promocional";
        String[] keys = {"cupon", "descuento", "envio gratis", "regalo",
                "ruleta", "recompensa", "oferta", "club", "puntos",
                "ultimo dia", "felicidades", "promocion"};
        StringBuilder sb = new StringBuilder();
        for (String k : keys) {
            if (t.contains(k)) {
                if (sb.length() > 0) sb.append('/');
                sb.append(k);
            }
        }
        return sb.length() == 0 ? "promocional" : sb.toString();
    }

    static void handlePromoOverlay(View root, View decor) {
        try {
            String text = visibleViewText(root);
            if (text.isEmpty() && root == decor) return;

            if (root != decor) {
                // Separate dialog window: the window itself is the
                // overlay, so functional/reward checks apply to it.
                if (functionalDialog(text) || isCouponSheet(root, text)) return;
                // The streak gift box / points popup are claimed by the
                // reward feature; never just close them here.
                if (isGiftBoxPopup(text) || isRewardPopup(text)) return;
                if (strongPromoText(text) || hasPromoDialogClass(root)) {
                    closePromoOverlay(root, decor, text);
                }
                return;
            }
            // Overlay inside the activity window. Do NOT judge it by the
            // whole page text: the cart page behind a discount sheet
            // says "200 Punto", which with the sheet's "Felicidades"
            // faked the points popup and protected the sheet; a
            // checkout page likewise fakes functional wording. The
            // checks below run on the overlay candidate's own text.
            // Overlay inside the activity window: find promo text or a
            // promotional dialog view, then climb to the overlay
            // container (big, but clearly not the whole page).
            List<View> all = new ArrayList<>();
            collectViews(decor, all, 0);
            for (View x : all) {
                if (!x.isShown() || x == decor) continue;
                boolean seed = promoDialogClass(x.getClass().getName());
                if (!seed && x instanceof TextView) {
                    String own = norm(String.valueOf(((TextView) x).getText()));
                    seed = own.length() >= 4 && strongPromoText(own);
                }
                if (!seed) continue;
                View candidate = overlayContainer(x, decor);
                if (candidate == null) {
                    logPopupOnce("promocional detectado pero sin "
                            + "contenedor cerrable: "
                            + promoCategory(visibleViewText(x)));
                    continue;
                }
                String ownText = visibleViewText(candidate);
                if (isCouponSheet(candidate, ownText)
                        || functionalDialog(ownText)
                        || isGiftBoxPopup(ownText)
                        || isRewardPopup(ownText)) {
                    logPopupOnce("no cerrado, parece funcional: "
                            + promoCategory(ownText));
                    continue;
                }
                if (closePromoOverlay(candidate, decor, ownText)) return;
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean hasPromoDialogClass(View root) {
        List<View> all = new ArrayList<>();
        collectViews(root, all, 0);
        for (View x : all) {
            if (x.isShown() && promoDialogClass(x.getClass().getName())) return true;
        }
        return false;
    }

    /**
     * Highest ancestor of a promo seed that still looks like an overlay:
     * at least half the screen wide and a fifth tall, limited text, and
     * not containing the bottom navigation or a whole tab page.
     */
    /** Scrolling containers hold a whole tab page; never an overlay. */
    private static boolean isScrollContainer(View v) {
        String cn = v.getClass().getName();
        return cn.contains("RecyclerView") || cn.contains("ScrollView")
                || cn.contains("NestedScroll") || cn.contains("ViewPager")
                || cn.contains("ListView") || cn.contains("GridView");
    }

    /**
     * How many functional tab sections a text mentions. Two or more
     * means page content, not a popup: the profile RecyclerView says
     * cupones/puntos/cartera + mis pedidos + servicio al cliente,
     * which the old whole-page check missed because "mi perfil" lives
     * in the header outside the list -- so the generic closer climbed
     * to the whole profile list and hid it, leaving Yo blank.
     */
    private static int functionalAnchors(String text) {
        String[] anchors = {"mis pedidos", "servicio al cliente",
                "lista de deseos", "tarjeta de regalo", "check in diario",
                "centro de encuestas", "mi perfil", "historial",
                "no pagado", "devolucion"};
        int n = 0;
        for (String a : anchors) if (text.contains(a)) n++;
        if (text.contains("cupones") && text.contains("puntos")
                && text.contains("cartera")) n++;
        return n;
    }

    private static View overlayContainer(View seed, View decor) {
        View best = null;
        View cur = seed;
        while (cur != null && cur != decor) {
            // The page's scrolling container (and anything above it)
            // is the tab itself, never a closable overlay.
            if (isScrollContainer(cur)) break;
            if (cur.getWidth() >= decor.getWidth() * 0.5f
                    && cur.getHeight() >= decor.getHeight() * 0.18f
                    && cur.getHeight() <= decor.getHeight() * 0.78f) {
                String text = visibleViewText(cur);
                int navHits = 0;
                for (String label : new String[]{"comprar", "categoria",
                        "trends", "cesta", "yo"}) {
                    if (text.contains(label)) navHits++;
                }
                boolean wholePage = text.length() > 600
                        || navHits >= 4
                        || functionalAnchors(text) >= 2;
                if (wholePage) break;
                best = cur;
            }
            cur = cur.getParent() instanceof View ? (View) cur.getParent() : null;
        }
        return best;
    }

    /**
     * Close a promotional overlay by its X (small clickable in the
     * top-right corner, picture or text), or hide the overlay when it
     * has no usable X. Never taps buy/spin/join controls.
     */
    private static boolean closePromoOverlay(View candidate, View decor,
                                             String ownText) {
        if (candidate == null || candidate == decor) return false;
        // Log only the promo category, never the raw sheet text:
        // page text can carry the user's address or order details.
        String what = promoCategory(ownText);
        int pctW = decor.getWidth() > 0
                ? Math.round(100f * candidate.getWidth() / decor.getWidth()) : 0;
        int pctH = decor.getHeight() > 0
                ? Math.round(100f * candidate.getHeight() / decor.getHeight()) : 0;
        String size = " (" + pctW + "%x" + pctH + "%)";
        View close = findCloseX(candidate);
        if (close != null) {
            try {
                if (close.performClick()) {
                    ErrorLog.log("popup", "cerrado con la X" + size + ": " + what);
                    toast(t("Popup omitido", "Popup skipped"), true, TOAST_PROMO_POPUP);
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        // "Skip for now" is the sheet's own way out on checkout offers;
        // the offer button itself ("Disfruta esta oferta") is never tapped.
        if (clickExact(candidate, "omitir por ahora")
                || clickExact(candidate, "skip for now")
                || clickExact(candidate, "ahora no")
                || clickExact(candidate, "not now")) {
            ErrorLog.log("popup", "omitido con Omitir por ahora" + size + ": " + what);
            toast(t("Popup omitido", "Popup skipped"), true, TOAST_PROMO_POPUP);
            return true;
        }
        // Text close buttons anywhere in the overlay, as before.
        if (clickExact(candidate, "cerrar") || clickExact(candidate, "close")
                || clickExact(candidate, "x") || clickExact(candidate, "×")) {
            ErrorLog.log("popup", "cerrado con boton de texto" + size + ": " + what);
            toast(t("Popup omitido", "Popup skipped"), true, TOAST_PROMO_POPUP);
            return true;
        }
        // Hiding is the last resort and only for overlay-sized views:
        // never a scrolling container, never most of the screen, never
        // a container holding several functional sections. A separate
        // dialog window (no parent) may be hidden whole.
        boolean pageSized = candidate.getParent() != null
                && (isScrollContainer(candidate)
                        || candidate.getHeight() > decor.getHeight() * 0.62f
                        || functionalAnchors(ownText == null ? "" : ownText) >= 2);
        if (pageSized) {
            logPopupOnce("no ocultado, contenedor de pagina" + size
                    + ": " + what);
            return false;
        }
        if (candidate.getVisibility() == View.VISIBLE) {
            candidate.setVisibility(View.GONE);
            ErrorLog.log("popup", "ocultado sin X usable" + size + ": " + what);
            toast(t("Popup omitido", "Popup skipped"), true, TOAST_PROMO_POPUP);
            return true;
        }
        ErrorLog.log("popup", "no se pudo cerrar: " + what);
        return false;
    }

    /** Small clickable in the overlay's top-right corner: the picture X. */
    private static View findCloseX(View candidate) {
        try {
            float density = candidate.getResources().getDisplayMetrics().density;
            int[] loc = new int[2];
            candidate.getLocationOnScreen(loc);
            int left = loc[0];
            int top = loc[1];
            int width = candidate.getWidth();
            int height = candidate.getHeight();
            if (width <= 0 || height <= 0) return null;
            List<View> all = new ArrayList<>();
            collectViews(candidate, all, 0);
            View best = null;
            int bestScore = Integer.MAX_VALUE;
            for (View x : all) {
                if (x == candidate || !x.isShown() || !x.isClickable()
                        || !x.isEnabled()) continue;
                int w = x.getWidth();
                int h = x.getHeight();
                if (w < 18 * density || h < 18 * density
                        || w > 84 * density || h > 84 * density) continue;
                String own = "";
                if (x instanceof TextView) {
                    own = norm(String.valueOf(((TextView) x).getText()));
                }
                if (own.isEmpty()) own = norm(String.valueOf(x.getContentDescription()));
                boolean closeText = own.isEmpty() || own.equals("x")
                        || own.equals("×") || own.equals("cerrar")
                        || own.equals("close");
                if (!closeText) continue;
                int[] xloc = new int[2];
                x.getLocationOnScreen(xloc);
                int cx = xloc[0] + w / 2;
                int cy = xloc[1] + h / 2;
                // Top-right corner of the overlay, where SHEIN puts the X.
                if (cx < left + width * 0.72f) continue;
                if (cy > top + height * 0.22f) continue;
                int score = (int) ((cx - (left + width)) * (cx - (left + width))
                        + (cy - top) * (cy - top));
                if (score < bestScore) {
                    bestScore = score;
                    best = x;
                }
            }
            return best;
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ---------- reward / widget popups, floating offers ----------

    static boolean isWidgetPromo(String t) {
        return t.contains("agrega el widget") || t.contains("widget a tu pantalla de inicio")
                || t.contains("add the widget") || t.contains("widget to your home screen");
    }

    /**
     * Streak gift box ("Registro para 2 día / Abre tu caja de regalo
     * ahora" with an "Ábrelo" button). The gift wording must be in the
     * same window as the button, so "Ábrelo"/"Open it" is never tapped
     * on product pages or anywhere else.
     */
    static boolean isGiftBoxPopup(String t) {
        return t.contains("abre tu caja de regalo") || t.contains("caja de regalo ahora")
                || (t.contains("caja de regalo") && (t.contains("registro para")
                        || t.contains("dias racha") || t.contains("dias de racha")))
                || t.contains("open your gift box") || t.contains("gift box now")
                || (t.contains("gift box") && (t.contains("check-in")
                        || t.contains("check in") || t.contains("streak")
                        || t.contains("reward")));
    }

    static boolean isRewardPopup(String t) {
        return t.contains("aqui esta tu recompensa") || t.contains("here is your reward")
                || (t.contains("felicidades") && t.contains("puntos"))
                || (t.contains("congratulations") && t.contains("points"))
                || ((t.contains("dias de racha") || t.contains("dias racha"))
                        && t.contains("puntos"))
                || ((t.contains("day streak") || t.contains("days streak"))
                        && t.contains("points"))
                || (t.contains("entendido") && t.contains("puntos") && t.contains("recompensa"))
                || (t.contains("got it") && t.contains("points") && t.contains("reward"));
    }

    private static void rewardClaimedToast() {
        long now = System.currentTimeMillis();
        if (now - lastRewardClaimToastAt < 10000) return;
        lastRewardClaimToastAt = now;
        ErrorLog.log("recompensa", "recompensa de racha/puntos reclamada");
        toast(t("Recompensa reclamada", "Reward claimed"), true, TOAST_REWARD_CLAIMED);
    }

    /** Re-scan soon after opening the gift box to catch "Entendido". */
    private static void scheduleFastRewardRescan() {
        for (long delay : new long[]{350, 750}) {
            main.postDelayed(new Runnable() {
                public void run() {
                    Activity a = current.get();
                    if (a == null || a.isFinishing()) return;
                    try {
                        scan(a);
                    } catch (Throwable t) {
                        Log.w(TAG, "fast reward rescan fail", t);
                    }
                }
            }, delay);
        }
    }

    /**
     * Hide the reward overlay before tapping its button, when it can be
     * told apart from the page underneath: a separate dialog window, or
     * the highest container below the decor whose own text is just the
     * popup's. Visibility is restored shortly after, so a reused window
     * can never stay invisible; by then the claim has normally closed
     * the popup, and if it has not, the next scan hides/taps it again.
     */
    private static void hideRewardOverlay(View root, View button) {
        try {
            Activity a = current.get();
            View decor = a != null && a.getWindow() != null
                    ? a.getWindow().getDecorView() : null;
            View target = null;
            if (root != decor) {
                target = root;
            } else {
                View cur = button.getParent() instanceof View
                        ? (View) button.getParent() : null;
                while (cur != null && cur != decor) {
                    String own = viewText(cur);
                    if (own.length() > 500
                            || !(isGiftBoxPopup(own) || isRewardPopup(own))) break;
                    target = cur;
                    cur = cur.getParent() instanceof View ? (View) cur.getParent() : null;
                }
            }
            if (target == null || target == decor
                    || target.getVisibility() != View.VISIBLE) return;
            final View hide = target;
            hide.setVisibility(View.INVISIBLE);
            main.postDelayed(new Runnable() {
                public void run() {
                    try {
                        if (hide.getVisibility() == View.INVISIBLE) {
                            hide.setVisibility(View.VISIBLE);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }, 1600);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Claim the streak reward quietly while SHEIN is in the foreground:
     * tap "Ábrelo" on the gift box, then "Entendido" on the points
     * popup, hiding the overlay first so it never interrupts. Only the
     * completed claim shows a status toast.
     */
    static boolean handleRewardPopup(View root, String text) {
        if (isGiftBoxPopup(text)) {
            View open = findClickableExact(root, "abrelo");
            if (open == null) open = findClickableExact(root, "open it");
            if (open == null) return false;
            long now = System.currentTimeMillis();
            if (now - lastGiftBoxClickAt < 2000) return true;
            lastGiftBoxClickAt = now;
            hideRewardOverlay(root, open);
            boolean clicked;
            try {
                clicked = open.performClick();
            } catch (Throwable ignored) {
                clicked = false;
            }
            if (clicked) scheduleFastRewardRescan();
            return clicked;
        }
        if (!isRewardPopup(text)) return false;
        View ok = findClickableExact(root, "entendido");
        if (ok == null) ok = findClickableExact(root, "got it");
        if (ok == null) return false;
        hideRewardOverlay(root, ok);
        boolean clicked;
        try {
            clicked = ok.performClick();
        } catch (Throwable ignored) {
            clicked = false;
        }
        if (clicked) rewardClaimedToast();
        return clicked;
    }

    static void hideLureIn(View v, int depth) {
        if (v == null || depth > 14 || v.getVisibility() != View.VISIBLE) return;
        String cn = v.getClass().getName();
        if (cn.contains("FloatingLure") || cn.contains("CartLure") || cn.contains("LureWidget")) {
            v.setVisibility(View.GONE);
            toast(t("Popup omitido: oferta flotante", "Popup skipped: floating offer"), true, TOAST_REWARD_WIDGET_POPUP);
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) hideLureIn(g.getChildAt(i), depth + 1);
        }
    }

    /** Bottom banner "add the widget": hide its container, never tap it. */
    static void hideWidgetBanner(View root) {
        try {
            List<View> all = new ArrayList<>();
            collectViews(root, all, 0);
            float density = root.getResources().getDisplayMetrics().density;
            for (View x : all) {
                if (!(x instanceof TextView) || x.getVisibility() != View.VISIBLE) continue;
                if (!isWidgetPromo(norm(String.valueOf(((TextView) x).getText())))) continue;
                View target = x;
                View cur = x.getParent() instanceof View ? (View) x.getParent() : null;
                for (int i = 0; i < 4 && cur != null && cur != root; i++) {
                    if (cur.getHeight() > 0 && cur.getHeight() <= 190 * density) target = cur;
                    else break;
                    cur = cur.getParent() instanceof View ? (View) cur.getParent() : null;
                }
                if (target != root && target.getVisibility() == View.VISIBLE) {
                    target.setVisibility(View.GONE);
                    toast(t("Popup omitido: widget", "Popup skipped: widget"), true, TOAST_REWARD_WIDGET_POPUP);
                }
                return;
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * H5/WebView versions of the reward/widget popups, including the
     * streak gift box: hide its overlay, tap "Ábrelo", then tap
     * "Entendido" on the points popup. Never taps "Agregar ahora", and
     * "Ábrelo"/"Open it" only with gift-box wording on the same page.
     */
    static void scanWebPopups() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(new Runnable() {
                public void run() {
                    scanWebPopups();
                }
            });
            return;
        }
        try {
            for (WebView w : findWebViewsMain()) {
                if (!w.isShown()) continue;
                // The nursery page is a game, not a popup: the generic
                // H5 closer was hiding/clicking inside it mid-care.
                if (webViewIsDog(w)) continue;
                boolean promoOn = featureOn(FEATURE_PROMO_POPUPS, "promoPopups");
                boolean rewardOn = featureOn(FEATURE_REWARD_WIDGET_POPUPS,
                        "rewardWidgetPopups");
                String js = "(function(){try{var promoOn=" + promoOn
                        + ";var rewardOn=" + rewardOn + ";"
                        + "var norm=function(s){return (s||'').toString().normalize('NFD').replace(/[\\u0300-\\u036f]/g,'').toLowerCase();};"
                        + "var txt=function(e){return norm(e.innerText||e.textContent).replace(/\\s+/g,' ').trim();};"
                        + "var body=norm(document.body?document.body.innerText:'');"
                        + "var els=document.querySelectorAll('button,a,[role=button],div,span');"
                        + "var findBtn=function(names){var best=null,bestArea=1e18,bestPref=false;for(var i=0;i<els.length;i++){var e=els[i];if(names.indexOf(txt(e))<0)continue;var r=e.getBoundingClientRect();if(r.width<8||r.height<8)continue;var pref=(e.tagName==='BUTTON'||e.tagName==='A'||e.getAttribute('role')==='button');var area=r.width*r.height;if((pref&&!bestPref)||(pref===bestPref&&area<bestArea)){best=e;bestArea=area;bestPref=pref;}}return best;};"
                        + "var hideOverlay=function(btn){var best=null,c=btn.parentElement;while(c&&c!==document.body){var t=norm(c.innerText||'');if(t.length>500)break;var cs=window.getComputedStyle(c);var r=c.getBoundingClientRect();if((cs.position==='fixed'||cs.position==='absolute')&&r.height>=window.innerHeight*0.4)best=c;c=c.parentElement;}if(best){best.style.visibility='hidden';best.style.pointerEvents='none';setTimeout(function(){best.style.visibility='';best.style.pointerEvents='';},4000);}};"
                        + "var gift=(body.indexOf('abre tu caja de regalo')>=0||body.indexOf('caja de regalo ahora')>=0||(body.indexOf('caja de regalo')>=0&&(body.indexOf('registro para')>=0||body.indexOf('dias racha')>=0||body.indexOf('dias de racha')>=0))||body.indexOf('open your gift box')>=0||body.indexOf('gift box now')>=0||(body.indexOf('gift box')>=0&&(body.indexOf('check-in')>=0||body.indexOf('check in')>=0||body.indexOf('streak')>=0||body.indexOf('reward')>=0)));"
                        + "if(rewardOn&&gift){var b=findBtn(['abrelo','open it']);if(b){var now=Date.now();if(window.__morpheGiftAt&&now-window.__morpheGiftAt<2000)return 'giftwait';window.__morpheGiftAt=now;hideOverlay(b);b.click();return 'gift';}}"
                        + "var reward=(body.indexOf('aqui esta tu recompensa')>=0||body.indexOf('here is your reward')>=0||(body.indexOf('felicidades')>=0&&body.indexOf('puntos')>=0)||(body.indexOf('congratulations')>=0&&body.indexOf('points')>=0)||((body.indexOf('dias de racha')>=0||body.indexOf('dias racha')>=0)&&body.indexOf('puntos')>=0)||((body.indexOf('day streak')>=0||body.indexOf('days streak')>=0)&&body.indexOf('points')>=0)||(body.indexOf('entendido')>=0&&body.indexOf('puntos')>=0&&body.indexOf('recompensa')>=0)||(body.indexOf('got it')>=0&&body.indexOf('points')>=0&&body.indexOf('reward')>=0));"
                        + "if(rewardOn&&reward){var b2=findBtn(['entendido','got it']);if(b2){var now2=Date.now();if(window.__morpheRewardAt&&now2-window.__morpheRewardAt<2000)return 'rewardwait';window.__morpheRewardAt=now2;hideOverlay(b2);b2.click();return 'reward';}}"
                        + "if(rewardOn&&(body.indexOf('agrega el widget')>=0||body.indexOf('widget a tu pantalla de inicio')>=0)){ for(var i=0;i<els.length;i++){var e=els[i];var t=txt(e);  if(t==='agregar ahora')continue;  if(t==='x'||t==='\\u00d7'||t==='cerrar'||t==='close'){var r=e.getBoundingClientRect();   if(r.width>=8&&r.height>=8){e.click();return 'widget';}}}"
                        + " for(var i=0;i<els.length;i++){var e=els[i];var t=norm(e.innerText||e.textContent);  if(t.indexOf('agrega el widget')>=0&&t.length<220){var c=e;   for(var k=0;k<6&&c.parentElement;k++){var pt=norm(c.parentElement.innerText||'');    if(pt.length>=220)break;c=c.parentElement;}   c.style.display='none';return 'widget';}}}"
                        + "if(promoOn){var phrases=['tu regalo especial','tu regalo','regalo especial','devolucion de credito','gira recomp','jackpot','usuarios preferenciales','cupones de alto valor','shein saver','shein club','unete ahora','join now','spin to win','lucky draw','ruleta','sorteo','oferta exclusiva','exclusive offer','vence en','expires in','comprar ahora','shop now','solo para ti','just for you','promocion','promotion','felicidades','de descuento','ultimo dia','mejor oferta actual','no te pierdas','disfruta esta oferta','omitir por ahora','total ahorrado','congratulations','last day','best current offer','enjoy this offer','skip for now'];"
                        + "var func=['iniciar sesion','login','contrasena','password','privacidad','privacy','finalizar compra','checkout','captcha','codigo de verificacion','permiso','permission','mis cupones','aplicar cupon','direccion de envio','cerrar sesion'];"
                        + "var hits=function(t){var n=0;for(var i=0;i<phrases.length;i++)if(t.indexOf(phrases[i])>=0)n++;return n;};"
                        + "var isFunc=function(t){for(var i=0;i<func.length;i++)if(t.indexOf(func[i])>=0)return true;return false;};"
                        + "for(var i=0;i<els.length;i++){var e=els[i];var t=txt(e);if(t.length<4||t.length>700)continue;if(hits(t)<1)continue;"
                        + "var ov=null,c=e;while(c&&c!==document.body){var ct=txt(c);if(ct.length>800||isFunc(ct))break;var cs=window.getComputedStyle(c);var r=c.getBoundingClientRect();if((cs.position==='fixed'||cs.position==='absolute')&&r.height>=window.innerHeight*0.3&&r.width>=window.innerWidth*0.5)ov=c;c=c.parentElement;}"
                        + "if(!ov)continue;var ot=txt(ov);if(isFunc(ot)||hits(ot)<1)continue;"
                        + "var skip=findBtn(['omitir por ahora','skip for now','ahora no','not now']);if(skip&&ov.contains(skip)){skip.click();return 'promo';}"
                        + "var orc=ov.getBoundingClientRect();var inner=ov.querySelectorAll('button,a,[role=button],div,span,img,svg,i');var closed=false;"
                        + "for(var j=0;j<inner.length;j++){var x=inner[j];var xt=txt(x);if(!(xt===''||xt==='x'||xt==='\u00d7'||xt==='cerrar'||xt==='close'))continue;var xr=x.getBoundingClientRect();if(xr.width<14||xr.height<14||xr.width>96||xr.height>96)continue;var cx=xr.left+xr.width/2,cy=xr.top+xr.height/2;if(cx<orc.left+orc.width*0.7||cy>orc.top+orc.height*0.25)continue;x.click();closed=true;break;}"
                        + "if(!closed)ov.style.display='none';return 'promo';}}"
                                                + "return '';}catch(err){return '';}})()";
                w.evaluateJavascript(js, new android.webkit.ValueCallback<String>() {
                    public void onReceiveValue(String v) {
                        try {
                            String r = v == null ? "" : v.replaceAll("^\"|\"$", "").trim();
                            if (r.equals("gift")) {
                                scheduleFastRewardRescan();
                            } else if (r.equals("reward")) {
                                rewardClaimedToast();
                            } else if (r.equals("widget")) {
                                toast(t("Popup omitido: widget", "Popup skipped: widget"), true, TOAST_REWARD_WIDGET_POPUP);
                            } else if (r.equals("promo")) {
                                ErrorLog.log("popup", "cerrado en pagina web/H5");
                                toast(t("Popup omitido", "Popup skipped"), true, TOAST_PROMO_POPUP);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------- cleaner home ----------

    /** Hide floating layers and promotional banners on the home tabs. */
    static void hidePromoBanners(View v, int depth) {
        if (v == null || depth > 16) return;
        if (v.getVisibility() == View.VISIBLE) {
            String cn = v.getClass().getName();
            if (cn.contains("HomeFloating") || cn.contains("FloatingLayer")
                    || cn.contains("FloatingLure") || cn.contains("CartLure")) {
                v.setVisibility(View.GONE);
                return;
            }
            if (v instanceof TextView) {
                String text = norm(String.valueOf(((TextView) v).getText()));
                if (promoText(text) && !functional(text)) {
                    float density = v.getResources().getDisplayMetrics().density;
                    View target = v;
                    View cur = v.getParent() instanceof View ? (View) v.getParent() : null;
                    for (int i = 0; i < 4 && cur != null; i++) {
                        if (cur.getHeight() > 0 && cur.getHeight() <= 190 * density) target = cur;
                        else break;
                        cur = cur.getParent() instanceof View ? (View) cur.getParent() : null;
                    }
                    if (target.getVisibility() == View.VISIBLE
                            && target.getHeight() > 0 && target.getHeight() <= 190 * density
                            && !looksLikeProductRow(target)) {
                        target.setVisibility(View.GONE);
                        return;
                    }
                }
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) hidePromoBanners(g.getChildAt(i), depth + 1);
        }
    }

    /** Image + money price together: a product row, never a banner. */
    private static boolean looksLikeProductRow(View root) {
        List<View> all = new ArrayList<>();
        collectViews(root, all, 0);
        boolean image = false;
        boolean money = false;
        for (View x : all) {
            if (!x.isShown()) continue;
            String cn = x.getClass().getName();
            if ((x instanceof ImageView || cn.contains("Drawee")
                    || cn.contains("GoodsCover"))
                    && x.getWidth() > 40 && x.getHeight() > 40) {
                image = true;
            }
            if (x instanceof TextView) {
                String t = String.valueOf(((TextView) x).getText());
                if (t.contains("$") && t.matches(".*[0-9].*")) {
                    money = true;
                }
            }
            if (image && money) return true;
        }
        return false;
    }

    // ---------- in-app settings ----------

    /** Text of the views actually on screen (hidden tabs/fragments excluded). */
    private static String visibleText(View root) {
        StringBuilder sb = new StringBuilder();
        List<View> all = new ArrayList<>();
        collectViews(root, all, 0);
        for (View x : all) {
            if (!x.isShown()) continue;
            if (x instanceof TextView) {
                CharSequence t = ((TextView) x).getText();
                if (t != null) sb.append(t).append(' ');
            }
            CharSequence cd = x.getContentDescription();
            if (cd != null) sb.append(cd).append(' ');
        }
        return norm(sb.toString());
    }

    /**
     * True only on SHEIN's own Settings screen. The exact activity class is
     * definitive; otherwise several rows that only exist there must be
     * visible at once. Reading every text in the hierarchy (including
     * hidden tabs) made the entry pill appear all over the app, e.g. over
     * the cart's buy button, so only visible text counts and shopping
     * screens are ruled out explicitly.
     */
    private static boolean isSettingsScreen(Activity a, View decor) {
        String cls = a.getClass().getName();
        if (cls.endsWith(".SettingActivity") || cls.endsWith("/SettingActivity")) return true;
        String text = visibleText(decor);
        if (text.contains("carrito") || text.contains("mis cupones")
                || text.contains("aplicar cupon") || text.contains("my coupons")) {
            return false;
        }
        String[] rows = {"mi libreta de direcciones", "mis opciones de pago",
                "administrar mi cuenta", "preferencias de contacto",
                "lista de contactos bloqueados", "borrar cache",
                "politica de privacidad y cookies", "terminos y condiciones",
                "calificacion y comentarios", "my address book",
                "my payment options", "manage my account", "contact preferences",
                "blocked contacts", "clear cache", "privacy policy",
                "terms and conditions", "rate and review"};
        int hits = 0;
        for (String row : rows) if (text.contains(row)) hits++;
        return hits >= 3;
    }

    private static void removeSettingsEntry(Activity a) {
        try {
            if (a == null || a.getWindow() == null) return;
            View decor = a.getWindow().getDecorView();
            if (!(decor instanceof FrameLayout)) return;
            View existing = ((FrameLayout) decor).findViewWithTag(SETTINGS_ENTRY_TAG);
            if (existing != null) ((FrameLayout) decor).removeView(existing);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Entry point on SHEIN's settings screen: a small "Morphe SHEIN" pill
     * that opens the mod settings. (Injecting a native-looking row into
     * SHEIN's own list is not reliable across layouts, so the entry floats
     * over the settings screen instead.)
     */
    private static void updateSettingsEntry(final Activity a, View decor, String decorText) {
        if (!(decor instanceof FrameLayout)) return;
        FrameLayout frame = (FrameLayout) decor;
        View existing = frame.findViewWithTag(SETTINGS_ENTRY_TAG);
        boolean show = featureOn(FEATURE_SETTINGS, "settingsEntry") && isSettingsScreen(a, decor);
        if (!show) {
            if (existing != null) frame.removeView(existing);
            return;
        }
        if (existing != null) return;
        float density = a.getResources().getDisplayMetrics().density;
        TextView pill = new TextView(a);
        pill.setTag(SETTINGS_ENTRY_TAG);
        pill.setText("Morphe SHEIN");
        pill.setTextColor(Color.WHITE);
        pill.setTextSize(14);
        pill.setPadding((int) (16 * density), (int) (10 * density),
                (int) (16 * density), (int) (10 * density));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFE91E63);
        bg.setCornerRadius(24 * density);
        pill.setBackground(bg);
        pill.setElevation(8 * density);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.setMargins(0, 0, (int) (16 * density), (int) (96 * density));
        pill.setLayoutParams(lp);
        pill.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showSettings(a);
            }
        });
        frame.addView(pill);
    }

    private static Switch addToggle(Context c, LinearLayout parent, String label,
                                    final String key, boolean def) {
        Switch sw = new Switch(c);
        sw.setText(label);
        sw.setTextSize(16);
        sw.setChecked(pref(key, def));
        int pad = (int) (8 * c.getResources().getDisplayMetrics().density);
        sw.setPadding(pad, pad, pad, pad);
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                setPref(key, checked);
            }
        });
        parent.addView(sw);
        return sw;
    }

    /**
     * Opens the mod settings as its own full screen (SettingsActivity,
     * declared in the manifest by the In-app settings patch). Falls back
     * to the old dialog if the activity cannot be started.
     */
    static void showSettings(final Activity a) {
        try {
            a.startActivity(new android.content.Intent(a, SettingsActivity.class));
            return;
        } catch (Throwable t) {
            Log.w(TAG, "settings activity fail, using dialog", t);
        }
        showSettingsDialog(a);
    }

    private static void showSettingsDialog(final Activity a) {
        try {
            float density = a.getResources().getDisplayMetrics().density;
            LinearLayout layout = new LinearLayout(a);
            layout.setOrientation(LinearLayout.VERTICAL);
            int pad = (int) (16 * density);
            layout.setPadding(pad, pad, pad, pad);

            if ((features & FEATURE_PROMO_POPUPS) != 0) {
                addToggle(a, layout, t("Sin popups promocionales", "Disable promo popups"),
                        "promoPopups", true);
            }
            if ((features & FEATURE_COUPONS) != 0) {
                addToggle(a, layout, t("Cupones automáticos", "Automatic coupons"),
                        "coupons", true);
            }
            if ((features & FEATURE_DAILY_REWARDS) != 0) {
                addToggle(a, layout, t("Recompensas diarias y juegos", "Daily rewards and games"),
                        "dailyRewards", true);
            }
            if ((features & FEATURE_REWARD_WIDGET_POPUPS) != 0) {
                addToggle(a, layout,
                        t("Sin popups de recompensas ni widget", "No reward or widget popups"),
                        "rewardWidgetPopups", true);
            }
            if ((features & FEATURE_CLEANER_HOME) != 0) {
                addToggle(a, layout, t("Inicio más limpio", "Cleaner home screen"),
                        "cleanerHome", true);
            }
            if ((features & FEATURE_CUSTOMIZE) != 0) {
                addToggle(a, layout, t("Perfil a tu gusto", "Profile your way"),
                        "profileCustom", true);
            }
            if ((features & FEATURE_LINK_CLEANUP) != 0) {
                addToggle(a, layout, t("Limpieza de links", "Link cleanup"),
                        "linkCleanup", true);
            }
            addToggle(a, layout, t("Mostrar toast como status", "Show toast as status"),
                    "showToastStatus", false);
            if ((features & FEATURE_PROMO_POPUPS) != 0) {
                addToggle(a, layout, t("Toast: popup promocional omitido",
                        "Toast: promo popup skipped"), TOAST_PROMO_POPUP, false);
            }
            if ((features & FEATURE_COUPONS) != 0) {
                addToggle(a, layout, t("Toast: cupón probado",
                        "Toast: coupon being tried"), TOAST_COUPON_TRYING, false);
                addToggle(a, layout, t("Toast: mejor cupón aplicado",
                        "Toast: best coupon applied"), TOAST_COUPON_BEST, false);
            }
            if ((features & (FEATURE_DAILY_REWARDS | FEATURE_REWARD_WIDGET_POPUPS)) != 0) {
                addToggle(a, layout, t("Toast: recompensa o juego reclamado",
                        "Toast: reward or game claimed"), TOAST_REWARD_CLAIMED, false);
            }
            if ((features & FEATURE_DAILY_REWARDS) != 0) {
                addToggle(a, layout, t("Toast: buscando recompensas al abrir",
                        "Toast: looking for rewards on open"), TOAST_GAMES_SEARCHING, false);
            }
            if ((features & FEATURE_REWARD_WIDGET_POPUPS) != 0) {
                addToggle(a, layout, t("Toast: popup de recompensa o widget oculto",
                        "Toast: reward or widget popup hidden"),
                        TOAST_REWARD_WIDGET_POPUP, false);
            }

            if ((features & FEATURE_COUPONS) != 0) {
                TextView label = new TextView(a);
                label.setText(t("Tus códigos de cupón (opcional, separados por espacios)",
                        "Your coupon codes (optional, space separated)"));
                label.setPadding(0, pad, 0, 0);
                layout.addView(label);
                final EditText codes = new EditText(a);
                codes.setInputType(InputType.TYPE_CLASS_TEXT);
                codes.setText(prefs == null ? "" : prefs.getString("userCodes", ""));
                layout.addView(codes);
                TextView save = new TextView(a);
                save.setText(t("Guardar códigos", "Save codes"));
                save.setTextSize(16);
                save.setPadding(pad, pad, pad, pad);
                save.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (prefs != null) {
                            prefs.edit().putString("userCodes",
                                    codes.getText().toString().trim()).apply();
                        }
                        toast(t("Códigos guardados", "Codes saved"), false);
                    }
                });
                layout.addView(save);

                TextView warning = new TextView(a);
                warning.setText(t(
                        "⚠ Advertencia: probar cupones muy seguido puede hacer que SHEIN limite o marque tu cuenta. Desactivar el enfriamiento o bajarlo es bajo tu responsabilidad.",
                        "⚠ Warning: trying coupons too often can make SHEIN limit or flag your account. Turning the cooldown off or lowering it is at your own risk."));
                warning.setTextColor(0xFF8D5A00);
                warning.setPadding(0, pad, 0, 0);
                layout.addView(warning);
                addToggle(a, layout, t("Usar enfriamiento entre pruebas",
                        "Use cooldown between tries"), "couponCooldownEnabled", true);
                TextView minutesLabel = new TextView(a);
                minutesLabel.setText(t(
                        "Minutos de enfriamiento (0 = sin enfriamiento)",
                        "Cooldown minutes (0 = no cooldown)"));
                layout.addView(minutesLabel);
                final EditText minutes = new EditText(a);
                minutes.setInputType(InputType.TYPE_CLASS_NUMBER);
                minutes.setText(String.valueOf(savedCouponCooldownMinutes()));
                layout.addView(minutes);
                TextView saveCooldown = new TextView(a);
                saveCooldown.setText(t("Guardar enfriamiento", "Save cooldown"));
                saveCooldown.setTextSize(16);
                saveCooldown.setPadding(pad, pad, pad, pad);
                saveCooldown.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        int mins;
                        try {
                            mins = Integer.parseInt(minutes.getText().toString().trim());
                        } catch (Throwable e) {
                            mins = 10;
                        }
                        mins = Math.max(0, Math.min(1440, mins));
                        saveCouponCooldown(mins > 0
                                && pref("couponCooldownEnabled", true), mins);
                        toast(mins > 0 && pref("couponCooldownEnabled", true)
                                ? t("Enfriamiento guardado: " + mins + " min",
                                        "Cooldown saved: " + mins + " min")
                                : t("Enfriamiento desactivado",
                                        "Cooldown turned off"), false);
                    }
                });
                layout.addView(saveCooldown);
            }

            TextView note = new TextView(a);
            note.setText(t("Los cambios se aplican al momento, sin reparchear.",
                    "Changes apply right away, no re-patching needed."));
            note.setPadding(0, pad, 0, 0);
            layout.addView(note);

            ScrollView scroll = new ScrollView(a);
            scroll.addView(layout);
            new AlertDialog.Builder(a)
                    .setTitle("Morphe SHEIN")
                    .setView(scroll)
                    .setPositiveButton(t("Cerrar", "Close"), null)
                    .show();
        } catch (Throwable t) {
            Log.w(TAG, "settings fail", t);
        }
    }



    // ---------- coupons straight at checkout ----------
    // Entering checkout opens the coupon sheet by itself and the
    // tester runs there, so nobody has to open the coupon page by
    // hand. Once per checkout entry, only after the screen has
    // settled, never during the cooldown, never over another
    // sheet or dialog, and only the coupon entry itself is tapped:
    // never pay, buy or confirm controls. If the sheet is already
    // open (opened by hand), the tester just runs as before.

    private static boolean isCheckoutText(String t) {
        return (t.contains("forma de pago") || t.contains("payment method")
                || t.contains("realizar el pedido")
                || t.contains("place order")
                || t.contains("confirmar pedido")
                || t.contains("confirm order")
                || t.contains("resumen del pedido")
                || t.contains("order summary"))
                && (t.contains("envio") || t.contains("shipping")
                || t.contains("pedido") || t.contains("order"));
    }

    /**
     * A real extra window (dialog/sheet) over the checkout, as
     * opposed to the decor of activities underneath it. Activity
     * decors fill the screen; dialogs and sheets do not, and a
     * focused extra root that is not this decor also counts.
     */
    private static boolean extraWindowUp(View decor) {
        try {
            int dw = decor == null ? 0 : decor.getWidth();
            int dh = decor == null ? 0 : decor.getHeight();
            for (View root : allWindowRoots()) {
                if (root == decor || !root.isShown()) continue;
                if (couponSheetHidden
                        && root == couponHiddenRoot.get()) continue;
                int w = root.getWidth();
                int h = root.getHeight();
                if (w <= 0 || h <= 0) continue;
                boolean fillsScreen = dw > 0 && dh > 0
                        && w >= dw * 0.98 && h >= dh * 0.98;
                if (!fillsScreen) return true;
                if (root.hasWindowFocus()
                        && decor != null && !decor.hasWindowFocus()) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void maybeAutoOpenCoupons(Activity a, View decor,
            String decorText, boolean couponSheetOpen) {
        try {
            if (!featureOn(FEATURE_COUPONS, "coupons")) return;
            if (a == null || a instanceof SettingsActivity) return;
            if (!isCheckoutText(decorText)) {
                if (++couponCheckoutMissing >= 2) {
                    couponAutoPending = false;
                    couponManualOpen = false;
                    couponCheckoutActivity = 0;
                    couponCheckoutScans = 0;
                    couponAutoOpenAttempts = 0;
                    couponAutoOpenDone = false;
                    couponAutoOpenLogged = false;
                }
                return;
            }
            couponCheckoutMissing = 0;
            int act = System.identityHashCode(a);
            if (act != couponCheckoutActivity) {
                couponCheckoutActivity = act;
                couponCheckoutScans = 0;
                couponAutoOpenAttempts = 0;
                couponAutoOpenDone = false;
                couponAutoOpenLogged = false;
            }
            couponCheckoutScans++;
            if (couponSheetOpen) {
                couponAutoOpenDone = true;
                return;
            }
            if (couponAutoOpenDone || couponCheckoutScans < 2) return;
            // Another sheet/dialog is up (address, payment, a promo
            // being handled): wait, never stack the coupon sheet
            // over something the user is using. Only real extra
            // windows count: checkout always opens over the main
            // activity, so counting every window root blocked
            // this forever.
            if (extraWindowUp(decor)) {
                if (couponCheckoutScans == 25
                        && !couponAutoOpenLogged) {
                    couponAutoOpenLogged = true;
                    ErrorLog.log("cupones",
                            "hoja de cupones no abierta al entrar "
                                    + "al checkout: otra ventana "
                                    + "encima");
                }
                return;
            }
            SharedPreferences p = prefs;
            if (p != null) {
                long cooldownMs = couponCooldownMinutes() * 60L * 1000L;
                long lastRun = p.getLong("lastCouponRun", 0);
                if (cooldownMs > 0 && lastRun > 0
                        && System.currentTimeMillis() - lastRun
                                < cooldownMs) {
                    couponAutoOpenDone = true;
                    ErrorLog.log("cupones",
                            "en enfriamiento al entrar al checkout, "
                                    + "no se abre la hoja");
                    return;
                }
            }
            // Network route first: with the checkout calculation
            // captured, codes are tried by calling SHEIN's own
            // function and reading its response. No coupon row,
            // no sheet, no screen.
            if (NetworkHook.hasCheckoutApi()) {
                couponAutoOpenDone = true;
                couponAutoPending = true;
                couponManualOpen = false;
                couponSheetHidden = true;
                panelReset(t("Cupones automáticos",
                        "Automatic coupons"));
                showCouponPanel(decor,
                        t("Cupones automáticos",
                                "Automatic coupons"));
                ErrorLog.log("cupones",
                        "cupones por red en el checkout, sin "
                                + "abrir la hoja");
                startCouponTester(decor);
                return;
            }
            // Fallback only when the calculation was never
            // captured (old checkout): the hidden-sheet route.
            View entry = findCouponEntry(decor);
            if (entry == null) {
                if (couponCheckoutScans == 25
                        && !couponAutoOpenLogged) {
                    couponAutoOpenLogged = true;
                    ErrorLog.log("cupones",
                            "hoja de cupones no abierta al entrar "
                                    + "al checkout: fila de cupones "
                                    + "no encontrada");
                }
                return;
            }
            couponAutoOpenAttempts++;
            couponAutoPending = true;
            couponManualOpen = false;
            // Panel first, on the checkout itself, before the
            // sheet exists: it no longer depends on detecting
            // the sheet or on the tester thread starting.
            couponSheetHidden = true;
            panelReset(t("Cupones automáticos",
                    "Automatic coupons"));
            showCouponPanel(decor,
                    t("Cupones automáticos",
                            "Automatic coupons"));
            boolean clicked = clickCouponEntry(decor, entry);
            if (clicked) {
                couponAutoOpenDone = true;
                ErrorLog.log("cupones",
                        "clic en la fila de cupones");
                ErrorLog.log("cupones",
                        "cupones probandose en el checkout, "
                                + "sin mostrar la hoja");
                armCouponEntryManualTouch(entry);
                // Start directly: waiting for the scan to
                // recognise the sheet by exact phrases is
                // what left the panel empty and the tester
                // never started.
                startCouponTesterDirect(decor, entry);
            } else if (couponAutoOpenAttempts >= 3) {
                couponAutoPending = false;
                couponAutoOpenDone = true;
                ErrorLog.log("cupones",
                        "no se pudo abrir la hoja de cupones "
                                + "al entrar al checkout");
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean clickCouponEntry(View decor,
            View entry) {
        boolean clicked = false;
        try {
            clicked = entry != null && entry.performClick();
        } catch (Throwable ignored) {
        }
        if (!clicked && entry != null) {
            clicked = CartCheckout.tapViewCentre(decor, entry);
        }
        return clicked;
    }

    /**
     * Direct start after our own click on the coupon row:
     * wait for the code field itself (controls, not exact
     * sheet phrases), retry the click once with the sheet
     * shown if it never appears, and say why in the panel
     * and the log instead of vanishing silently.
     */
    private static void startCouponTesterDirect(
            final View decor, final View entry) {
        if (couponBatchRunning) {
            ErrorLog.log("cupones",
                    "probador ya en curso, no se duplica");
            return;
        }
        couponBatchRunning = true;
        couponPanelKeepUntil = Long.MAX_VALUE;
        new Thread(new Runnable() {
            public void run() {
                try {
                    View sheet = waitCouponControls(decor, 6000);
                    if (sheet == null) {
                        ErrorLog.log("cupones",
                                "hoja de cupones no detectada: "
                                        + "el campo no aparecio, "
                                        + "se muestra la hoja y se "
                                        + "reintenta el clic");
                        panelMessage(t(
                                "No apareció la hoja de cupones, reintentando…",
                                "The coupon sheet did not appear, retrying…"));
                        unhideCouponSheet();
                        couponAutoPending = true;
                        couponSheetHidden = true;
                        final boolean[] retried = {false};
                        final java.util.concurrent.CountDownLatch latch =
                                new java.util.concurrent.CountDownLatch(1);
                        main.post(new Runnable() {
                            public void run() {
                                try {
                                    View e = findCouponEntry(decor);
                                    retried[0] = clickCouponEntry(
                                            decor,
                                            e != null ? e : entry);
                                } catch (Throwable ignored) {
                                }
                                latch.countDown();
                            }
                        });
                        latch.await(3,
                                java.util.concurrent.TimeUnit.SECONDS);
                        ErrorLog.log("cupones",
                                retried[0]
                                        ? "clic en la fila de cupones reintentado"
                                        : "no se pudo reintentar el clic en la fila de cupones");
                        sheet = waitCouponControls(decor, 6000);
                    }
                    if (sheet == null) {
                        ErrorLog.log("cupones",
                                "hoja de cupones no detectada tras "
                                        + "reintentar: probador no "
                                        + "arrancado");
                        panelTitle(t("Cupones automáticos",
                                "Automatic coupons"));
                        panelMessage(t(
                                "No se pudo abrir la hoja de cupones",
                                "Could not open the coupon sheet"));
                        couponPanelKeepUntil =
                                System.currentTimeMillis() + 10000;
                        couponAutoPending = false;
                        unhideCouponSheet();
                        removeCouponPayShield();
                        return;
                    }
                    ErrorLog.log("cupones",
                            "hoja de cupones detectada, campo listo");
                    runCouponTester(sheet);
                } catch (Throwable t) {
                    Log.w(TAG, "coupon direct fail", t);
                    ErrorLog.log("cupones",
                            "probador detenido: "
                                    + t.getClass().getSimpleName());
                    panelMessage(t(
                            "No se pudo probar los cupones",
                            "Could not try the coupons"));
                } finally {
                    couponBatchRunning = false;
                    couponPanelKeepUntil =
                            System.currentTimeMillis() + 10000;
                    closeHiddenCouponSheet();
                }
            }
        }).start();
    }

    /** Wait for a window holding a code field + Apply. */
    private static View waitCouponControls(View decor,
            long timeoutMs) throws Exception {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            final View[] found = {null};
            final java.util.concurrent.CountDownLatch latch =
                    new java.util.concurrent.CountDownLatch(1);
            main.post(new Runnable() {
                public void run() {
                    try {
                        for (View r : allWindowRoots()) {
                            if (hasCouponControls(r)) {
                                found[0] = r;
                                break;
                            }
                        }
                        if (found[0] != null
                                && found[0] != decor
                                && couponAutoPending
                                && !couponManualOpen) {
                            hideCouponSheet(found[0]);
                        }
                    } catch (Throwable ignored) {
                    }
                    latch.countDown();
                }
            });
            latch.await(3,
                    java.util.concurrent.TimeUnit.SECONDS);
            if (found[0] != null) return found[0];
            Thread.sleep(300);
        }
        return null;
    }

    /** The coupon row/entry on the checkout screen itself. */
    private static View findCouponEntry(View decor) {
        String[] exact = {"cupon", "cupones", "codigo de cupon",
                "cupon de producto", "mis cupones", "coupon",
                "coupons", "coupon code", "my coupons"};
        List<View> all = new ArrayList<>();
        collectViews(decor, all, 0);
        View fallback = null;
        for (View x : all) {
            if (x.getVisibility() != View.VISIBLE || !x.isShown()) {
                continue;
            }
            String t = "";
            if (x instanceof TextView) {
                t = norm(String.valueOf(((TextView) x).getText()));
            }
            if (t.isEmpty()) {
                t = norm(String.valueOf(x.getContentDescription()));
            }
            if (t.isEmpty() || t.length() > 80) continue;
            if (t.contains("aplicar") || t.contains("apply")
                    || t.contains("recomendado")
                    || t.contains("pagar") || t.contains("pay")
                    || t.contains("pedido") || t.contains("order")) {
                continue;
            }
            boolean isExact = false;
            for (String e : exact) if (t.equals(e)) isExact = true;
            boolean mentions = t.contains("cupon")
                    || t.contains("coupon");
            if (!isExact && !mentions) continue;
            View cur = x;
            boolean foundClickable = false;
            for (int i = 0; i < 10 && cur != null; i++) {
                if (cur.isClickable() && cur.isEnabled()) {
                    if (isExact) return cur;
                    if (fallback == null) fallback = cur;
                    foundClickable = true;
                    break;
                }
                cur = cur.getParent() instanceof View
                        ? (View) cur.getParent() : null;
            }
            // No clickable ancestor: the row text itself can
            // still receive the centre tap.
            if (!foundClickable && fallback == null) fallback = x;
        }
        return fallback;
    }

    // ---------- link cleanup ----------
    // Copying/sharing a product puts the title, promo text and a
    // shortened tracking link on the clipboard. With this on, only
    // the general product link stays: no title, no promo text, no
    // shortened link and no tracking parameters. Other copies are
    // never touched, and no URL is ever written to the log.

    private static volatile String lastProductUrl;
    private static volatile long lastProductUrlAt;
    private static volatile long lastProductCaptureAt;
    private static volatile String lastCleanedClip;
    private static volatile boolean linkCleanupRegistered;

    private static final Pattern PRODUCT_URL = Pattern.compile(
            "https?://(?:www\\.)?shein\\.[a-z.]+/[^\\s\"']*?-p-(\\d+)"
                    + "(?:-cat-(\\d+))?\\.html[^\\s\"']*",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ONELINK_URL = Pattern.compile(
            "https?://onelink\\.shein\\.[a-z.]+/[^\\s\"']*",
            Pattern.CASE_INSENSITIVE);

    private static void registerLinkCleanup() {
        if (linkCleanupRegistered || ctx == null) return;
        linkCleanupRegistered = true;
        try {
            ClipboardManager cm = (ClipboardManager)
                    ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return;
            cm.addPrimaryClipChangedListener(
                    new ClipboardManager.OnPrimaryClipChangedListener() {
                        public void onPrimaryClipChanged() {
                            cleanCopiedProductLink();
                        }
                    });
        } catch (Throwable ignored) {
        }
    }

    /** Strip query/fragment from a general product URL. */
    private static String cleanProductUrl(String url) {
        if (url == null) return null;
        Matcher m = PRODUCT_URL.matcher(url);
        if (!m.find()) return null;
        String found = m.group();
        int cut = found.length();
        int q = found.indexOf('?');
        if (q >= 0) cut = Math.min(cut, q);
        int h = found.indexOf('#');
        if (h >= 0) cut = Math.min(cut, h);
        return found.substring(0, cut);
    }

    /**
     * Remember the general link of the product being viewed, from
     * the screen's own intent data, so a later copy can be cleaned
     * even though the shortened link carries no product id. Only
     * on a product screen (add-to-cart / buy-now anchors), never
     * in the cart, checkout or settings.
     */
    private static void captureProductLink(Activity a, String decorText) {
        try {
            if (!featureOn(FEATURE_LINK_CLEANUP, "linkCleanup")) return;
            if (a == null || a instanceof SettingsActivity) return;
            long now = System.currentTimeMillis();
            if (now - lastProductCaptureAt < 2000) return;
            String t = decorText == null ? "" : decorText;
            boolean detail = t.contains("anadir a la cesta")
                    || t.contains("anadir al carrito")
                    || t.contains("agregar al carrito")
                    || t.contains("add to cart")
                    || t.contains("comprar ahora")
                    || t.contains("buy now");
            boolean excluded = t.contains("realizar el pedido")
                    || t.contains("forma de pago")
                    || t.contains("ofertas del carrito")
                    || t.contains("articulos seleccionados");
            if (!detail || excluded) return;
            lastProductCaptureAt = now;
            List<String> texts = new ArrayList<>();
            Intent intent = a.getIntent();
            if (intent != null) {
                if (intent.getData() != null) {
                    texts.add(String.valueOf(intent.getData()));
                }
                collectBundleStrings(intent.getExtras(), texts, 0);
            }
            // SHEIN passes the product model between screens as
            // Parcelable/Map/list objects, not plain strings:
            // walk the activity and its fragments' fields too,
            // bounded, product-id shaped fields only.
            java.util.Set<Object> seen = Collections.newSetFromMap(
                    new java.util.IdentityHashMap<Object, Boolean>());
            collectObjectStrings(a, texts, 0, seen);
            collectFragmentStrings(a, texts, seen);
            String goodsId = null;
            String catId = null;
            for (String text : texts) {
                String url = cleanProductUrl(text);
                if (url != null) {
                    rememberProductUrl(url, now);
                    return;
                }
                Matcher gm = Pattern.compile(
                        "(?:goods_id|goodsId|goods_sn|goodsSn|product_id|productId)"
                                + "[\"'=: ]+(\\d{5,})").matcher(text);
                if (goodsId == null && gm.find()) goodsId = gm.group(1);
                Matcher cm = Pattern.compile(
                        "(?:cat_id|catId|category_id)"
                                + "[\"'=: ]+(\\d{2,})").matcher(text);
                if (catId == null && cm.find()) catId = cm.group(1);
            }
            if (goodsId != null) {
                rememberProductUrl("https://www.shein.com.mx/-p-"
                        + goodsId
                        + (catId != null ? "-cat-" + catId : "")
                        + ".html", now);
            }
        } catch (Throwable ignored) {
        }
    }

    /** Persist the captured general link across process death. */
    private static void rememberProductUrl(String url, long now) {
        lastProductUrl = url;
        lastProductUrlAt = now;
        SharedPreferences p = prefs;
        if (p != null) {
            p.edit().putString("lastProductUrl", url)
                    .putLong("lastProductUrlAt", now).apply();
        }
    }

    private static void collectBundleStrings(Bundle bundle,
            List<String> out, int depth) {
        if (bundle == null || depth > 3 || out.size() > 800) return;
        try {
            java.util.Set<Object> seen = Collections.newSetFromMap(
                    new java.util.IdentityHashMap<Object, Boolean>());
            for (String key : bundle.keySet()) {
                Object value = bundle.get(key);
                if (value instanceof String
                        || value instanceof Number) {
                    out.add(key + "=" + value);
                } else if (value instanceof Bundle) {
                    collectBundleStrings((Bundle) value, out,
                            depth + 1);
                } else if (value != null) {
                    collectObjectStrings(value, out, depth + 1, seen);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean productFieldName(String name) {
        String n = name.toLowerCase(Locale.US);
        return n.contains("goods") || n.contains("product")
                || n.contains("catid") || n.contains("cat_id")
                || n.contains("category") || n.contains("url")
                || n.contains("link") || n.contains("share")
                || n.contains("viewmodel") || n.contains("presenter")
                || n.contains("detail") || n.contains("model");
    }

    /**
     * Bounded walk of an app object (model, Parcelable, Map,
     * list) collecting only product-id shaped fields. No session
     * data: field names must look like product/link fields.
     */
    private static void collectObjectStrings(Object obj,
            List<String> out, int depth,
            java.util.Set<Object> seen) {
        if (obj == null || depth > 6 || out.size() > 800) return;
        if (obj instanceof String || obj instanceof Number) return;
        if (!seen.add(obj)) return;
        try {
            if (obj instanceof Map) {
                for (Map.Entry<?, ?> e
                        : ((Map<?, ?>) obj).entrySet()) {
                    String key = String.valueOf(e.getKey());
                    Object value = e.getValue();
                    if ((value instanceof String
                            || value instanceof Number)
                            && productFieldName(key)) {
                        out.add(key + "=" + value);
                    } else {
                        collectObjectStrings(value, out, depth + 1,
                                seen);
                    }
                }
                return;
            }
            if (obj instanceof Iterable) {
                int n = 0;
                for (Object item : (Iterable<?>) obj) {
                    if (++n > 20) break;
                    collectObjectStrings(item, out, depth + 1, seen);
                }
                return;
            }
            Class<?> cls = obj.getClass();
            if (cls.isArray()) {
                int len = Math.min(
                        java.lang.reflect.Array.getLength(obj), 20);
                for (int i = 0; i < len; i++) {
                    collectObjectStrings(
                            java.lang.reflect.Array.get(obj, i),
                            out, depth + 1, seen);
                }
                return;
            }
            String className = cls.getName();
            if (className.startsWith("java.")
                    || className.startsWith("android.")
                    || className.startsWith("androidx.")) {
                return;
            }
            for (Class<?> c = cls; c != null
                    && !c.getName().startsWith("java.")
                    && !c.getName().startsWith("android.")
                    && !c.getName().startsWith("androidx.");
                    c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(
                            f.getModifiers())) {
                        continue;
                    }
                    boolean wanted = productFieldName(f.getName());
                    if (!wanted && depth >= 3) continue;
                    try {
                        f.setAccessible(true);
                        Object value = f.get(obj);
                        if (value == null) continue;
                        if (value instanceof String
                                || value instanceof Number) {
                            if (wanted) {
                                out.add(f.getName() + "=" + value);
                            }
                        } else if (value instanceof Bundle) {
                            collectBundleStrings((Bundle) value,
                                    out, depth + 1);
                        } else {
                            collectObjectStrings(value, out,
                                    depth + 1, seen);
                        }
                    } catch (Throwable ignored) {
                    }
                    if (out.size() > 800) return;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** Fragments of the product screen: arguments and fields. */
    private static void collectFragmentStrings(Activity a,
            List<String> out, java.util.Set<Object> seen) {
        try {
            Object fm = null;
            try {
                fm = a.getClass()
                        .getMethod("getSupportFragmentManager")
                        .invoke(a);
            } catch (Throwable ignored) {
            }
            if (fm == null) return;
            Object fragments = fm.getClass()
                    .getMethod("getFragments").invoke(fm);
            if (!(fragments instanceof List)) return;
            for (Object fragment : (List<?>) fragments) {
                if (fragment == null) continue;
                try {
                    Object args = fragment.getClass()
                            .getMethod("getArguments")
                            .invoke(fragment);
                    if (args instanceof Bundle) {
                        collectBundleStrings((Bundle) args, out, 0);
                    }
                } catch (Throwable ignored) {
                }
                collectObjectStrings(fragment, out, 1, seen);
                if (out.size() > 800) return;
            }
        } catch (Throwable ignored) {
        }
    }

    /** Slug from the shared title, like SHEIN's own general link. */
    private static String slugFromTitle(String clipText) {
        String first = clipText.split("\\n")[0].trim();
        if (first.length() < 4 || first.contains("http")) return "";
        String slug = Normalizer.normalize(first, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[^A-Za-z0-9]+", "");
        if (slug.length() > 120) slug = slug.substring(0, 120);
        return slug;
    }

    /**
     * Entry point patched into SHEIN's own product-copy method
     * (SUIShareDialog.G8, verified in 15.0.1): the patch owns
     * the copy from the start, so the clipboard history only
     * ever receives the clean link, never the title/promo text
     * first. Returns true when handled (the original method
     * must not run); false leaves SHEIN's copy untouched.
     */
    public static boolean handleShareCopy(Object info, String url,
            String extra) {
        try {
            if (!featureOn(FEATURE_LINK_CLEANUP, "linkCleanup")
                    || ctx == null) return false;
            String title = null;
            String shareUrl = url;
            if (info != null) {
                try {
                    Object t = info.getClass()
                            .getMethod("getTitle").invoke(info);
                    if (t != null) title = String.valueOf(t);
                } catch (Throwable ignored) {
                }
                if (shareUrl == null || shareUrl.trim().isEmpty()) {
                    try {
                        Object u = info.getClass()
                                .getMethod("getShareUrl")
                                .invoke(info);
                        if (u != null) shareUrl = String.valueOf(u);
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (shareUrl == null || shareUrl.trim().isEmpty()) {
                return false;
            }
            // Only product links; any other share stays SHEIN's.
            if (!ONELINK_URL.matcher(shareUrl).find()
                    && cleanProductUrl(shareUrl) == null) {
                return false;
            }
            // Id straight from the share object when it carries
            // one: instant general link, no network wait.
            String known = generalFromShareObject(info);
            return writeCleanProductLink(title, shareUrl.trim(),
                    known);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Safety net patched into SHEIN's generic copy util
     * (PhoneUtil.copyTxtToClipboard, verified in 15.0.1): only
     * a product share text (shortened link buried in promo
     * text) is taken over; every other copy passes untouched.
     */
    public static boolean handleClipboardCopy(Context context,
            String text) {
        try {
            if (!featureOn(FEATURE_LINK_CLEANUP, "linkCleanup")
                    || ctx == null || text == null) return false;
            Matcher om = ONELINK_URL.matcher(text);
            if (!om.find()) return false;
            String link = om.group();
            // A bare link on its own is already clean.
            if (text.trim().equals(link)) return false;
            String title = text.split("\\n")[0].trim();
            return writeCleanProductLink(title, link);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** General link from the share object's own fields, or null. */
    private static String generalFromShareObject(Object info) {
        if (info == null) return null;
        try {
            List<String> texts = new ArrayList<>();
            java.util.Set<Object> seen =
                    Collections.newSetFromMap(
                            new java.util.IdentityHashMap<
                                    Object, Boolean>());
            collectObjectStrings(info, texts, 0, seen);
            String goodsId = null;
            String catId = null;
            for (String text : texts) {
                String url = cleanProductUrl(text);
                if (url != null) return url;
                Matcher gm = Pattern.compile(
                        "(?:goods_id|goodsId|goods_sn|goodsSn"
                                + "|product_id|productId)"
                                + "[\"'=: ]+(\\d{5,})")
                        .matcher(text);
                if (goodsId == null && gm.find()) {
                    goodsId = gm.group(1);
                }
                Matcher cm = Pattern.compile(
                        "(?:cat_id|catId|category_id)"
                                + "[\"'=: ]+(\\d{2,})")
                        .matcher(text);
                if (catId == null && cm.find()) {
                    catId = cm.group(1);
                }
            }
            if (goodsId != null) {
                return "https://www.shein.com.mx/-p-" + goodsId
                        + (catId != null ? "-cat-" + catId : "")
                        + ".html";
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean writeCleanProductLink(String title,
            String link) {
        return writeCleanProductLink(title, link, null);
    }

    /** Write only the clean link, once. */
    private static boolean writeCleanProductLink(String title,
            String link, String knownGeneral) {
        try {
            ClipboardManager cm = (ClipboardManager)
                    ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return false;
            String general = knownGeneral != null
                    ? knownGeneral : cleanProductUrl(link);
            if (general == null) {
                String known = lastProductUrl;
                long knownAt = lastProductUrlAt;
                SharedPreferences p = prefs;
                if (known == null && p != null) {
                    known = p.getString("lastProductUrl", null);
                    knownAt = p.getLong("lastProductUrlAt", 0);
                }
                if (known != null
                        && System.currentTimeMillis() - knownAt
                                < 10 * 60 * 1000L) {
                    general = known;
                }
            }
            if (general != null) {
                if (general.contains("/-p-") && title != null) {
                    String slug = slugFromTitle(title);
                    if (!slug.isEmpty()) {
                        general = general.replace("/-p-",
                                "/" + slug + "-p-");
                    }
                }
                lastCleanedClip = general;
                cm.setPrimaryClip(
                        ClipData.newPlainText("", general));
                ErrorLog.log("privacidad",
                        "enlace general copiado");
                return true;
            }
            // No id captured: hold the single write until the
            // shortened link resolves (short timeout), so the
            // clipboard history gets ONE entry, the general
            // link, never bare-then-general. On timeout only
            // the bare link is written, never the promo text.
            scheduleSingleCleanWrite(link,
                    title == null ? "" : title);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void cleanCopiedProductLink() {
        try {
            if (!featureOn(FEATURE_LINK_CLEANUP, "linkCleanup")
                    || ctx == null) return;
            ClipboardManager cm = (ClipboardManager)
                    ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return;
            CharSequence raw = clip.getItemAt(0).coerceToText(ctx);
            if (raw == null) return;
            String text = raw.toString();
            if (text.equals(lastCleanedClip)) return;
            boolean hasOnelink = ONELINK_URL.matcher(text).find();
            String general = cleanProductUrl(text);
            // Only SHEIN product shares: a shortened link, or a
            // general link buried in extra share text. A plain
            // link on its own and every other copy stay untouched.
            boolean shareText = hasOnelink
                    || (general != null && !text.trim().equals(general));
            if (!shareText) return;
            if (general == null) {
                String known = lastProductUrl;
                long knownAt = lastProductUrlAt;
                SharedPreferences p = prefs;
                if (known == null && p != null) {
                    known = p.getString("lastProductUrl", null);
                    knownAt = p.getLong("lastProductUrlAt", 0);
                }
                if (known != null
                        && System.currentTimeMillis() - knownAt
                                < 10 * 60 * 1000L) {
                    general = known;
                }
            }
            if (general != null && general.contains("/-p-")) {
                String slug = slugFromTitle(text);
                if (!slug.isEmpty() && general.contains("/-p-")) {
                    general = general.replace("/-p-", "/" + slug + "-p-");
                }
            }
            if (general == null && hasOnelink) {
                // No id captured: resolve the shortened link
                // (Kyra approved this) and meanwhile leave only
                // the bare link, never the title/promo text.
                Matcher om = ONELINK_URL.matcher(text);
                String shortLink = om.find() ? om.group() : null;
                if (shortLink != null) {
                    scheduleSingleCleanWrite(shortLink, text);
                    return;
                }
            }
            if (general == null) return;
            lastCleanedClip = general;
            cm.setPrimaryClip(ClipData.newPlainText("", general));
            ErrorLog.log("privacidad",
                    "enlace general copiado");
        } catch (Throwable ignored) {
        }
    }

    /**
     * Resolve first, write once: the clipboard history must
     * receive a single entry. Waits up to ~2.5 s in the
     * background; general link if it resolves, bare link if
     * not, never title or promo text.
     */
    private static void scheduleSingleCleanWrite(
            final String shortLink, final String clipText) {
        new Thread(new Runnable() {
            public void run() {
                String general =
                        resolveOnelinkSync(shortLink);
                if (general != null
                        && general.contains("/-p-")) {
                    String slug = slugFromTitle(clipText);
                    if (!slug.isEmpty()) {
                        general = general.replace("/-p-",
                                "/" + slug + "-p-");
                    }
                }
                int q = shortLink.indexOf('?');
                final String bare = q >= 0
                        ? shortLink.substring(0, q) : shortLink;
                final String toWrite = general != null
                        ? general : bare;
                final boolean resolved = general != null;
                main.post(new Runnable() {
                    public void run() {
                        try {
                            ClipboardManager cm =
                                    (ClipboardManager) ctx
                                    .getSystemService(Context
                                    .CLIPBOARD_SERVICE);
                            if (cm == null) return;
                            lastCleanedClip = toWrite;
                            cm.setPrimaryClip(ClipData
                                    .newPlainText("", toWrite));
                            ErrorLog.log("privacidad", resolved
                                    ? "enlace general resuelto"
                                    : "solo enlace, sin "
                                            + "publicidad");
                        } catch (Throwable ignored) {
                        }
                    }
                });
            }
        }).start();
    }

    /**
     * Follow the shortened link (no cookies, no session, only
     * the link the user just copied) until the general
     * product URL, within a short deadline.
     */
    private static String resolveOnelinkSync(String shortLink) {
        String current = shortLink;
        long deadline = System.currentTimeMillis() + 2500;
        try {
            for (int hop = 0; hop < 8; hop++) {
                if (System.currentTimeMillis() > deadline) {
                    return null;
                }
                java.net.HttpURLConnection conn =
                        (java.net.HttpURLConnection)
                                new java.net.URL(current)
                                        .openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(1200);
                conn.setReadTimeout(1200);
                conn.setRequestProperty("User-Agent",
                        "Mozilla/5.0 (Linux; Android) "
                                + "AppleWebKit/537.36");
                int code = conn.getResponseCode();
                String location =
                        conn.getHeaderField("Location");
                // The onelink answer is a 200 HTML page with
                // a script, not an HTTP redirect: the product
                // id lives in the body (goods_id in the
                // deeplink, shareId and catId in the appjump
                // page). Read it.
                String body = readBodyCapped(conn);
                conn.disconnect();
                String general = generalFromText(current);
                if (general == null && body != null) {
                    general = generalFromText(body);
                }
                if (general != null) return general;
                if (location == null || location.isEmpty()) {
                    String jump = firstMatch(body,
                            "https://api-shein\\.shein\\.com"
                                    + "/h5/sharejump/appjump"
                                    + "[^\"'<> ]*");
                    if (jump == null) return null;
                    location = jump.replace("&amp;", "&");
                }
                current = new java.net.URL(
                        new java.net.URL(current), location)
                        .toString();
                if (code < 300 || code >= 400
                        && location == null) {
                    return null;
                }
            }
        } catch (Throwable ignored) {
            // Bare link will be written: no title, no promo.
        }
        return null;
    }

    private static String readBodyCapped(
            java.net.HttpURLConnection conn) {
        try {
            java.io.InputStream in = conn.getInputStream();
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0
                    && out.size() < 512 * 1024) {
                out.write(buf, 0, Math.min(n,
                        512 * 1024 - out.size()));
            }
            in.close();
            return out.toString("UTF-8");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String firstMatch(String text, String regex) {
        if (text == null) return null;
        Matcher m = Pattern.compile(regex).matcher(text);
        return m.find() ? m.group() : null;
    }

    /** General product URL from a URL or page body, or null. */
    private static String generalFromText(String text) {
        if (text == null) return null;
        String decoded = text.replace("%22", "\"")
                .replace("%3A", ":").replace("\\u0026", "&");
        String url = firstMatch(decoded,
                "https://www\\.shein\\.com\\.mx/[^\"'<> ]*"
                        + "-p-\\d+(?:-cat-\\d+)?\\.html");
        if (url != null) return url;
        String id = null;
        for (String key : new String[]{"goods_id", "goodsId",
                "goods_sn", "goodsSn", "shareId"}) {
            Matcher m = Pattern.compile(
                    key + "\"?\\s*[:=]\\s*\"?(\\d{5,})")
                    .matcher(decoded);
            if (m.find()) {
                id = m.group(1);
                break;
            }
        }
        if (id == null) return null;
        String cat = null;
        Matcher cm = Pattern.compile(
                "(?:cat_id|catId)\"?\\s*[:=]\\s*\"?(\\d+)")
                .matcher(decoded);
        if (cm.find()) cat = cm.group(1);
        return "https://www.shein.com.mx/-p-" + id
                + (cat == null ? "" : "-cat-" + cat) + ".html";
    }

    // ---------- automatic coupons ----------

    // Amounts look like "$MXN126.28" / "$ MXN 1,234.56" / "$126.28".
    private static final String MONEY =
            "\\$\\s?(?:mxn\\s?)?([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]{1,2})?|[0-9]+(?:\\.[0-9]{1,2})?)";

    static double moneyAfter(String text, String... keys) {
        double best = 0;
        for (String k : keys) {
            Matcher m = Pattern.compile(k + "[^$]{0,30}" + MONEY).matcher(text);
            while (m.find()) {
                try {
                    double v = Double.parseDouble(m.group(1).replace(",", ""));
                    if (v > best) best = v;
                } catch (Throwable ignored) {
                }
            }
        }
        return best;
    }

    static double savingAmount(String text) {
        return moneyAfter(text, "ahorraste", "guardar", "ahorra", "ahorro");
    }

    static EditText findCouponField(View root, String text) {
        List<View> all = new ArrayList<>();
        collectViews(root, all, 0);
        EditText anyVisible = null;
        for (View x : all) {
            if (!(x instanceof EditText) || x.getVisibility() != View.VISIBLE) continue;
            EditText e = (EditText) x;
            if (anyVisible == null) anyVisible = e;
            String hint = norm(String.valueOf(e.getHint()));
            if (hint.contains("cupon") || hint.contains("coupon") || hint.contains("codigo")) return e;
        }
        if (anyVisible != null && (text.contains("mis cupones")
                || text.contains("recomendado para ti") || text.contains("cupon de producto"))) {
            return anyVisible;
        }
        return null;
    }

    static View findApplyButton(View root) {
        List<View> all = new ArrayList<>();
        collectViews(root, all, 0);
        View fallback = null;
        for (View x : all) {
            if (x.getVisibility() != View.VISIBLE) continue;
            String t = "";
            if (x instanceof TextView) t = norm(String.valueOf(((TextView) x).getText()));
            if (t.isEmpty()) t = norm(String.valueOf(x.getContentDescription()));
            if (t.equals("aplicar") || t.equals("apply")) {
                if (x.isClickable()) return x;
                if (fallback == null) fallback = x;
            }
        }
        if (fallback != null) {
            View cur = fallback;
            for (int i = 0; i < 5 && cur != null; i++) {
                if (cur.isClickable()) return cur;
                cur = cur.getParent() instanceof View ? (View) cur.getParent() : null;
            }
            return fallback;
        }
        return null;
    }

    /**
     * Code field + Apply button in this window, with no
     * exact-phrase requirement: the tester drives controls,
     * and phrase matching is what stopped it starting.
     */
    static boolean hasCouponControls(View root) {
        if (root == null) return false;
        if (findApplyButton(root) == null) return false;
        String text = viewText(root);
        if (findCouponField(root, text) != null) return true;
        List<View> all = new ArrayList<>();
        collectViews(root, all, 0);
        for (View x : all) {
            if (x instanceof EditText
                    && x.getVisibility() == View.VISIBLE
                    && x.isShown()) {
                return true;
            }
        }
        return false;
    }

    static boolean isCouponSheet(View root, String text) {
        if (findCouponField(root, text) == null || findApplyButton(root) == null) return false;
        return text.contains("mis cupones") || text.contains("aplicar cupon")
                || text.contains("recomendado para ti") || text.contains("cupon de producto")
                || text.contains("otros cupones") || text.contains("my coupons")
                || text.contains("apply coupon");
    }


    /** Hide the coupon sheet we opened: invisible, no dim, no
     *  touches, so the checkout stays usable while the tester
     *  drives the sheet's own field and Apply button. */
    private static void hideCouponSheet(View root) {
        try {
            couponHiddenRoot = new WeakReference<>(root);
            couponSheetHidden = true;
            root.setAlpha(0f);
            android.view.ViewGroup.LayoutParams lp =
                    root.getLayoutParams();
            if (lp instanceof android.view.WindowManager.LayoutParams) {
                android.view.WindowManager.LayoutParams wlp =
                        (android.view.WindowManager.LayoutParams) lp;
                wlp.flags |= android.view.WindowManager.LayoutParams
                        .FLAG_NOT_TOUCHABLE
                        | android.view.WindowManager.LayoutParams
                        .FLAG_NOT_FOCUSABLE;
                wlp.dimAmount = 0f;
                android.view.WindowManager wm =
                        (android.view.WindowManager) root.getContext()
                                .getSystemService(
                                        Context.WINDOW_SERVICE);
                if (wm != null) wm.updateViewLayout(root, wlp);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void unhideCouponSheet() {
        try {
            View root = couponHiddenRoot.get();
            couponSheetHidden = false;
            couponAutoPending = false;
            if (root == null) return;
            root.setAlpha(1f);
            android.view.ViewGroup.LayoutParams lp =
                    root.getLayoutParams();
            if (lp instanceof android.view.WindowManager.LayoutParams) {
                android.view.WindowManager.LayoutParams wlp =
                        (android.view.WindowManager.LayoutParams) lp;
                wlp.flags &= ~android.view.WindowManager.LayoutParams
                        .FLAG_NOT_TOUCHABLE;
                wlp.flags &= ~android.view.WindowManager.LayoutParams
                        .FLAG_NOT_FOCUSABLE;
                android.view.WindowManager wm =
                        (android.view.WindowManager) root.getContext()
                                .getSystemService(
                                        Context.WINDOW_SERVICE);
                if (wm != null) wm.updateViewLayout(root, wlp);
            }
        } catch (Throwable ignored) {
        }
    }

    /** If the user taps the coupon row herself during the run,
     *  show the sheet again and hand it back to her. */
    private static void armCouponEntryManualTouch(final View entry) {
        try {
            entry.postDelayed(new Runnable() {
                public void run() {
                    try {
                        entry.setOnTouchListener(
                                new View.OnTouchListener() {
                                    public boolean onTouch(View v,
                                            android.view.MotionEvent e) {
                                        if (e.getAction()
                                                == android.view.MotionEvent
                                                .ACTION_UP
                                                && couponSheetHidden) {
                                            couponManualOpen = true;
                                            unhideCouponSheet();
                                            removeCouponPayShield();
                                            ErrorLog.log("cupones",
                                                    "hoja de cupones "
                                                            + "mostrada a "
                                                            + "peticion del "
                                                            + "usuario");
                                        }
                                        return false;
                                    }
                                });
                    } catch (Throwable ignored) {
                    }
                }
            }, 1200);
        } catch (Throwable ignored) {
        }
    }

    /** Close the hidden sheet when the run ends; if it cannot
     *  be closed, unhide it instead of leaving an invisible
     *  modal over the checkout. */
    private static void closeHiddenCouponSheet() {
        main.post(new Runnable() {
            public void run() {
                try {
                    if (!couponSheetHidden) return;
                    View root = couponHiddenRoot.get();
                    removeCouponPayShield();
                    if (root == null || !root.isAttachedToWindow()) {
                        couponSheetHidden = false;
                        couponAutoPending = false;
                        return;
                    }
                    boolean closed = clickExact(root, "cerrar")
                            || clickExact(root, "close")
                            || clickExact(root, "\u00d7")
                            || clickExact(root, "\u2715")
                            || clickExact(root, "x");
                    if (!closed) {
                        long now = android.os.SystemClock
                                .uptimeMillis();
                        android.view.KeyEvent down =
                                new android.view.KeyEvent(now, now,
                                        android.view.KeyEvent.ACTION_DOWN,
                                        android.view.KeyEvent.KEYCODE_BACK,
                                        0);
                        android.view.KeyEvent up =
                                new android.view.KeyEvent(now, now,
                                        android.view.KeyEvent.ACTION_UP,
                                        android.view.KeyEvent.KEYCODE_BACK,
                                        0);
                        closed = root.dispatchKeyEvent(down);
                        root.dispatchKeyEvent(up);
                    }
                    final View sheet = root;
                    main.postDelayed(new Runnable() {
                        public void run() {
                            if (sheet.isAttachedToWindow()
                                    && isCouponSheet(sheet,
                                            viewText(sheet))) {
                                // Still there: give it back
                                // visible rather than trapping
                                // the checkout.
                                unhideCouponSheet();
                                ErrorLog.log("cupones",
                                        "hoja de cupones no se "
                                                + "pudo cerrar, se "
                                                + "muestra");
                            } else {
                                couponSheetHidden = false;
                                couponAutoPending = false;
                            }
                        }
                    }, 700);
                } catch (Throwable ignored) {
                    unhideCouponSheet();
                }
            }
        });
    }

    /** Transparent shield over the pay button while codes are
     *  being tried, so an order is never placed mid-batch with
     *  an intermediate coupon applied. */
    private static void ensureCouponPayShield(View decor) {
        try {
            if (!(decor instanceof ViewGroup)) return;
            ViewGroup parent = (ViewGroup) decor;
            if (parent.findViewWithTag(COUPON_SHIELD_TAG) != null) {
                return;
            }
            View pay = null;
            List<View> all = new ArrayList<>();
            collectViews(decor, all, 0);
            for (View x : all) {
                if (!x.isShown() || !(x instanceof TextView)) continue;
                String t = norm(String.valueOf(
                        ((TextView) x).getText()));
                if (t.contains("realizar el pedido")
                        || t.contains("place order")
                        || t.contains("confirmar pedido")) {
                    View cur = x;
                    for (int i = 0; i < 6 && cur != null; i++) {
                        if (cur.isClickable()
                                && cur.getWidth()
                                        > decor.getWidth() * 0.3f) {
                            pay = cur;
                            break;
                        }
                        cur = cur.getParent() instanceof View
                                ? (View) cur.getParent() : null;
                    }
                    if (pay == null) pay = x;
                    break;
                }
            }
            if (pay == null) return;
            int[] loc = new int[2];
            int[] dloc = new int[2];
            pay.getLocationOnScreen(loc);
            decor.getLocationOnScreen(dloc);
            View shield = new View(decor.getContext());
            shield.setTag(COUPON_SHIELD_TAG);
            shield.setClickable(true);
            shield.setFocusable(false);
            FrameLayout.LayoutParams lp =
                    new FrameLayout.LayoutParams(
                            pay.getWidth(), pay.getHeight());
            lp.leftMargin = loc[0] - dloc[0];
            lp.topMargin = loc[1] - dloc[1];
            shield.setLayoutParams(lp);
            shield.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    toast(t("Probando cupones, espera para pagar",
                            "Trying coupons, wait to pay"),
                            true, TOAST_COUPON_TRYING);
                }
            });
            parent.addView(shield);
            shield.bringToFront();
            couponPayShield = shield;
        } catch (Throwable ignored) {
        }
    }

    private static void removeCouponPayShield() {
        try {
            View shield = couponPayShield;
            couponPayShield = null;
            if (shield != null
                    && shield.getParent() instanceof ViewGroup) {
                ((ViewGroup) shield.getParent())
                        .removeView(shield);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void onCouponSheetFound(View root) {
        if (couponBatchRunning) return;
        synchronized (handledSheets) {
            Long at = handledSheets.get(root);
            long now = System.currentTimeMillis();
            if (runningSheets.contains(root)) return;
            if (at != null && now - at < 60000
                    && !couponAutoPending) return;
            handledSheets.put(root, now);
        }
        toast(t("Hoja de cupones detectada", "Coupon sheet detected"), false, TOAST_COUPON_TRYING);
        startCouponTester(root);
    }

    static boolean sheetAlive(View root) {
        if (root != null && root.isAttachedToWindow()
                && hasCouponControls(root)) {
            return true;
        }
        for (View r : allWindowRoots()) {
            if (hasCouponControls(r)) return true;
        }
        String t = screenText();
        return t.contains("mis cupones") || t.contains("aplicar cupon")
                || t.contains("my coupons") || t.contains("apply coupon");
    }

    static boolean clickCardWithText(View v, String needle, int depth) {
        if (v == null || depth > 14) return false;
        if (v instanceof TextView && String.valueOf(((TextView) v).getText()).contains(needle)) {
            View cur = v;
            for (int i = 0; i < 6 && cur != null; i++) {
                if (cur.isClickable()) {
                    cur.performClick();
                    return true;
                }
                cur = cur.getParent() instanceof View ? (View) cur.getParent() : null;
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (clickCardWithText(g.getChildAt(i), needle, depth + 1)) return true;
            }
        }
        return false;
    }

    /** Fill the field and tap Apply on the main thread. */
    static boolean applyCode(final View root, final String code) {
        final boolean[] ok = {false};
        final CountDownLatch latch = new CountDownLatch(1);
        main.post(new Runnable() {
            public void run() {
                try {
                    // The sheet may live in its own window; re-find it there.
                    View sheet = root;
                    for (View r : allWindowRoots()) {
                        if (hasCouponControls(r)) {
                            sheet = r;
                            break;
                        }
                    }
                    String text = viewText(sheet);
                    EditText field = findCouponField(sheet, text);
                    if (field == null) {
                        List<View> all = new ArrayList<>();
                        collectViews(sheet, all, 0);
                        for (View x : all) {
                            if (x instanceof EditText
                                    && x.getVisibility()
                                            == View.VISIBLE
                                    && x.isShown()) {
                                field = (EditText) x;
                                break;
                            }
                        }
                    }
                    View apply = findApplyButton(sheet);
                    if (field != null && apply != null) {
                        field.setText(code);
                        ok[0] = apply.performClick();
                        if (!ok[0]) {
                            long now = SystemClock.uptimeMillis();
                            apply.dispatchTouchEvent(MotionEvent.obtain(now, now,
                                    MotionEvent.ACTION_DOWN, 10, 10, 0));
                            apply.dispatchTouchEvent(MotionEvent.obtain(now, now,
                                    MotionEvent.ACTION_UP, 10, 10, 0));
                            ok[0] = true;
                        }
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "applyCode fail", t);
                }
                latch.countDown();
            }
        });
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (Throwable ignored) {
        }
        return ok[0];
    }

    // ---------- live coupon panel inside the coupon sheet ----------

    static final int COUPON_PANEL_TAG = 7712403;
    private static volatile View couponPanel;
    private static volatile long couponPanelKeepUntil;
    private static int couponPanelMissingScans;
    private static volatile LinearLayout couponPanelRows;
    private static volatile TextView couponPanelTitle;
    private static final List<String> panelCodes = new ArrayList<>();
    private static final List<String> panelStatus = new ArrayList<>();
    private static final List<Integer> panelColors = new ArrayList<>();
    // Panel state lives outside the views: recreating or
    // re-finding the panel never loses codes, states or title.
    private static volatile String panelTitleText;

    /**
     * Small card pinned to the bottom of the "Mis cupones" sheet showing
     * each code and its live state, so the user can see the testing happen
     * instead of staring at an empty sheet. It never covers the code field
     * or the Apply button, does not take touches, and disappears with the
     * sheet (the scan loop removes it once no coupon sheet is open).
     */
    private static void showCouponPanel(final View root, final String title) {
        main.post(new Runnable() {
            public void run() {
                try {
                    View sheet = root;
                    for (View r : allWindowRoots()) {
                        if (isCouponSheet(r, viewText(r))) {
                            sheet = r;
                            break;
                        }
                    }
                    if (!(sheet instanceof ViewGroup)) return;
                    // Hidden-sheet mode: the panel lives on the
                    // checkout itself, above the pay bar, with a
                    // shield over the pay button. Manual mode:
                    // inside the sheet's own container, climbed
                    // from the coupon field.
                    boolean onCheckout = couponSheetHidden
                            && !couponManualOpen;
                    Activity act = current.get();
                    View decor = act != null && act.getWindow() != null
                            ? act.getWindow().getDecorView() : null;
                    if (onCheckout && decor instanceof ViewGroup) {
                        ViewGroup parent = (ViewGroup) decor;
                        View existing = parent.findViewWithTag(
                                COUPON_PANEL_TAG);
                        if (existing != null) {
                            bindExistingPanel(existing, title);
                            existing.bringToFront();
                            ensureCouponPayShield(decor);
                            return;
                        }
                        removeCouponPanel();
                        float density = parent.getResources()
                                .getDisplayMetrics().density;
                        LinearLayout panel = buildCouponPanel(
                                parent, title, density, true);
                        int bottom = (int) (16 * density);
                        View pay = findPayButton(decor);
                        if (pay != null) {
                            int[] loc = new int[2];
                            int[] dloc = new int[2];
                            pay.getLocationOnScreen(loc);
                            decor.getLocationOnScreen(dloc);
                            int payTop = loc[1] - dloc[1];
                            if (payTop > 0
                                    && payTop < decor.getHeight()) {
                                bottom = decor.getHeight() - payTop
                                        + (int) (12 * density);
                            }
                        }
                        FrameLayout.LayoutParams lp =
                                new FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams
                                                .MATCH_PARENT,
                                        ViewGroup.LayoutParams
                                                .WRAP_CONTENT);
                        lp.gravity = Gravity.BOTTOM;
                        int m = (int) (16 * density);
                        lp.setMargins(m, 0, m, bottom);
                        panel.setLayoutParams(lp);
                        parent.addView(panel);
                        panel.bringToFront();
                        couponPanel = panel;
                        ErrorLog.log("cupones",
                                "panel de cupones mostrado en el "
                                        + "checkout");
                        ensureCouponPayShield(decor);
                        return;
                    }
                    ViewGroup parent = (ViewGroup) sheet;
                    EditText field = findCouponField(sheet,
                            viewText(sheet));
                    if (field != null) {
                        View cur = field;
                        while (cur != null && cur != sheet) {
                            if (cur instanceof ViewGroup
                                    && cur.getWidth()
                                            >= sheet.getWidth() * 0.8f
                                    && cur.getHeight()
                                            >= sheet.getHeight() * 0.2f
                                    && cur.getHeight()
                                            < sheet.getHeight() * 0.95f) {
                                parent = (ViewGroup) cur;
                            }
                            cur = cur.getParent() instanceof View
                                    ? (View) cur.getParent() : null;
                        }
                    }
                    View existing = parent.findViewWithTag(COUPON_PANEL_TAG);
                    if (existing != null) {
                        bindExistingPanel(existing, title);
                        existing.bringToFront();
                        return;
                    }
                    removeCouponPanel();
                    float density = parent.getResources().getDisplayMetrics().density;
                    LinearLayout panel = new LinearLayout(parent.getContext());
                    panel.setTag(COUPON_PANEL_TAG);
                    panel.setOrientation(LinearLayout.VERTICAL);
                    panel.setClickable(false);
                    panel.setFocusable(false);
                    int padH = (int) (14 * density);
                    int padV = (int) (10 * density);
                    panel.setPadding(padH, padV, padH, padV);
                    GradientDrawable bg = new GradientDrawable();
                    bg.setColor(Color.WHITE);
                    bg.setCornerRadius(16 * density);
                    bg.setStroke((int) Math.max(1, density), 0xFFF3C6D8);
                    panel.setBackground(bg);
                    panel.setElevation(24 * density);

                    TextView titleView = new TextView(parent.getContext());
                    titleView.setText(title);
                    titleView.setTextSize(14);
                    titleView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                    titleView.setTextColor(0xFF222222);
                    panel.addView(titleView);

                    LinearLayout rows = new LinearLayout(parent.getContext());
                    rows.setOrientation(LinearLayout.VERTICAL);
                    rows.setPadding(0, (int) (6 * density), 0, 0);
                    panel.addView(rows);

                    if (parent instanceof FrameLayout) {
                        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                        lp.gravity = Gravity.BOTTOM;
                        int m = (int) (16 * density);
                        lp.setMargins(m, 0, m, (int) (28 * density));
                        panel.setLayoutParams(lp);
                    }
                    if (parent instanceof FrameLayout) {
                        parent.addView(panel);
                    } else {
                        // Linear sheet: insert near the top so it
                        // is visible instead of below the fold.
                        parent.addView(panel,
                                Math.min(1, parent.getChildCount()));
                    }
                    panel.bringToFront();
                    couponPanel = panel;
                    ErrorLog.log("cupones",
                            "panel de cupones mostrado");
                    couponPanelRows = rows;
                    couponPanelTitle = titleView;
                    rebuildCouponPanelRows();
                } catch (Throwable t) {
                    Log.w(TAG, "coupon panel fail", t);
                }
            }
        });
    }


    private static View findPayButton(View decor) {
        List<View> all = new ArrayList<>();
        collectViews(decor, all, 0);
        for (View x : all) {
            if (!x.isShown() || !(x instanceof TextView)) continue;
            String t = norm(String.valueOf(
                    ((TextView) x).getText()));
            if (t.contains("realizar el pedido")
                    || t.contains("place order")
                    || t.contains("confirmar pedido")) {
                View cur = x;
                for (int i = 0; i < 6 && cur != null; i++) {
                    if (cur.isClickable()
                            && cur.getWidth()
                                    > decor.getWidth() * 0.3f) {
                        return cur;
                    }
                    cur = cur.getParent() instanceof View
                            ? (View) cur.getParent() : null;
                }
                return x;
            }
        }
        return null;
    }

    /** SHEIN-styled coupon card used on the checkout. */
    private static LinearLayout buildCouponPanel(ViewGroup parent,
            String title, float density, boolean waitLine) {
        LinearLayout panel = new LinearLayout(parent.getContext());
        panel.setTag(COUPON_PANEL_TAG);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(false);
        panel.setFocusable(false);
        int padH = (int) (14 * density);
        int padV = (int) (10 * density);
        panel.setPadding(padH, padV, padH, padV);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(16 * density);
        bg.setStroke((int) Math.max(1, density), 0xFFF3C6D8);
        panel.setBackground(bg);
        panel.setElevation(24 * density);
        TextView titleView = new TextView(parent.getContext());
        titleView.setText(panelTitleText != null
                ? panelTitleText : title);
        titleView.setTextSize(14);
        titleView.setTypeface(
                android.graphics.Typeface.DEFAULT_BOLD);
        titleView.setTextColor(0xFF222222);
        panel.addView(titleView);
        if (waitLine) {
            TextView wait = new TextView(parent.getContext());
            wait.setText(t("Probando cupones, espera para pagar",
                    "Trying coupons, wait to pay"));
            wait.setTextSize(12);
            wait.setTextColor(0xFF888888);
            panel.addView(wait);
        }
        LinearLayout rows = new LinearLayout(parent.getContext());
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(0, (int) (6 * density), 0, 0);
        panel.addView(rows);
        couponPanelRows = rows;
        couponPanelTitle = titleView;
        rebuildCouponPanelRows();
        return panel;
    }

    /** Clear panel state for a new run. */
    private static void panelReset(String title) {
        synchronized (panelCodes) {
            panelCodes.clear();
            panelStatus.clear();
            panelColors.clear();
        }
        panelTitleText = title;
        main.post(new Runnable() {
            public void run() {
                if (couponPanelTitle != null) {
                    couponPanelTitle.setText(panelTitleText);
                }
                rebuildCouponPanelRows();
            }
        });
    }

    /** Re-attach state refs to a panel found in the hierarchy. */
    private static void bindExistingPanel(View existing,
            String title) {
        couponPanel = existing;
        if (existing instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) existing;
            for (int i = 0; i < g.getChildCount(); i++) {
                View child = g.getChildAt(i);
                if (child instanceof LinearLayout) {
                    couponPanelRows = (LinearLayout) child;
                } else if (child instanceof TextView
                        && couponPanelTitle == null) {
                    couponPanelTitle = (TextView) child;
                }
            }
            // Title is the first text child; rows the last
            // linear child. Rebind both unconditionally so a
            // recreated panel never keeps stale refs.
            for (int i = 0; i < g.getChildCount(); i++) {
                View child = g.getChildAt(i);
                if (child instanceof TextView) {
                    couponPanelTitle = (TextView) child;
                    break;
                }
            }
        }
        if (panelTitleText == null) panelTitleText = title;
        if (couponPanelTitle != null) {
            couponPanelTitle.setText(panelTitleText);
        }
        rebuildCouponPanelRows();
    }

    private static void rebuildCouponPanelRows() {
        LinearLayout rows = couponPanelRows;
        if (rows == null) return;
        rows.removeAllViews();
        float density = rows.getResources().getDisplayMetrics().density;
        synchronized (panelCodes) {
            for (int i = 0; i < panelCodes.size(); i++) {
                LinearLayout row = new LinearLayout(rows.getContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, (int) (3 * density), 0, (int) (3 * density));
                TextView code = new TextView(rows.getContext());
                code.setText(panelCodes.get(i));
                code.setTextSize(13);
                code.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                code.setTextColor(0xFF222222);
                row.addView(code, new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView status = new TextView(rows.getContext());
                status.setText(panelStatus.get(i));
                status.setTextSize(13);
                status.setTextColor(panelColors.get(i));
                status.setGravity(Gravity.END);
                row.addView(status);
                rows.addView(row);
            }
        }
    }

    private static void panelSetCodes(final List<String> codes) {
        synchronized (panelCodes) {
            panelCodes.clear();
            panelStatus.clear();
            panelColors.clear();
            for (String code : codes) {
                panelCodes.add(code);
                panelStatus.add(t("En espera", "Waiting"));
                panelColors.add(0xFF999999);
            }
        }
        main.post(new Runnable() {
            public void run() {
                rebuildCouponPanelRows();
            }
        });
    }

    private static void panelUpdate(final int index, final String status, final int color) {
        synchronized (panelCodes) {
            if (index < 0 || index >= panelCodes.size()) return;
            panelStatus.set(index, status);
            panelColors.set(index, color);
        }
        main.post(new Runnable() {
            public void run() {
                rebuildCouponPanelRows();
            }
        });
    }

    private static void panelTitle(final String title) {
        panelTitleText = title;
        main.post(new Runnable() {
            public void run() {
                if (couponPanelTitle != null) {
                    couponPanelTitle.setText(panelTitleText);
                }
            }
        });
    }

    /** One explanatory line instead of the code list (searching, cooldown…). */
    private static void panelMessage(final String message) {
        synchronized (panelCodes) {
            panelCodes.clear();
            panelStatus.clear();
            panelColors.clear();
            panelCodes.add(message);
            panelStatus.add("");
            panelColors.add(0xFF888888);
        }
        main.post(new Runnable() {
            public void run() {
                rebuildCouponPanelRows();
            }
        });
    }

    private static void removeCouponPanel() {
        View panel = couponPanel;
        couponPanel = null;
        couponPanelRows = null;
        couponPanelTitle = null;
        if (panel != null && panel.getParent() instanceof ViewGroup) {
            ((ViewGroup) panel.getParent()).removeView(panel);
        }
        removeCouponPayShield();
    }

    private static void startCouponTester(final View root) {
        if (couponBatchRunning) return;
        if (!runningSheets.add(root)) return;
        couponBatchRunning = true;
        couponPanelKeepUntil = Long.MAX_VALUE;
        new Thread(new Runnable() {
            public void run() {
                try {
                    runCouponTester(root);
                } catch (Throwable t) {
                    Log.w(TAG, "coupon tester fail", t);
                    ErrorLog.log("cupones",
                            "probador detenido: "
                                    + t.getClass().getSimpleName());
                } finally {
                    runningSheets.remove(root);
                    couponBatchRunning = false;
                    couponPanelKeepUntil =
                            System.currentTimeMillis() + 10000;
                    closeHiddenCouponSheet();
                }
            }
        }).start();
    }

    private static void runCouponTester(View root) throws Exception {
        SharedPreferences p = prefs;
        if (p == null) {
            ErrorLog.log("cupones",
                    "probador no arrancado: sin ajustes");
            return;
        }
        ErrorLog.log("cupones", "probador arrancado");
        long now = System.currentTimeMillis();
        showCouponPanel(root, t("Cupones automáticos", "Automatic coupons"));
        panelMessage(t("Preparando…", "Getting ready…"));
        long lastRun = p.getLong("lastCouponRun", 0);
        long cooldownMs = couponCooldownMinutes() * 60L * 1000L;
        if (cooldownMs > 0 && lastRun > 0 && now - lastRun < cooldownMs) {
            long mins = Math.max(1, (cooldownMs - (now - lastRun) + 59999) / 60000);
            ErrorLog.log("cupones",
                    "resultado de la tanda: en enfriamiento");
            panelMessage(t("En enfriamiento: faltan ~" + mins + " min para volver a probar",
                    "Cooling down: ~" + mins + " min before trying again"));
            toast(t("Cupones en enfriamiento: faltan ~" + mins + " min",
                    "Coupons cooling down: ~" + mins + " min left"), false, TOAST_COUPON_TRYING);
            return;
        }

        // Codes refreshed at most every 6 hours.
        String extracted = p.getString("extractedCodes", "");
        long lastFetch = p.getLong("lastCouponFetch", 0);
        if (lastFetch == 0 || now - lastFetch > 6 * 60 * 60 * 1000) {
            panelMessage(t("Buscando cupones…",
                    "Looking for coupons…"));
            toast(t("Buscando cupones…",
                    "Looking for coupons…"), false, TOAST_COUPON_TRYING);
            try {
                CouponFetcher.Result r = CouponFetcher.fetchAll();
                StringBuilder sb = new StringBuilder();
                for (Map.Entry<String, String> e : r.codes.entrySet()) {
                    sb.append(e.getKey()).append('|').append(e.getValue()).append('\n');
                }
                p.edit().putLong("lastCouponFetch", now)
                        .putString("extractedCodes", sb.toString()).apply();
                if (!r.codes.isEmpty()) extracted = sb.toString();
                toast(t("Cupones encontrados: " + r.codes.size(),
                        "Coupons found: " + r.codes.size()), false, TOAST_COUPON_TRYING);
            } catch (Throwable t) {
                Log.w(TAG, "coupon fetch fail", t);
            }
        }

        // Always test every code, even if rejected before (it depends on
        // each purchase); history only orders previously successful first.
        Set<String> succeeded = new HashSet<>();
        for (String line : p.getString("successCodes", "").split("\n")) {
            String code = line.split("\\|")[0].trim();
            if (!code.isEmpty()) succeeded.add(code);
        }
        List<String> extractedCodes = new ArrayList<>();
        for (String line : extracted.split("\n")) {
            String code = line.split("\\|")[0].trim();
            if (!code.isEmpty() && !extractedCodes.contains(code)) extractedCodes.add(code);
        }
        List<String> userCodes = new ArrayList<>();
        for (String u : p.getString("userCodes", "").split("[\\s,;]+")) {
            if (!u.trim().isEmpty() && !userCodes.contains(u.trim())) userCodes.add(u.trim());
        }
        List<String> bundledCodes = new ArrayList<>();
        for (String b : BUNDLED_CODES) if (!bundledCodes.contains(b)) bundledCodes.add(b);

        List<String> codes = new ArrayList<>();
        List<List<String>> tiers = new ArrayList<>();
        tiers.add(extractedCodes);
        tiers.add(userCodes);
        tiers.add(bundledCodes);
        for (List<String> tier : tiers) {
            for (String code : tier) if (succeeded.contains(code) && !codes.contains(code)) codes.add(code);
            for (String code : tier) if (!codes.contains(code)) codes.add(code);
        }
        if (codes.size() > 8) codes = new ArrayList<>(codes.subList(0, 8));
        if (codes.isEmpty()) {
            ErrorLog.log("cupones",
                    "resultado de la tanda: sin codigos");
            panelMessage(t("Sin códigos para probar", "No codes to try"));
            toast(t("Sin códigos para probar", "No codes to try"), false, TOAST_COUPON_TRYING);
            return;
        }

        final boolean networkMode =
                NetworkHook.hasCheckoutApi();
        // Recommended coupon in place before the batch, to
        // restore it if no code beats it (memory only).
        final List<String> restoreCouponList =
                NetworkHook.lastCouponList();
        ErrorLog.log("cupones", networkMode
                ? "probador por red, codigos: " + codes.size()
                : "probador en hoja oculta, codigos: "
                        + codes.size());
        panelSetCodes(codes);
        panelTitle(t("Probando cupones (0/" + codes.size() + ")",
                "Trying coupons (0/" + codes.size() + ")"));
        // Saving already in place before trying anything (the recommended
        // coupon). A code only counts as applied if it beats this; the
        // recommended saving must never be credited to a tried code.
        // Baseline from the calculation response when we have
        // it; the screen is only the old-checkout fallback.
        double baseline = networkMode
                ? NetworkHook.lastCheckoutSaving() : -1;
        if (baseline < 0) baseline = savingAmount(screenText());
        for (int retry = 0; baseline <= 0 && retry < 3 && (networkMode || sheetAlive(root)); retry++) {
            Thread.sleep(700);
            baseline = networkMode
                    ? NetworkHook.lastCheckoutSaving() : -1;
            if (baseline < 0) {
                baseline = savingAmount(screenText());
            }
        }
        if (baseline < 0) baseline = 0;
        boolean baselineKnown = baseline > 0;
        double prevAmt = baseline;
        String best = null;
        double bestAmt = baseline;
        String lastApplied = null;
        boolean started = false;
        Random rnd = new Random();
        for (int i = 0; i < codes.size(); i++) {
            if (!(networkMode || sheetAlive(root))) break;
            String code = codes.get(i);
            panelTitle(t("Probando cupones (" + (i + 1) + "/" + codes.size() + ")",
                    "Trying coupons (" + (i + 1) + "/" + codes.size() + ")"));
            panelUpdate(i, t("Probando…", "Trying…"), 0xFFE91E63);
            ErrorLog.log("cupones", "probando cupon "
                    + (i + 1) + "/" + codes.size());
            toast(t("Probando cupón " + code + " (" + (i + 1) + "/" + codes.size() + ")",
                    "Trying coupon " + code + " (" + (i + 1) + "/" + codes.size() + ")"), false, TOAST_COUPON_TRYING);
            // Saving in place right before this code: the code is only
            // credited with what it improves over this, not with a saving
            // that was already there from the recommended/previous coupon.
            double beforeAmt = prevAmt;
            if (!networkMode) {
                double readBefore = savingAmount(screenText());
                if (readBefore > 0) beforeAmt = readBefore;
            }
            if (!(networkMode
                    ? NetworkHook.tryCouponByNetwork(code)
                    : applyCode(root, code))) {
                panelUpdate(i, t("No se pudo aplicar", "Could not apply"), 0xFFD32F2F);
                panelTitle(t("Cupones automáticos: detenido",
                        "Automatic coupons: stopped"));
                toast(t("No pude pulsar APLICAR; revisa la hoja de cupones",
                        "Could not tap Apply; check the coupon sheet"), false, TOAST_COUPON_TRYING);
                handledSheets.remove(root);
                return;
            }
            if (!started) {
                started = true;
                p.edit().putLong("lastCouponRun", System.currentTimeMillis()).apply();
            }
            lastApplied = code;
            double amt = beforeAmt;
            boolean answered = true;
            if (networkMode) {
                // Saving read from the calculation response
                // itself, never from the screen. No answer (or
                // an error) credits the code with nothing.
                Double responseSaving =
                        NetworkHook.awaitCouponSaving(12000);
                if (responseSaving == null) {
                    answered = false;
                } else {
                    amt = responseSaving;
                }
                // Same pacing as before between codes.
                Thread.sleep(800 + rnd.nextInt(2000));
            } else {
                long[] waits = {500, 1000, 1500};
                for (long w : waits) {
                    Thread.sleep(w);
                    double a = savingAmount(screenText());
                    if (a > 0) amt = a;
                }
                Thread.sleep(rnd.nextInt(2000));
                double fa = savingAmount(screenText());
                if (fa > 0) amt = fa;
            }
            String text = screenText();
            if (text.contains("captcha") || text.contains("verificacion de seguridad")
                    || text.contains("demasiados intentos") || text.contains("bloquead")) {
                panelUpdate(i, t("Detenido", "Stopped"), 0xFFD32F2F);
                panelTitle(t("Cupones automáticos: detenido",
                        "Automatic coupons: stopped"));
                toast(t("Cupones: detenido por señal antifraude",
                        "Coupons: stopped by an anti-fraud signal"), false, TOAST_COUPON_TRYING);
                return;
            }
            if (!(networkMode || sheetAlive(root))) break;
            if (!baselineKnown && amt > 0) {
                // The recommended saving only became readable after the
                // first try, so it cannot be credited to this code: it
                // becomes the bar the rest have to beat.
                baseline = amt;
                bestAmt = amt;
                baselineKnown = true;
                panelUpdate(i, t("Sin mejora", "No improvement"), 0xFF999999);
            } else if (amt > beforeAmt + 0.01 && amt > baseline + 0.01) {
                // Real improvement over what was already applied: only
                // then is it "applied", with its own extra saving.
                panelUpdate(i, t("Aplicado · ahorro extra $"
                                + String.format(Locale.US, "%.2f", amt - baseline),
                        "Applied · extra saving $"
                                + String.format(Locale.US, "%.2f", amt - baseline)),
                        0xFF2E7D32);
            } else if (!answered || amt < beforeAmt - 0.01) {
                panelUpdate(i, t("Rechazado", "Rejected"), 0xFF999999);
            } else {
                // Same saving as before trying it: the code did not add
                // anything, whatever saving was already on screen.
                panelUpdate(i, t("Sin mejora", "No improvement"), 0xFF999999);
            }
            if (amt > beforeAmt + 0.01 && amt > bestAmt + 0.01) {
                bestAmt = amt;
                best = code;
                if (!succeeded.contains(code)) {
                    succeeded.add(code);
                    StringBuilder sb = new StringBuilder();
                    for (String s : succeeded) sb.append(s).append('\n');
                    p.edit().putString("successCodes", sb.toString()).apply();
                }
            }
            prevAmt = amt;
        }

        if (best != null) {
            // best is only set on a real improvement over the recommended
            // saving, so the star and the extra amount are truly its own.
            double saving = bestAmt - baseline;
            panelUpdate(codes.indexOf(best),
                    t("★ Mejor aplicado · ahorro extra $"
                                    + String.format(Locale.US, "%.2f", saving),
                            "★ Best applied · extra saving $"
                                    + String.format(Locale.US, "%.2f", saving)),
                    0xFF2E7D32);
            ErrorLog.log("cupones", "resultado de la tanda: un cupon mejoro el ahorro y quedo aplicado");
            panelTitle(t("Mejor cupón aplicado: " + best,
                    "Best coupon applied: " + best));
            if (!best.equals(lastApplied) && (networkMode || sheetAlive(root))) {
                if (networkMode) {
                    if (NetworkHook.tryCouponByNetwork(best)) {
                        NetworkHook.awaitCouponSaving(12000);
                    }
                } else {
                    applyCode(root, best);
                    Thread.sleep(2500);
                }
            }
            toast(t("Mejor cupón aplicado: " + best
                            + " (ahorro extra $" + String.format(Locale.US, "%.2f", saving) + ")",
                    "Best coupon applied: " + best
                            + " (extra saving $" + String.format(Locale.US, "%.2f", saving) + ")"), false, TOAST_COUPON_BEST);
        } else if (started) {
            if (networkMode && baseline > 0
                    && prevAmt < baseline - 0.01
                    && restoreCouponList != null
                    && !restoreCouponList.isEmpty()) {
                // Put the recommended coupon back through the
                // same calculation call, without any screen.
                String last = restoreCouponList.get(
                        restoreCouponList.size() - 1);
                if (NetworkHook.tryCouponListByNetwork(
                        restoreCouponList, last, false)) {
                    NetworkHook.awaitCouponSaving(12000);
                }
            } else if (!networkMode && sheetAlive(root)
                    && baseline > 0
                    && savingAmount(screenText())
                            < baseline - 0.01) {
                final String amtStr = String.format(Locale.US, "%.2f", baseline);
                final View sheet = root;
                main.post(new Runnable() {
                    public void run() {
                        try {
                            clickCardWithText(sheet, amtStr, 0);
                        } catch (Throwable ignored) {
                        }
                    }
                });
                Thread.sleep(1500);
            }
            ErrorLog.log("cupones", baseline > 0
                    ? "resultado de la tanda: ningun cupon supero al recomendado"
                    : "resultado de la tanda: ningun cupon funciono en esta corrida");
            panelTitle(baseline > 0
                    ? t("Ningún cupón superó al recomendado",
                            "No coupon beat the recommended one")
                    : t("Ningún cupón funcionó esta vez",
                            "No coupon worked this time"));
            toast(baseline > 0
                    ? t("Ningún cupón superó al recomendado ($"
                            + String.format(Locale.US, "%.2f", baseline) + ")",
                            "No coupon beat the recommended one ($"
                                    + String.format(Locale.US, "%.2f", baseline) + ")")
                    : t("Ningún cupón funcionó en esta corrida",
                            "No coupon worked this time"), false, TOAST_COUPON_BEST);
        }
    }

    // ---------- daily rewards / check-in / games ----------
    // Only while a games screen the user opened is in the foreground.

    static boolean isGamesText(String t) {
        String[] k = {"juegos", "check-in", "check in", "registro diario", "ugrowth",
                "mis puntos", "puntos shein", "recompensas", "monedas", "girar",
                "ruleta de", "daily check", "points center", "centro de puntos"};
        for (String s : k) if (t.contains(s)) return true;
        return false;
    }

    /**
     * Real stop UI only, and the phrase that fired, for the log. The
     * old list matched "bloquead" and any hidden "captcha" wording in
     * the whole window hierarchy, so the nursery and games stopped
     * the moment they were detected. Callers pass visible text only.
     */
    static String stopPhrase(String t) {
        String[] k = {"verificacion de seguridad", "security verification",
                "desliza para verificar", "slide to verify",
                "introduce el codigo", "enter the code",
                "demasiados intentos", "too many attempts",
                "cuenta bloqueada", "acceso bloqueado",
                "actividad bloqueada", "account blocked",
                "introduce tu tarjeta", "datos de pago",
                "confirmar pago", "confirm payment"};
        for (String s : k) if (t.contains(s)) return s;
        if (t.contains("captcha") && (t.contains("verific")
                || t.contains("introduce") || t.contains("desliza")
                || t.contains("resuelve"))) {
            return "captcha";
        }
        return "";
    }

    static boolean gamesStopText(String t) {
        return !stopPhrase(t).isEmpty();
    }

    /** Visible text of every window (hidden tabs/fragments excluded). */
    static String visibleScreenText() {
        StringBuilder sb = new StringBuilder();
        for (View r : allWindowRoots()) {
            sb.append(visibleViewText(r)).append(' ');
        }
        return sb.toString();
    }

    static boolean denyLabel(String t) {
        String[] k = {"comprar", "pagar", "pay", "buy", "checkout", "finalizar compra",
                "continuar compra", "anadir al carrito", "agregar al carrito", "add to cart",
                "confirmar pedido", "realizar pedido", "agregar ahora"};
        for (String s : k) if (t.contains(s)) return true;
        return false;
    }

    static boolean isClaimLabel(String t) {
        if (t.isEmpty() || t.length() > 60 || denyLabel(t)) return false;
        String[] k = {"reclamar", "recoger", "check-in", "check in", "registro diario",
                "obtener puntos", "girar", "jugar", "claim", "collect", "canjear",
                "obtener recompensa", "recibir puntos", "reclamar ahora", "get points",
                "spin", "play now", "jugar ahora", "obtener monedas"};
        for (String s : k) if (t.contains(s)) return true;
        return t.equals("obtener") || t.equals("recibir") || t.equals("reclamar");
    }

    static View findGameButtonMain() {
        for (View r : allWindowRoots()) {
            List<View> all = new ArrayList<>();
            collectViews(r, all, 0);
            for (View x : all) {
                if (x.getVisibility() != View.VISIBLE || !x.isShown()) continue;
                String t = "";
                if (x instanceof TextView) t = norm(String.valueOf(((TextView) x).getText()));
                if (t.isEmpty()) t = norm(String.valueOf(x.getContentDescription()));
                if (!isClaimLabel(t)) continue;
                View cur = x;
                for (int i = 0; i < 5 && cur != null; i++) {
                    if (cur.isClickable() && cur.isEnabled()) {
                        cur.setTag(7712402, t);
                        return cur;
                    }
                    cur = cur.getParent() instanceof View ? (View) cur.getParent() : null;
                }
            }
        }
        return null;
    }

    static List<WebView> findWebViewsMain() {
        List<WebView> out = new ArrayList<>();
        for (View r : allWindowRoots()) {
            List<View> all = new ArrayList<>();
            collectViews(r, all, 0);
            for (View x : all) if (x instanceof WebView && x.isShown()) out.add((WebView) x);
        }
        return out;
    }

    static boolean webViewIsGames(WebView w) {
        try {
            String u = norm(String.valueOf(w.getUrl()));
            return u.contains("ugrowth") || u.contains("game") || u.contains("points")
                    || u.contains("checkin") || u.contains("check-in") || u.contains("reward");
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean gamesWebViewPresent() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            for (WebView w : findWebViewsMain()) if (webViewIsGames(w)) return true;
            return false;
        }
        final boolean[] g = {false};
        final CountDownLatch l = new CountDownLatch(1);
        main.post(new Runnable() {
            public void run() {
                try {
                    for (WebView w : findWebViewsMain()) if (webViewIsGames(w)) g[0] = true;
                } catch (Throwable ignored) {
                }
                l.countDown();
            }
        });
        try {
            l.await(2, TimeUnit.SECONDS);
        } catch (Throwable ignored) {
        }
        return g[0];
    }

    /** Click one claim button inside an H5 game; returns its label or "". */
    static String clickWebGameButton() {
        final String[] result = {""};
        final CountDownLatch latch = new CountDownLatch(1);
        main.post(new Runnable() {
            public void run() {
                try {
                    List<WebView> wvs = findWebViewsMain();
                    if (wvs.isEmpty()) {
                        latch.countDown();
                        return;
                    }
                    WebView target = wvs.get(0);
                    for (WebView w : wvs) if (webViewIsGames(w)) {
                        target = w;
                        break;
                    }
                    String js = "(function(){try{"
                            + "var norm=function(s){return (s||'').toString().normalize('NFD').replace(/[\\u0300-\\u036f]/g,'').toLowerCase().trim();};"
                            + "var deny=['comprar','pagar','pay','buy','checkout','finalizar compra','continuar compra','anadir al carrito','agregar al carrito','add to cart','confirmar pedido','agregar ahora'];"
                            + "var keys=['reclamar','recoger','check-in','check in','registro diario','obtener puntos','girar','jugar','claim','collect','canjear','obtener recompensa','recibir puntos','get points','spin','play now','jugar ahora','obtener monedas'];"
                            + "var els=document.querySelectorAll('button,a,[role=button],div,span');"
                            + "for(var i=0;i<els.length;i++){var e=els[i];var t=norm(e.innerText||e.textContent);"
                            + "if(!t||t.length>60)continue;var bad=false;"
                            + "for(var d=0;d<deny.length;d++)if(t.indexOf(deny[d])>=0)bad=true;if(bad)continue;"
                            + "var hit=false;for(var k=0;k<keys.length;k++)if(t.indexOf(keys[k])>=0)hit=true;"
                            + "if(!hit)continue;var r=e.getBoundingClientRect();"
                            + "if(r.width<8||r.height<8)continue;"
                            + "var st=window.getComputedStyle(e);if(st.visibility==='hidden'||st.display==='none')continue;"
                            + "e.click();return t;}"
                            + "return '';}catch(err){return '';}})()";
                    target.evaluateJavascript(js, new android.webkit.ValueCallback<String>() {
                        public void onReceiveValue(String v) {
                            try {
                                result[0] = v == null ? "" : v.replaceAll("^\"|\"$", "").trim();
                            } catch (Throwable ignored) {
                            }
                            latch.countDown();
                        }
                    });
                    main.postDelayed(new Runnable() {
                        public void run() {
                            latch.countDown();
                        }
                    }, 2500);
                } catch (Throwable t) {
                    latch.countDown();
                }
            }
        });
        try {
            latch.await(4, TimeUnit.SECONDS);
        } catch (Throwable ignored) {
        }
        String r = result[0] == null ? "" : result[0];
        return ("null".equals(r) || r.isEmpty()) ? "" : r;
    }

    private static void maybeStartGames(final Activity a) {
        if (gamesRunning || a == null || a.isFinishing()) return;
        long now = System.currentTimeMillis();
        if (now - lastGamesStart < 8000) return;
        if (!isGamesText(screenText()) && !gamesWebViewPresent()) return;
        lastGamesStart = now;
        gamesRunning = true;
        new Thread(new Runnable() {
            public void run() {
                int taps = 0;
                Map<String, Integer> labelCounts = new HashMap<>();
                Set<Object> clickedViews =
                        Collections.newSetFromMap(new WeakHashMap<>());
                Random rnd = new Random();
                try {
                    if (!gamesToastShown) {
                        gamesToastShown = true;
                        toast(t("Juegos: buscando recompensas…",
                                "Games: looking for rewards…"), false, TOAST_GAMES_SEARCHING);
                    }
                    while (taps < 20) {
                        Activity cur = current.get();
                        if (cur == null || cur.isFinishing() || cur.isDestroyed()) break;
                        if (featureOn(FEATURE_REWARD_WIDGET_POPUPS, "rewardWidgetPopups")) {
                            scanWebPopups();
                        }
                        String text = visibleScreenText();
                        String stop = stopPhrase(text);
                        if (!stop.isEmpty()) {
                            ErrorLog.log("juegos", "detenido: " + stop);
                            toast(t("Juegos: detenido por captcha/bloqueo/pago",
                                    "Games: stopped by captcha/block/payment"), false, TOAST_REWARD_CLAIMED);
                            break;
                        }
                        if (!isGamesText(text) && !gamesWebViewPresent()) break;

                        String label = "";
                        final View[] btn = {null};
                        final CountDownLatch l2 = new CountDownLatch(1);
                        main.post(new Runnable() {
                            public void run() {
                                try {
                                    btn[0] = findGameButtonMain();
                                } catch (Throwable ignored) {
                                }
                                l2.countDown();
                            }
                        });
                        l2.await(3, TimeUnit.SECONDS);
                        if (btn[0] != null && !clickedViews.contains(btn[0])) {
                            label = String.valueOf(btn[0].getTag(7712402));
                            Integer count = labelCounts.get(label);
                            if (count != null && count >= 3) break;
                            final View b = btn[0];
                            final boolean[] ok = {false};
                            final CountDownLatch l3 = new CountDownLatch(1);
                            main.post(new Runnable() {
                                public void run() {
                                    try {
                                        ok[0] = b.performClick();
                                    } catch (Throwable ignored) {
                                    }
                                    l3.countDown();
                                }
                            });
                            l3.await(3, TimeUnit.SECONDS);
                            if (!ok[0]) break;
                            clickedViews.add(b);
                        } else {
                            label = norm(clickWebGameButton());
                            if (label.isEmpty() || denyLabel(label)) break;
                            Integer count = labelCounts.get(label);
                            if (count != null && count >= 3) break;
                        }
                        taps++;
                        Integer prev = labelCounts.get(label);
                        labelCounts.put(label, prev == null ? 1 : prev + 1);
                        Thread.sleep(1500 + rnd.nextInt(2000));
                        toast(t("Reclamado: " + label, "Claimed: " + label), false, TOAST_REWARD_CLAIMED);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "games fail", t);
                    ErrorLog.log("error", "juegos: "
                            + t.getClass().getSimpleName());
                } finally {
                    gamesRunning = false;
                    ErrorLog.log("juegos", "sesion terminada, reclamos: " + taps);
                    if (taps > 0) {
                        toast(t("Juegos: " + taps + " reclamo(s) en esta sesión",
                                "Games: " + taps + " claim(s) this session"), false, TOAST_REWARD_CLAIMED);
                    } else if (!gamesNoButtonsToastShown) {
                        gamesNoButtonsToastShown = true;
                        toast(t("Juegos: sin botones de reclamo visibles",
                                "Games: no claim buttons visible"), true, TOAST_REWARD_CLAIMED);
                    }
                }
            }
        }).start();
    }

    // ---------- dog nursery (Guarderia Canina) ----------
    // Verified in SHEIN 15.0.1: the nursery is an H5 game under
    // /ugrowth/game/dog/<campaign> (mx-puppykeep0220 for Mexico), so
    // its care buttons live in the WebView DOM when it exposes them.
    // Foreground only, while the user has the nursery open: no
    // background farming, pauses and a per-session cap, and it stops
    // on captcha, payment or watch-an-ad prompts. Buy/pay/ad/invite
    // controls are never tapped.

    static boolean isDogText(String t) {
        return t.contains("guarderia canina") || t.contains("puppykeep")
                || t.contains("alimenta a tu perrito")
                || t.contains("alimenta a tu mascota")
                || t.contains("dog nursery") || t.contains("puppy nursery")
                || t.contains("feed your puppy") || t.contains("feed your pet");
    }

    static boolean webViewIsDog(WebView w) {
        try {
            String raw = String.valueOf(w.getUrl());
            String u = norm(raw);
            boolean dog = u.contains("ugrowth/game/dog")
                    || u.contains("puppykeep");
            if (dog && prefs != null && raw.startsWith("http")) {
                // Remember the entry address for scheduled runs.
                // Kept only in the app preferences, never logged.
                prefs.edit().putString("dogUrl", raw).apply();
            }
            return dog;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isDogScreen(String decorText) {
        if (isDogText(decorText)) return true;
        for (WebView w : findWebViewsMain()) {
            if (w.isShown() && webViewIsDog(w)) return true;
        }
        return false;
    }

    static boolean dogDenyLabel(String t) {
        String[] k = {"comprar", "pagar", "pay", "buy", "checkout",
                "ver anuncio", "ver un anuncio", "watch ad", "watch an ad",
                "anuncio", "video", "invitar", "invite", "compartir",
                "share", "canjear", "intercambiar", "exchange",
                "anadir al carrito", "add to cart", "confirmar pedido",
                "recargar", "top up", "suscribir", "subscribe",
                // Nursery bottom-nav tiles are other games/offers,
                // not care actions.
                "mercado", "prueba y gana", "victorias faciles",
                "plantar", "obten mas", "get more", "veces mas",
                "hora de juego", "tesoro", "widget", "cupones",
                "times more", "jugar", "play now", "alimentacion:"};
        for (String s : k) if (t.contains(s)) return true;
        return false;
    }

    /** Safe care actions the nursery exposes, ES/EN. */
    static boolean isDogCareLabel(String t) {
        if (t.isEmpty() || t.length() > 40 || dogDenyLabel(t)) return false;
        String[] k = {"alimenta", "alimentar", "dar de comer",
                "dale de comer", "comida", "jugar", "acariciar", "banar",
                "pasear", "recoger", "reclamar", "recompensa de hoy",
                "obtener recompensa", "recibir recompensa", "entendido",
                "recompensa del conejo", "obtener", "encontre",
                "feed", "pet the", "bathe", "bath", "walk",
                "collect", "claim", "got it"};
        for (String s : k) if (t.contains(s)) return true;
        return t.equals("cerrar") || t.equals("close");
    }

    /** Cap key: "alimenta 500" and "alimenta" share one budget. */
    static String dogBaseLabel(String t) {
        if (t.contains("alimenta ahora") || t.contains("feed now")) {
            return "alimenta ahora";
        }
        if (t.contains("manana") || t.contains("solamente")) return "suerte";
        if (t.startsWith("alimenta") || t.startsWith("feed")) return "alimenta";
        if (t.contains("recompensa de hoy")) return "recompensa de hoy";
        if (t.contains("recoger") || t.contains("collect")) return "recoger";
        if (t.contains("reclamar") || t.contains("claim")) return "reclamar";
        return t;
    }

    static View findDogButtonMain(Set<String> capped) {
        for (View r : allWindowRoots()) {
            List<View> all = new ArrayList<>();
            collectViews(r, all, 0);
            for (View x : all) {
                if (x.getVisibility() != View.VISIBLE || !x.isShown()) continue;
                String t = "";
                if (x instanceof TextView) t = norm(String.valueOf(((TextView) x).getText()));
                if (t.isEmpty()) t = norm(String.valueOf(x.getContentDescription()));
                if (!isDogCareLabel(t)) continue;
                if (capped != null && capped.contains(dogBaseLabel(t))) {
                    continue;
                }
                View cur = x;
                for (int i = 0; i < 5 && cur != null; i++) {
                    if (cur.isClickable() && cur.isEnabled()) {
                        cur.setTag(7712403, t);
                        return cur;
                    }
                    cur = cur.getParent() instanceof View ? (View) cur.getParent() : null;
                }
            }
        }
        return null;
    }

    /**
     * Click one care button inside the nursery H5 page, in the order
     * Kyra's screen needs: today's daily reward first, then closing
     * the calendar/gift popup, then feeding with the "Alimenta" sack
     * (the old code searched "alimentar" and never matched it), then
     * collecting. Bottom-nav tiles (Mercado, Prueba y gana, Plantar
     * Flores) and buy/ad/invite controls are never tapped. Searches
     * shadow DOM and same-origin iframes, reads aria-label/title/alt,
     * and clicks without scrolling or dragging the page. Returns "ok:<label>@<x%>,<y%>",
     * "stop:<phrase>", or "none:dom=N canvas=N iframes=N shadow=N"
     * plus a short sample of visible game text, so the Errors log can
     * tell a canvas game from a missed button.
     */
    static String clickWebDogButton(final Set<String> capped) {
        final String[] result = {""};
        final CountDownLatch latch = new CountDownLatch(1);
        main.post(new Runnable() {
            public void run() {
                try {
                    WebView target = null;
                    for (WebView w : findWebViewsMain()) {
                        if (w.isShown() && webViewIsDog(w)) {
                            target = w;
                            break;
                        }
                    }
                    if (target == null) {
                        latch.countDown();
                        return;
                    }
                    StringBuilder cappedJs = new StringBuilder("[");
                    if (capped != null) {
                        for (String c : capped) {
                            if (cappedJs.length() > 1) cappedJs.append(',');
                            cappedJs.append('\'').append(c).append('\'');
                        }
                    }
                    cappedJs.append(']');
                    String js = "(function(){try{"
                        + "var capped=" + cappedJs + ";"
                        + "var norm=function(s){return (s||'').toString().normalize('NFD').replace(/[\\u0300-\\u036f]/g,'').toLowerCase().replace(/\\s+/g,' ').trim();};"
                        + "var els=[],shadow=0,frames=0;"
                        + "var collect=function(doc,depth){if(!doc||depth>3)return;var all;try{all=doc.querySelectorAll('*');}catch(e){return;}"
                        + "for(var i=0;i<all.length;i++){var e=all[i];els.push(e);"
                        + "if(e.shadowRoot){shadow++;collect(e.shadowRoot,depth+1);}"
                        + "if(e.tagName==='IFRAME'){frames++;try{collect(e.contentDocument,depth+1);}catch(err){}}}};"
                        + "collect(document,0);"
                        + "var body=norm(document.body?document.body.innerText:'');"
                        + "var stops=['verificacion de seguridad','desliza para verificar','introduce el codigo','demasiados intentos','cuenta bloqueada','datos de pago','confirmar pago','introduce tu tarjeta'];"
                        + "for(var i=0;i<stops.length;i++)if(body.indexOf(stops[i])>=0)return 'stop:'+stops[i];"
                        + "if(body.indexOf('captcha')>=0&&(body.indexOf('verific')>=0||body.indexOf('desliza')>=0||body.indexOf('resuelve')>=0))return 'stop:captcha';"
                        + "var deny=['comprar','pagar','pay','buy','checkout','ver anuncio','watch ad','anuncio','video','invitar','invite','compartir','share','canjear','intercambiar','exchange','recargar','suscribir','subscribe','mercado','prueba y gana','victorias faciles','plantar','obten mas','get more','veces mas','times more','hora de juego','tesoro','widget','cupones','jugar','play now','alimentacion:'];"
                        + "var labelOf=function(e){var t=norm(e.innerText||e.textContent);"
                        + "var alt=norm(e.getAttribute&&(e.getAttribute('aria-label')||e.getAttribute('title')||e.getAttribute('alt')||e.value));"
                        + "if(t.length>60)t=alt;if(!t)t=alt;return t;};"
                        + "var goalM0=body.match(/alimenta [0-9]+ ve(?:z|ces) mas[^0-9]*([0-9]+)\\s*\\/\\s*([0-9]+)/);"
                        + "var goalDone=(goalM0&&parseInt(goalM0[1])>=parseInt(goalM0[2]))||(/tienes [0-9]+g/.test(body)&&body.indexOf('recoger')>=0);"
                        // Position-bucketed base: each Recoger tile
                        // (Amigos, Alcancia, Premio, Inicia sesion)
                        // gets its own one-shot budget instead of
                        // sharing one 'recoger' cap of two.
                        + "var baseOf=function(t,cx,cy){"
                        + "if(t.indexOf('alimenta ahora')>=0||t.indexOf('feed now')>=0)return 'alimenta ahora';"
                        + "if(t.indexOf('manana')>=0||t.indexOf('solamente')>=0)return 'suerte';"
                        + "if(t.indexOf('alimenta')===0||t.indexOf('feed')===0)return 'alimenta';"
                        + "if(t.indexOf('recompensa de hoy')>=0)return 'recompensa de hoy';"
                        + "if(t==='x'||t==='\\u00d7'||t==='cerrar'||t==='close')return 'cerrar';"
                        + "if(t.indexOf('recoger')>=0||t.indexOf('collect')>=0||t.indexOf('alcancia')>=0||t.indexOf('premio de la suerte')>=0||t.indexOf('recompensa del conejo')>=0||t.indexOf('encontre')>=0||/^obtener\\s*[0-9]+g/.test(t)||t==='obtener')return 'recoger@'+Math.round(cx/18)+','+Math.round(cy/18);"
                        + "if(t.indexOf('reclamar')>=0||t.indexOf('reclama')>=0||t.indexOf('claim')>=0)return 'reclamar';return t;};"
                        + "var quiz=body.indexOf('prueba y gana')>=0&&(body.indexOf('responde el quiz')>=0||body.indexOf('unirse ahora')>=0);"
                        + "if(quiz&&capped.indexOf('quiz')<0){"
                        // Quiz options are pictures (A/B images, no
                        // option text/alt in the DOM we can trust),
                        // so answering reliably is not possible;
                        // Kyra's fallback: close the popup with its
                        // X so it never blocks care, never join.
                        + "var qx=null,qArea=1e18;"
                        + "for(var i=0;i<els.length;i++){var e=els[i];var r;try{r=e.getBoundingClientRect();}catch(err){continue;}"
                        + "if(r.width<8||r.height<8||r.width>90||r.height>90)continue;"
                        + "var ccx=100*(r.left+r.width/2)/window.innerWidth,ccy=100*(r.top+r.height/2)/window.innerHeight;"
                        + "if(ccx<82||ccy>14)continue;"
                        + "var st;try{st=window.getComputedStyle(e);}catch(err){continue;}"
                        + "if(st.visibility==='hidden'||st.display==='none'||st.opacity==='0')continue;"
                        + "var area=r.width*r.height;if(area<qArea){qArea=area;qx=[Math.round(ccx),Math.round(ccy)];}}"
                        + "if(!qx)qx=[91,6];"
                        + "return 'ok:quiz cerrar popup@'+qx[0]+','+qx[1]+'|popup=quiz|top=quiz-x|base=quiz';}"
                        + "if(body.indexOf('alimenta')<0&&body.indexOf('recoger')<0&&body.indexOf('reclama')<0)return 'loading:dom='+els.length;"
                        // Dynamic action discovery: score every
                        // visible clickable by semantics + context
                        // (popup present, goal state, reward size)
                        // instead of memorised exact labels. New
                        // popups are treated generically below:
                        // claim a clear reward, close an invite/game
                        // with its X, stop on cost/captcha phrases.
                        + "var popup=body.indexOf('regalo gratis')>=0||body.indexOf('mas cerca')>=0||body.indexOf('recompensas diarias')>=0||body.indexOf('estas de suerte')>=0||body.indexOf('compite para compartir')>=0||body.indexOf('reclama la recompensa de hoy')>=0;"
                        + "var overlay=false;"
                        + "for(var i=0;i<els.length&&!overlay;i++){var e=els[i];var cn=String(e.className||'').toLowerCase();"
                        + "if(cn.indexOf('dialog')<0&&cn.indexOf('modal')<0&&cn.indexOf('popup')<0&&cn.indexOf('overlay')<0)continue;"
                        + "var r;try{r=e.getBoundingClientRect();}catch(err){continue;}"
                        + "var st;try{st=window.getComputedStyle(e);}catch(err){continue;}"
                        + "if(st.visibility==='hidden'||st.display==='none')continue;"
                        + "if(r.width>window.innerWidth*0.55&&r.height>window.innerHeight*0.35&&(st.position==='fixed'||st.position==='absolute'))overlay=true;}"
                        + "var genericPopup=popup||overlay;"
                        + "var scoreOf=function(t){"
                        + "var gramsM=t.match(/([0-9]+)\\s*g\\b/);var grams=gramsM?Math.min(30,parseInt(gramsM[1])/10):0;"
                        + "if(goalDone&&t.indexOf('alimenta')>=0&&t.indexOf('alimenta ahora')<0&&t.indexOf('manana')<0&&t.indexOf('solamente')<0)return -1;"
                        + "if(body.indexOf('estas de suerte')>=0&&(t.indexOf('manana')>=0||t.indexOf('solamente')>=0)&&(t.indexOf('reclama')>=0||t.indexOf('reclamar')>=0))return 100+grams;"
                        + "if(body.indexOf('compite para compartir')>=0&&(t.indexOf('alimenta ahora')>=0||t.indexOf('feed now')>=0))return 95;"
                        + "if(t.indexOf('recompensa de hoy')>=0&&(t.indexOf('reclama')>=0||t.indexOf('reclamar')>=0||t.indexOf('claim')>=0))return 90;"
                        + "if(genericPopup&&(t==='x'||t==='\\u00d7'||t==='cerrar'||t==='close'||t==='entendido'||t==='got it'))return 85;"
                        + "if(!goalDone&&(/^alimenta(\\s|$|[0-9])/.test(t)||t.indexOf('dar de comer')>=0||t.indexOf('dale de comer')>=0||/^feed(\\s|$|[0-9])/.test(t)))return 80;"
                        + "if(t.indexOf('recompensa del conejo')>=0||t.indexOf('encontre')>=0)return 40;"
                        + "if(t.indexOf('recoger')>=0||t==='collect'||t.indexOf('alcancia')>=0||/^obtener\\s*[0-9]+g/.test(t)||t==='obtener')return 70+grams;"
                        + "if(t.indexOf('reclamar')>=0||t.indexOf('reclama')>=0||t.indexOf('claim')>=0||t.indexOf('obtener recompensa')>=0||t.indexOf('recibir recompensa')>=0)return 65+grams;"
                        + "if((t.indexOf('recompensa')>=0||t.indexOf('premio')>=0||t.indexOf('gratis')>=0)&&(t.indexOf('reclama')>=0||t.indexOf('recoger')>=0||t.indexOf('obtener')>=0))return 60+grams;"
                        + "if(t.indexOf('acariciar')>=0||t.indexOf('banar')>=0||t.indexOf('pasear')>=0||t.indexOf('bathe')>=0||t.indexOf('walk')>=0)return 50;"
                        + "return -1;};"
                        + "var best=null,bestT='',bestP=-1,bestArea=1e18,bestGrams=-1,bestBase='',sample=[];"
                        + "for(var i=0;i<els.length;i++){var e=els[i];var t=labelOf(e);"
                        + "if(!t||t.length>60)continue;"
                        + "var r;try{r=e.getBoundingClientRect();}catch(err){continue;}"
                        + "if(r.width<8||r.height<8||r.bottom<0||r.top>window.innerHeight)continue;"
                        + "var st;try{st=window.getComputedStyle(e);}catch(err){continue;}"
                        + "if(st.visibility==='hidden'||st.display==='none'||st.opacity==='0')continue;"
                        + "if(sample.length<8&&t.length>=3&&t.length<=28&&sample.indexOf(t)<0)sample.push(t);"
                        + "var bad=false;for(var d=0;d<deny.length;d++)if(t.indexOf(deny[d])>=0)bad=true;"
                        + "if(bad)continue;"
                        + "var pr=scoreOf(t);if(pr<0)continue;"
                        + "var ccx=Math.round(100*(r.left+r.width/2)/window.innerWidth);"
                        + "var ccy=Math.round(100*(r.top+r.height/2)/window.innerHeight);"
                        + "var base=baseOf(t,ccx,ccy);"
                        + "if(capped.indexOf(base)>=0)continue;"
                        + "var area=r.width*r.height;"
                        + "var gramsM=t.match(/([0-9]+)\\s*g\\b/);var grams=gramsM?parseInt(gramsM[1]):0;"
                        // Highest semantic score wins; reward size
                        // is already in the score, ties go to the
                        // smallest (most specific) element.
                        + "var better=pr>bestP||(pr===bestP&&area<bestArea);"
                        + "if(better){bestP=pr;bestArea=area;bestGrams=grams;best=e;bestT=t;bestBase=base;}}"
                        + "if(genericPopup&&bestP<60&&capped.indexOf('cerrar-popup')<0){"
                        // Unknown/new popup with no clear reward
                        // claim: close it with its top-right X
                        // instead of guessing or staying blocked.
                        + "var gx=null,gArea=1e18;"
                        + "for(var i=0;i<els.length;i++){var e=els[i];var r;try{r=e.getBoundingClientRect();}catch(err){continue;}"
                        + "if(r.width<8||r.height<8||r.width>90||r.height>90)continue;"
                        + "var ccx=100*(r.left+r.width/2)/window.innerWidth,ccy=100*(r.top+r.height/2)/window.innerHeight;"
                        + "if(ccx<82||ccy>16)continue;"
                        + "var st;try{st=window.getComputedStyle(e);}catch(err){continue;}"
                        + "if(st.visibility==='hidden'||st.display==='none'||st.opacity==='0')continue;"
                        + "var area=r.width*r.height;if(area<gArea){gArea=area;gx=[Math.round(ccx),Math.round(ccy)];}}"
                        + "if(gx)return 'ok:cerrar popup@'+gx[0]+','+gx[1]+'|popup=generico|top=popup-x|base=cerrar-popup|score=85';}"
                        + "if(best){"
                        // Climb to the real clickable container: the
                        // smallest match is often a text child of the
                        // sack/button and clicking it alone did nothing.
                        + "var node=best;"
                        + "for(var up=0;up<6&&node.parentElement;up++){var par=node.parentElement;"
                        + "var pr=par.getBoundingClientRect();"
                        + "if(pr.width>window.innerWidth*0.92||pr.height>window.innerHeight*0.5)break;"
                        + "var pst;try{pst=window.getComputedStyle(par);}catch(err){pst=null;}"
                        + "if(par.onclick||par.getAttribute('role')==='button'||(pst&&pst.cursor==='pointer'))node=par;"
                        + "else if(node===best)node=par;else break;}"
                        + "var r2=node.getBoundingClientRect();"
                        + "var px=r2.left+r2.width/2,py=r2.top+r2.height/2;"
                        + "var cx=Math.round(100*px/window.innerWidth);"
                        + "var cy=Math.round(100*py/window.innerHeight);"
                        + "var goalM=body.match(/alimenta [0-9]+ ve(?:z|ces) mas[^0-9]*([0-9]+)\\s*\\/\\s*([0-9]+)/);"
                        + "var sacoAll=body.match(/alimenta\\s*[0-9]{2,}(?!\\s*veces)/g);"
                        + "var sacoM=sacoAll?sacoAll[sacoAll.length-1].match(/([0-9]+)/):null;"
                        + "var recN=(body.match(/recoger/g)||[]).length;"
                        + "var pop=(body.indexOf('estas de suerte')>=0?'suerte':'')+(body.indexOf('compite para compartir')>=0?'compite':'')+(body.indexOf('recompensas diarias')>=0?'diarias':'');"
                        + "var estado='meta='+(goalM?goalM[1]+'/'+goalM[2]:(/tienes [0-9]+g/.test(body)&&body.indexOf('recoger')>=0?'completa':'?'))+',saco='+(sacoM?sacoM[1]:'?')+',recoger='+recN+',popup='+(pop||'-');"
                        // Locate only, never click from JS: dev.8
                        // proved DOM click() does not feed (goal
                        // stayed 0/3, dom=864 canvas=1) -- the game
                        // listens for a real touch on the element at
                        // that point. Java dispatches one native
                        // DOWN/UP tap at these coordinates, no move,
                        // so the page cannot be dragged or shifted.
                        + "var topEl=null;try{topEl=document.elementFromPoint(px,py);}catch(err){}"
                        + "var topDesc=topEl?(topEl.tagName+'.'+String(topEl.className||'').split(' ')[0]):'?';"
                        + "return 'ok:'+bestT+'@'+cx+','+cy+'|'+estado+'|top='+topDesc+'|base='+bestBase+'|score='+Math.round(bestP);}"
                        + "return 'none:dom='+els.length+' canvas='+document.querySelectorAll('canvas').length"
                        + "+' iframes='+frames+' shadow='+shadow+' textos='+sample.join('|');"
                        + "}catch(err){return 'none:dom=0 canvas=0 iframes=0 shadow=0';}})()";
                    target.evaluateJavascript(js, new android.webkit.ValueCallback<String>() {
                        public void onReceiveValue(String v) {
                            try {
                                result[0] = v == null ? "" : v.replaceAll("^\"|\"$", "").trim();
                            } catch (Throwable ignored) {
                            }
                            latch.countDown();
                        }
                    });
                    main.postDelayed(new Runnable() {
                        public void run() {
                            latch.countDown();
                        }
                    }, 2500);
                } catch (Throwable t) {
                    latch.countDown();
                }
            }
        });
        try {
            latch.await(4, TimeUnit.SECONDS);
        } catch (Throwable ignored) {
        }
        String r = result[0] == null ? "" : result[0];
        return "null".equals(r) ? "" : r;
    }

    /** Visible nursery state (feed goal / sack grams) + DOM counts. */
    static String dogStateWeb() {
        final String[] result = {""};
        final CountDownLatch latch = new CountDownLatch(1);
        main.post(new Runnable() {
            public void run() {
                try {
                    WebView target = null;
                    for (WebView w : findWebViewsMain()) {
                        if (w.isShown() && webViewIsDog(w)) {
                            target = w;
                            break;
                        }
                    }
                    if (target == null) {
                        latch.countDown();
                        return;
                    }
                    String js = "(function(){try{"
                        + "var norm=function(s){return (s||'').toString().normalize('NFD').replace(/[\\u0300-\\u036f]/g,'').toLowerCase().replace(/\\s+/g,' ');};"
                        + "var body=norm(document.body?document.body.innerText:'');"
                        + "var goalM=body.match(/alimenta [0-9]+ ve(?:z|ces) mas[^0-9]*([0-9]+)\\s*\\/\\s*([0-9]+)/);"
                        + "var sacoAll=body.match(/alimenta\\s*[0-9]{2,}(?!\\s*veces)/g);"
                        + "var sacoM=sacoAll?sacoAll[sacoAll.length-1].match(/([0-9]+)/):null;"
                        + "var recN=(body.match(/recoger/g)||[]).length;"
                        + "var pop=(body.indexOf('estas de suerte')>=0?'suerte':'')+(body.indexOf('compite para compartir')>=0?'compite':'')+(body.indexOf('recompensas diarias')>=0?'diarias':'');"
                        + "return 'meta='+(goalM?goalM[1]+'/'+goalM[2]:(/tienes [0-9]+g/.test(body)&&body.indexOf('recoger')>=0?'completa':'?'))+',saco='+(sacoM?sacoM[1]:'?')+',recoger='+recN+',popup='+(pop||'-')"
                        + "+' dom='+document.querySelectorAll('*').length"
                        + "+' canvas='+document.querySelectorAll('canvas').length;"
                        + "}catch(err){return '';}})()";
                    target.evaluateJavascript(js,
                            new android.webkit.ValueCallback<String>() {
                        public void onReceiveValue(String v) {
                            try {
                                result[0] = v == null ? ""
                                        : v.replaceAll("^\"|\"$", "").trim();
                            } catch (Throwable ignored) {
                            }
                            latch.countDown();
                        }
                    });
                    main.postDelayed(new Runnable() {
                        public void run() {
                            latch.countDown();
                        }
                    }, 2000);
                } catch (Throwable t) {
                    latch.countDown();
                }
            }
        });
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (Throwable ignored) {
        }
        String r = result[0] == null ? "" : result[0];
        return "null".equals(r) ? "" : r;
    }

    /**
     * One real native tap (DOWN/UP, same point, no move) on the dog
     * WebView at the given percent coordinates. The H5 game ignores
     * DOM click() (dev.8: goal stayed 0/3) but answers a real touch
     * like Kyra's finger; with no MOVE the page cannot scroll, shift
     * or trap her, and back/X keep working.
     */
    static boolean tapDogWebView(final int xPct, final int yPct) {
        final boolean[] ok = {false};
        final CountDownLatch latch = new CountDownLatch(1);
        main.post(new Runnable() {
            public void run() {
                try {
                    WebView target = null;
                    for (WebView w : findWebViewsMain()) {
                        if (w.isShown() && webViewIsDog(w)) {
                            target = w;
                            break;
                        }
                    }
                    if (target == null || target.getWidth() <= 0
                            || target.getHeight() <= 0) {
                        latch.countDown();
                        return;
                    }
                    float x = target.getWidth() * xPct / 100f;
                    float y = target.getHeight() * yPct / 100f;
                    long now = SystemClock.uptimeMillis();
                    MotionEvent down = MotionEvent.obtain(now, now,
                            MotionEvent.ACTION_DOWN, x, y, 0);
                    target.dispatchTouchEvent(down);
                    down.recycle();
                    final WebView web = target;
                    final float fx = x;
                    final float fy = y;
                    final long downAt = now;
                    main.postDelayed(new Runnable() {
                        public void run() {
                            try {
                                long upAt = SystemClock.uptimeMillis();
                                MotionEvent up = MotionEvent.obtain(downAt,
                                        upAt, MotionEvent.ACTION_UP, fx, fy, 0);
                                web.dispatchTouchEvent(up);
                                up.recycle();
                            } catch (Throwable ignored) {
                            }
                        }
                    }, 90);
                    ok[0] = true;
                } catch (Throwable ignored) {
                }
                latch.countDown();
            }
        });
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (Throwable ignored) {
        }
        return ok[0];
    }

    private static void maybeStartDogNursery(final Activity a) {
        if (DOG_DISABLED) return;
        if (dogRunning || dogNoEffect || dogDoneEntry || a == null || a.isFinishing()) return;
        long now = System.currentTimeMillis();
        if (now - lastDogStart < 8000) return;
        lastDogStart = now;
        dogRunning = true;
        new Thread(new Runnable() {
            public void run() {
                int taps = 0;
                int noneRetries = 0;
                int feedNoEffect = 0;
                int collectNoEffect = 0;
                boolean goalCompleteSeen = false;
                int notDogRetries = 0;
                String lastBase = "";
                Map<String, Integer> labelCounts = new HashMap<>();
                Set<Object> clickedViews =
                        Collections.newSetFromMap(new WeakHashMap<>());
                Random rnd = new Random();
                try {
                    ErrorLog.log("guarderia", "pantalla de la Guarderia detectada");
                    // The H5 game needs a moment to render its buttons;
                    // scanning instantly reported "no buttons" on a
                    // page that was still loading.
                    Thread.sleep(1500);
                    if (!dogToastShown) {
                        dogToastShown = true;
                        toast(t("Guardería: cuidando a tu perrito…",
                                "Dog nursery: looking after your puppy…"),
                                false, TOAST_DOG_NURSERY);
                    }
                    while (taps < 14) {
                        Activity cur = current.get();
                        if (cur == null || cur.isFinishing() || cur.isDestroyed()) break;
                        if (!featureOn(FEATURE_DOG_NURSERY, "dogNursery")) break;
                        String text = visibleScreenText();
                        String stop = stopPhrase(text);
                        if (!stop.isEmpty()) {
                            ErrorLog.log("guarderia", "detenida: " + stop);
                            break;
                        }
                        final boolean[] onDog = {isDogText(text)};
                        final CountDownLatch l0 = new CountDownLatch(1);
                        main.post(new Runnable() {
                            public void run() {
                                try {
                                    if (!onDog[0]) {
                                        for (WebView w : findWebViewsMain()) {
                                            if (w.isShown() && webViewIsDog(w)) {
                                                onDog[0] = true;
                                                break;
                                            }
                                        }
                                    }
                                } catch (Throwable ignored) {
                                }
                                l0.countDown();
                            }
                        });
                        l0.await(3, TimeUnit.SECONDS);
                        if (!onDog[0]) {
                            // A reward popup (e.g. suerte after
                            // recoger) can cover the nursery text
                            // for a scan; give it a few chances to
                            // be handled instead of leaving at once.
                            if (++notDogRetries <= 3) {
                                Thread.sleep(1200);
                                continue;
                            }
                            if (!lastBase.isEmpty()) {
                                ErrorLog.log("guarderia",
                                        "salio de la Guarderia tras "
                                        + lastBase
                                        + "; sesion terminada");
                            }
                            break;
                        }

                        notDogRetries = 0;
                        // Labels that used up their budget are skipped,
                        // not a reason to end the whole session: feeding
                        // may repeat (goal "Alimenta 3 veces"), collecting
                        // a couple of times, the rest once or twice.
                        final Set<String> capped = new HashSet<>();
                        for (Map.Entry<String, Integer> e
                                : labelCounts.entrySet()) {
                            String k = e.getKey();
                            // Feed repeats to the goal; each collect
                            // tile once; popups/claims a couple.
                            int cap = "alimenta".equals(k) ? 4
                                    : "alimenta ahora".equals(k) ? 2
                                    : "cerrar".equals(k) ? 3
                                    : "reclamar".equals(k) ? 2
                                    : "entendido".equals(k) ? 2
                                    : 1;
                            if (e.getValue() >= cap) capped.add(k);
                        }
                        if (feedNoEffect >= 2 || goalCompleteSeen) {
                            capped.add("alimenta");
                        }
                        String label = "";
                        final View[] btn = {null};
                        final CountDownLatch l2 = new CountDownLatch(1);
                        main.post(new Runnable() {
                            public void run() {
                                try {
                                    btn[0] = findDogButtonMain(capped);
                                } catch (Throwable ignored) {
                                }
                                l2.countDown();
                            }
                        });
                        l2.await(3, TimeUnit.SECONDS);
                        if (btn[0] != null && !clickedViews.contains(btn[0])) {
                            label = String.valueOf(btn[0].getTag(7712403));
                            final View b = btn[0];
                            final boolean[] ok = {false};
                            final CountDownLatch l3 = new CountDownLatch(1);
                            main.post(new Runnable() {
                                public void run() {
                                    try {
                                        ok[0] = b.performClick();
                                    } catch (Throwable ignored) {
                                    }
                                    l3.countDown();
                                }
                            });
                            l3.await(3, TimeUnit.SECONDS);
                            if (!ok[0]) break;
                            clickedViews.add(b);
                        } else {
                            String result = clickWebDogButton(capped);
                            if (result.startsWith("stop:")) {
                                ErrorLog.log("guarderia", "detenida: "
                                        + result.substring(5));
                                break;
                            }
                            if (result.startsWith("loading:")) {
                                // H5 still rendering (loading-dog):
                                // wait inside this session instead of
                                // ending it and re-entering blindly.
                                if (++noneRetries <= 8) {
                                    Thread.sleep(1400);
                                    continue;
                                }
                                ErrorLog.log("guarderia",
                                        "la Guarderia no termino de "
                                        + "cargar (" + result + ")");
                                break;
                            }
                            if (!result.startsWith("ok:")) {
                                // Page may still be rendering: retry a
                                // few times before giving up, and keep
                                // the DOM/canvas counts in the log.
                                if (++noneRetries <= 3) {
                                    Thread.sleep(1400);
                                    continue;
                                }
                                ErrorLog.log("guarderia", "sin botones de "
                                        + "cuidado visibles (" + result
                                        + "); puede ser canvas/H5 sin botones");
                                break;
                            }
                            noneRetries = 0;
                            label = norm(result.substring(3));
                            if (dogDenyLabel(label)) break;
                            String before = "";
                            String webBase = "";
                            int bar = label.indexOf('|');
                            if (bar >= 0) {
                                String rest = label.substring(bar + 1);
                                label = label.substring(0, bar);
                                String[] parts = rest.split("\\|");
                                before = parts.length > 0 ? parts[0] : "";
                                for (String part : parts) {
                                    if (part.startsWith("top=")
                                            || part.startsWith("score=")) {
                                        ErrorLog.log("guarderia", "toque en "
                                                + part + " (" + label + ")");
                                    } else if (part.startsWith("base=")) {
                                        webBase = part.substring(5);
                                    }
                                }
                            }
                            // NOTE: coords are parsed from label
                            // below, so the base suffix is appended
                            // only after parsing. Appending it first
                            // (dev.10) made yPct unparseable, ended
                            // the session with 0 actions and never
                            // tapped or verified anything.
                            // Real native tap at the located point;
                            // DOM click() never fed the puppy.
                            int at = label.lastIndexOf('@');
                            int comma = at >= 0
                                    ? label.indexOf(',', at) : -1;
                            if (at < 0 || comma < 0) break;
                            int xPct;
                            int yPct;
                            try {
                                xPct = Integer.parseInt(
                                        label.substring(at + 1, comma));
                                yPct = Integer.parseInt(
                                        label.substring(comma + 1));
                            } catch (Throwable t) {
                                break;
                            }
                            if (!webBase.isEmpty()) {
                                label = label + "\u0001" + webBase;
                            }
                            if (!tapDogWebView(xPct, yPct)) {
                                ErrorLog.log("guarderia",
                                        "sin WebView para tocar, se detiene");
                                break;
                            }
                            if (!before.isEmpty()) {
                                // Verify every act, not just feeding:
                                // goal/sack, Recoger badges left and
                                // which popup is still up.
                                Thread.sleep(1600);
                                String after = dogStateWeb();
                                String afterState = after.split(" ")[0];
                                String shown = label.split("\u0001")[0];
                                ErrorLog.log("guarderia", shown + " "
                                        + before + " -> " + after
                                        + (afterState.equals(before)
                                                ? " (sin cambio visible)"
                                                : ""));
                                if (before.contains("meta=completa")
                                        || afterState.contains(
                                                "meta=completa")) {
                                    goalCompleteSeen = true;
                                } else if (afterState.matches(
                                        ".*meta=[0-9]+/[0-9]+.*")) {
                                    // Goal restarted (e.g. 0/4 after
                                    // collecting): feeding counts again.
                                    goalCompleteSeen = false;
                                }
                                if (afterState.equals(before)
                                        && (shown.contains("recoger")
                                                || shown.contains(
                                                        "obtener")
                                                || shown.contains(
                                                        "encontre")
                                                || shown.contains(
                                                        "conejo"))) {
                                    collectNoEffect++;
                                }
                                if ("alimenta".equals(
                                        dogBaseLabel(shown))) {
                                    if (afterState.equals(before)) {
                                        if (++feedNoEffect >= 2) {
                                            // Stop feeding, but keep
                                            // collecting what is left
                                            // instead of ending here.
                                            ErrorLog.log("guarderia",
                                                    "sin efecto al "
                                                    + "alimentar; sigue "
                                                    + "con recoger");
                                        }
                                    } else {
                                        feedNoEffect = 0;
                                    }
                                }
                            }
                        }
                        taps++;
                        if (collectNoEffect >= 3) {
                            ErrorLog.log("guarderia",
                                    "recoger sin efecto 3 veces; "
                                    + "sesion terminada");
                            String[] doneParts = label.split("\u0001");
                            lastBase = doneParts.length > 1
                                    ? doneParts[1]
                                    : dogBaseLabel(doneParts[0]);
                            Integer prevDone =
                                    labelCounts.get(lastBase);
                            labelCounts.put(lastBase, prevDone == null
                                    ? 1 : prevDone + 1);
                            ErrorLog.log("guarderia",
                                    "accion: " + doneParts[0]);
                            break;
                        }
                        String[] labelParts = label.split("\u0001");
                        String base = labelParts.length > 1
                                ? labelParts[1]
                                : dogBaseLabel(labelParts[0]);
                        lastBase = base;
                        Integer prev = labelCounts.get(base);
                        labelCounts.put(base, prev == null ? 1 : prev + 1);
                        ErrorLog.log("guarderia",
                                "accion: " + labelParts[0]);
                        Thread.sleep(1700 + rnd.nextInt(1300));
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "dog nursery fail", t);
                    ErrorLog.log("error", "guarderia: "
                            + t.getClass().getSimpleName());
                } finally {
                    dogRunning = false;
                    // One session per entry: no re-entry taps after
                    // it ends until she leaves and comes back.
                    dogDoneEntry = true;
                    ErrorLog.log("guarderia", "sesion terminada, acciones: " + taps);
                    if (taps > 0) {
                        toast(t("Guardería: " + taps + " cuidado(s) en esta sesión",
                                "Dog nursery: " + taps + " care action(s) this session"),
                                false, TOAST_DOG_NURSERY);
                    }
                }
            }
        }).start();
    }
}
