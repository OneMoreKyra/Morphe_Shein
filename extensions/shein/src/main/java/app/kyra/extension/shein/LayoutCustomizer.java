package app.kyra.extension.shein;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * "Customize home and profile", One UI style: the user hides and
 * reorders the sections of SHEIN's home and profile screens.
 *
 * The editor works on a real capture of the user's own app (their
 * account, their sections), never on a preset picture. The capture is
 * taken while SHEIN is in the foreground on the home/profile tab and
 * is stored only in the app's private storage; it never leaves the
 * phone. Sections are detected as the big blocks of the screen's
 * scrolling container, labelled by their first visible text (with a
 * small catalog of known profile anchors), and the same detection is
 * used to capture and to apply, so the keys match.
 *
 * Applying a saved layout: hidden sections are collapsed, single
 * buttons inside a section can be hidden on their own, and the order
 * is applied by really reordering the children when they share a
 * LinearLayout parent, or by a visual translation permutation when
 * the parent is a RecyclerView (whose children must not be moved by
 * hand). Hidden views keep their identity while collapsed, transient
 * detection failures never restore them (that was the flicker while
 * scrolling), recycled holders are re-hidden as soon as they attach,
 * and everything is restored when the feature is turned off or the
 * user really leaves the screen.
 *
 * Two extra switches live here too, home/profile only: hide the
 * link/verify your email or phone banner at the top, and hide the
 * promoted products under the profile shortcuts and sponsored rows
 * on home. Search and category results are never touched.
 */
@SuppressWarnings("unused")
final class LayoutCustomizer {

    static final String SCREEN_HOME = "home";
    static final String SCREEN_PROFILE = "profile";

    private static final String TAG = "MorpheShein";
    private static final long AUTO_CAPTURE_TIMEOUT_MS = 10000L;
    private static final long AUTO_CAPTURE_POLL_MS = 350L;
    private static final long AUTO_CAPTURE_SETTLE_MS = 450L;
    private static final Handler main = new Handler(Looper.getMainLooper());

    /** One button/card inside a section, hideable on its own. */
    static final class Item {
        String key;
        String label;
        View view;
        int left;
        int top;
        int right;
        int bottom;
    }

    /** One detected section of the home/profile screen. */
    static final class Section {
        String key;
        String label;
        final List<View> views = new ArrayList<>();
        final List<Item> items = new ArrayList<>();
        int left;
        int top;
        int right;
        int bottom;

        int height() {
            return Math.max(0, bottom - top);
        }
    }

    /** Original state of a view we hid or moved, to restore it exactly. */
    private static final class Original {
        int visibility;
        int layoutHeight;
        int measuredWidth;
        int measuredHeight;
        float translationY;
        float alpha = 1f;
        int marginLeft;
        int marginTop;
        int marginRight;
        int marginBottom;
        int padLeft;
        int padTop;
        int padRight;
        int padBottom;
        int minHeight;
        String key;
        boolean hiddenByUs;
    }

    private static final Map<View, Original> modified =
            Collections.synchronizedMap(new WeakHashMap<View, Original>());
    private static final Map<String, Long> lastCaptureAt = new HashMap<>();
    private static final Map<String, String> lastCaptureSignature = new HashMap<>();
    private static final Map<String, List<Section>> webSections = new HashMap<>();
    private static final Map<String, Long> webSectionsAt = new HashMap<>();
    private static long lastWebRequestAt;
    private static long lastWebApplyAt;
    private static String lastAppliedSignature = "";
    private static final Map<View, Boolean> guarded =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());
    private static final Map<View, Boolean> hierarchyWatched =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());
    private static String lastScreen;
    private static int nullScreenScans;
    private static boolean applying;
    private static boolean fastReapplyPending;
    private static long lastFastReapplyAt;
    private static WeakReference<Activity> lastActivity =
            new WeakReference<>(null);
    private static WeakReference<View> lastDecor = new WeakReference<>(null);
    // Profile promoted feed removed at adapter-data level (see
    // neutralizeProfileFeed): removed items kept for exact restore.
    private static final Map<Object, List<Object[]>> removedFeedItems =
            Collections.synchronizedMap(
                    new WeakHashMap<Object, List<Object[]>>());
    private static final Map<View, Boolean> feedScrollCleared =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());
    private static String lastFeedLog = "";
    // Dynamic profile engine (dev.13): every list on the tab is
    // observed and its items classified by runtime behaviour, not
    // by adapter/class names chosen once. SHEIN rebuilds and
    // renames things between refreshes; behaviour (price + big
    // image card, promo banner, functional floor, icon chip) is
    // what stays recognisable.
    private static final Map<View, Boolean> dynamicWatched =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());
    private static boolean dynamicApplying;
    private static boolean dynamicPending;
    private static long lastDynamicAt;
    private static volatile boolean captureInFlight;
    private static volatile long captureStartedAt;

    // On-demand auto-capture state (triggered when a capture is missing).
    private static String pendingScreen;
    private static long pendingDeadline;
    private static int pendingTabClicks;
    private static long pendingLastTabClickAt;
    private static boolean pendingScrollResetTried;
    private static long pendingMatchedAt;
    private static boolean pendingSawMainTabs;
    private static boolean pendingLoopScheduled;
    private static String lastAutoReason = "timeout";

    private LayoutCustomizer() {
    }

    // ---------- saved layout / capture storage ----------

    private static SharedPreferences prefs() {
        return SheinExtension.prefs();
    }

    static File captureFile(Context context, String screen) {
        return new File(context.getFilesDir(),
                "morphe_shein_capture_" + screen + ".png");
    }

    static boolean hasValidCapture(Context context, String screen) {
        File file = captureFile(context, screen);
        return file.exists() && file.length() > 0
                && !capturedSections(screen).isEmpty();
    }

    static void clearCapture(Context context, String screen) {
        try {
            File file = captureFile(context, screen);
            if (file.exists()) file.delete();
        } catch (Throwable ignored) {
        }
        SharedPreferences p = prefs();
        if (p != null) {
            p.edit()
                    .remove("capture_" + screen + "_sections")
                    .remove("capture_" + screen + "_width")
                    .remove("capture_" + screen + "_height")
                    .apply();
        }
        lastCaptureSignature.remove(screen);
        lastCaptureAt.remove(screen);
    }

    static List<String> savedOrder(String screen) {
        return readKeys("layout_" + screen + "_order");
    }

    static Set<String> savedHidden(String screen) {
        return new HashSet<>(readKeys("layout_" + screen + "_hidden"));
    }

    /** Hidden single items, as "sectionKey/itemKey". */
    static Set<String> savedHiddenItems(String screen) {
        return new HashSet<>(readKeys("layout_" + screen + "_hidden_items"));
    }

    private static List<String> readKeys(String prefKey) {
        List<String> out = new ArrayList<>();
        SharedPreferences p = prefs();
        if (p == null) return out;
        String raw = p.getString(prefKey, "");
        if (raw == null || raw.isEmpty()) return out;
        for (String key : raw.split("\n")) {
            if (!key.trim().isEmpty()) out.add(key.trim());
        }
        return out;
    }

    static void saveLayout(String screen, List<String> order, Set<String> hidden) {
        saveLayout(screen, order, hidden, savedHiddenItems(screen));
    }

    static void saveLayout(String screen, List<String> order,
                           Set<String> hidden, Set<String> hiddenItems) {
        SharedPreferences p = prefs();
        if (p == null) return;
        p.edit()
                .putString("layout_" + screen + "_order", joinKeys(order))
                .putString("layout_" + screen + "_hidden",
                        joinKeys(new ArrayList<>(hidden)))
                .putString("layout_" + screen + "_hidden_items",
                        joinKeys(new ArrayList<>(hiddenItems)))
                .apply();
        lastAppliedSignature = "";
        ErrorLog.log("editor", "diseno guardado (" + screen + "): "
                + hidden.size() + " secciones ocultas, "
                + hiddenItems.size() + " elementos ocultos");
    }

    static void resetLayout(String screen) {
        SharedPreferences p = prefs();
        if (p == null) return;
        p.edit()
                .remove("layout_" + screen + "_order")
                .remove("layout_" + screen + "_hidden")
                .remove("layout_" + screen + "_hidden_items")
                .apply();
        lastAppliedSignature = "";
        restoreAllModified();
    }

    private static String joinKeys(List<String> keys) {
        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(key);
        }
        return sb.toString();
    }

    /** Sections stored with the capture, in capture order. */
    static List<Section> capturedSections(String screen) {
        List<Section> out = new ArrayList<>();
        SharedPreferences p = prefs();
        if (p == null) return out;
        String raw = p.getString("capture_" + screen + "_sections", "");
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            String[] parts = line.split("\t", -1);
            if (parts.length < 6) continue;
            try {
                Section s = new Section();
                s.key = parts[0];
                s.label = parts[1];
                s.left = Integer.parseInt(parts[2]);
                s.top = Integer.parseInt(parts[3]);
                s.right = Integer.parseInt(parts[4]);
                s.bottom = Integer.parseInt(parts[5]);
                if (parts.length >= 7) parseCapturedItems(s, parts[6]);
                if (s.height() > 0 && s.right > s.left) out.add(s);
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static void parseCapturedItems(Section section, String raw) {
        if (raw == null || raw.isEmpty()) return;
        for (String entry : raw.split(";")) {
            String[] f = entry.split("~", -1);
            if (f.length < 6) continue;
            try {
                Item item = new Item();
                item.key = f[0];
                item.label = f[1];
                item.left = Integer.parseInt(f[2]);
                item.top = Integer.parseInt(f[3]);
                item.right = Integer.parseInt(f[4]);
                item.bottom = Integer.parseInt(f[5]);
                if (!item.key.isEmpty() && item.right > item.left
                        && item.bottom > item.top) {
                    section.items.add(item);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static String encodeItems(List<Item> items) {
        StringBuilder sb = new StringBuilder();
        for (Item item : items) {
            if (sb.length() > 0) sb.append(';');
            sb.append(item.key).append('~')
                    .append(item.label.replace('~', ' ')
                            .replace(';', ' ').replace('\t', ' ')
                            .replace('\n', ' '))
                    .append('~').append(item.left)
                    .append('~').append(item.top)
                    .append('~').append(item.right)
                    .append('~').append(item.bottom);
        }
        return sb.toString();
    }

    private static void storeCaptureMeta(String screen, List<Section> sections,
                                         int captureWidth, int captureHeight) {
        SharedPreferences p = prefs();
        if (p == null) return;
        StringBuilder sb = new StringBuilder();
        for (Section s : sections) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(s.key).append('\t')
                    .append(s.label.replace('\t', ' ').replace('\n', ' '))
                    .append('\t').append(s.left)
                    .append('\t').append(s.top)
                    .append('\t').append(s.right)
                    .append('\t').append(s.bottom)
                    .append('\t').append(encodeItems(s.items));
        }
        p.edit()
                .putString("capture_" + screen + "_sections", sb.toString())
                .putInt("capture_" + screen + "_width", captureWidth)
                .putInt("capture_" + screen + "_height", captureHeight)
                .apply();
    }

    // ---------- entry point from the scan loop ----------

    /**
     * Called on every scan while the customize feature is patched in.
     * Detects the home/profile screen, applies the saved layout when
     * its switch is on, and refreshes the real capture when needed.
     */
    static boolean isProfileScreen(Activity a, View decor) {
        try {
            return SCREEN_PROFILE.equals(detectScreen(a, decor));
        } catch (Throwable t) {
            return false;
        }
    }

    static void handle(Activity activity, View decor) {
        // One reconciliation pass at a time: listeners, the scan
        // loop and fast-reapply used to mutate the same screen
        // concurrently, so the result depended on who ran last.
        if (applying) return;
        applying = true;
        try {
            // While an explicit auto-capture is running, let its fast loop
            // manage tab selection, restore, and capture without racing.
            if (pendingScreen != null) return;
            lastActivity = new WeakReference<>(activity);
            lastDecor = new WeakReference<>(decor);
            String screen = detectScreen(activity, decor);
            if (screen == null) {
                if (!SheinExtension.isMainTabsActivity(activity)) {
                    // Really left the main tabs: never leave a recycled
                    // view hidden or moved on some other screen.
                    nullScreenScans = 0;
                    lastScreen = null;
                    if (!modified.isEmpty()) restoreAllModified();
                    return;
                }
                // Still on the main tabs but the tab was not recognised
                // this scan. While scrolling, the anchor texts slide
                // off screen and detection fails for a scan or two;
                // restoring then and re-hiding on the next scan was
                // the constant flicker. Only restore after several
                // consecutive misses (a real tab change to a screen we
                // do not customize), never on a transient failure.
                if (!modified.isEmpty() && ++nullScreenScans >= 4) {
                    nullScreenScans = 0;
                    lastScreen = null;
                    restoreAllModified();
                }
                return;
            }
            nullScreenScans = 0;
            lastScreen = screen;
            watchHierarchy(decor);

            List<Section> sections = detectSections(screen, decor);
            boolean web = false;
            if (sections.size() < 2) {
                // The home tab can be an H5/WebView page: its sections
                // only exist in the DOM, so ask the page itself.
                requestWebSections(screen, decor);
                List<Section> fromWeb = freshWebSections(screen);
                if (fromWeb != null && fromWeb.size() >= 2) {
                    sections = fromWeb;
                    web = true;
                }
            }

            boolean customizePatched = (SheinExtension.featuresMask()
                    & SheinExtension.FEATURE_CUSTOMIZE) != 0;
            if (sections.size() >= 2) {
                boolean enabled = SCREEN_PROFILE.equals(screen)
                        ? SheinExtension.pref("profileCustom", true)
                        : SheinExtension.pref("cleanerHome", true);
                if (customizePatched && enabled) {
                    if (web) {
                        applyWebLayout(screen, decor);
                    } else {
                        applyLayout(screen, sections);
                    }
                } else if (!modified.isEmpty()) {
                    restoreLayoutModified();
                }
            }
            // Extra switches run even when no layout is saved and even
            // if section detection is having a bad scan: the email
            // banner lives outside the scrolling container.
            applyExtras(screen, decor, web ? null : sections);
            if (web) applyWebExtras(screen, decor);
            if (customizePatched && sections.size() >= 2) {
                maybeCapture(activity, decor, screen, sections);
            }
        } catch (Throwable t) {
            ErrorLog.log("perfil", "reconciliacion fallo: "
                    + t.getClass().getSimpleName());
            Log.w(TAG, "customize fail", t);
        } finally {
            applying = false;
        }
    }

    /** True when an extra switch may run: its own patch or Customize. */
    private static boolean extraPatched(int feature) {
        int mask = SheinExtension.featuresMask();
        return (mask & feature) != 0
                || (mask & SheinExtension.FEATURE_CUSTOMIZE) != 0;
    }

    static boolean hideEmailBannerOn() {
        return extraPatched(SheinExtension.FEATURE_HIDE_EMAIL_BANNER)
                && SheinExtension.pref("hideEmailBanner", true);
    }

    static boolean hidePromotedOn() {
        return extraPatched(SheinExtension.FEATURE_HIDE_PROMOTED)
                && SheinExtension.pref("hidePromotedProducts", false);
    }

    // ---------- extra switches: email banner + promoted products ----------

    /**
     * Hides the top link/verify email-or-phone banner and, when its
     * switch is on, the promoted product rows. Only ever called on
     * the detected home/profile screens, so search, category and
     * account screens the user opened on purpose are never touched.
     * Views we hid for these switches carry an "extra:" key and are
     * reconciled every scan: restored as soon as they stop matching
     * or the switch goes off.
     */
    private static void applyExtras(String screen, View decor,
                                    List<Section> sections) {
        Map<View, String> desired = new LinkedHashMap<>();
        if (hideEmailBannerOn()) {
            View banner = findEmailBanner(decor);
            if (banner != null) desired.put(banner, "extra:email_banner");
        }
        if (SCREEN_PROFILE.equals(screen)) {
            // The profile grid is an endless feed inside the same
            // RecyclerView as the sections: hiding its holders made
            // the list bind more, paginate and refresh forever
            // (Kyra's dev.8 log: elementos 2,4,6,8,10...). Remove
            // the feed from the adapter data instead, and put it
            // back when the switch goes off.
            if (hidePromotedOn()) {
                neutralizeProfileFeed(decor);
            } else {
                restoreProfileFeed(decor);
            }
        }
        if (hidePromotedOn() && sections != null
                && !SCREEN_PROFILE.equals(screen)) {
            for (Section section : promotedSections(screen, sections)) {
                List<Item> sponsoredItems = new ArrayList<>();
                for (Item item : section.items) {
                    if (item.view != null
                            && isSponsoredText(visibleText(item.view))) {
                        sponsoredItems.add(item);
                    }
                }
                if (!sponsoredItems.isEmpty()
                        && sponsoredItems.size() < section.items.size()) {
                    // Only the sponsored cards in the row, not the
                    // whole row with its organic neighbours.
                    for (Item item : sponsoredItems) {
                        desired.put(item.view, "extra:promoted:"
                                + section.key + "/" + item.key);
                    }
                    continue;
                }
                for (View view : section.views) {
                    if (!desired.containsKey(view)) {
                        desired.put(view, "extra:promoted:" + section.key);
                    }
                }
            }
        }
        // Restore extra-hidden views that no longer match. Promoted
        // feed holders are sticky while the switch is on: a holder
        // that scrolled off or was not re-detected this scan keeps
        // its record, otherwise restore/hide fought the adapter on
        // every scan and the profile refreshed endlessly. It is
        // given back only when the switch goes off or the holder
        // now shows functional content (per-view guard).
        List<View> stale = new ArrayList<>();
        synchronized (modified) {
            for (Map.Entry<View, Original> entry : modified.entrySet()) {
                String key = entry.getValue().key;
                if (key == null || !key.startsWith("extra:")
                        || desired.containsKey(entry.getKey())) {
                    continue;
                }
                if (key.startsWith("extra:promoted:")
                        && hidePromotedOn()
                        && SCREEN_PROFILE.equals(screen)) {
                    continue;
                }
                stale.add(entry.getKey());
            }
        }
        for (View view : stale) restoreView(view);
        // Hide the current matches (whole container, not just text).
        for (Map.Entry<View, String> entry : desired.entrySet()) {
            View view = entry.getKey();
            Original existing = modified.get(view);
            if (existing != null && existing.hiddenByUs
                    && view.getVisibility() == View.GONE) {
                continue;
            }
            if (existing != null && existing.hiddenByUs
                    && existing.key != null
                    && !existing.key.startsWith("extra:")) {
                // Already hidden as a section/item by the layout.
                continue;
            }
            hideView(view, entry.getValue());
        }
        int promotedHidden = 0;
        synchronized (modified) {
            for (Original original : modified.values()) {
                if (original.key != null
                        && original.key.startsWith("extra:promoted:")
                        && original.hiddenByUs) {
                    promotedHidden++;
                }
            }
        }
        if (promotedHidden > 0
                && !SCREEN_PROFILE.equals(screen)) {
            ErrorLog.log("promocionados", "parrilla oculta en "
                    + screen + ", elementos: " + promotedHidden);
        }
    }

    private static boolean isEmailBannerText(String text) {
        if (text == null || text.isEmpty()) return false;
        if (text.contains("correo electronico verificado")
                || text.contains("verified email")
                || text.contains("puntos por correo")
                || text.contains("points for verifying")
                || text.contains("vincula tu correo")
                || text.contains("vincular correo")
                || text.contains("vincula tu telefono")
                || text.contains("vincular telefono")
                || text.contains("link your email")
                || text.contains("link your phone")) {
            return true;
        }
        boolean contact = text.contains("correo") || text.contains("email")
                || text.contains("telefono") || text.contains("phone");
        boolean lure = text.contains("puntos") || text.contains("points")
                || text.contains("promocion") || text.contains("promotion")
                || text.contains("ofertas") || text.contains("offers");
        boolean ask = text.contains("verific") || text.contains("vincul")
                || text.contains("link") || text.contains("recibe")
                || text.contains("get ");
        return contact && lure && ask && text.length() < 160;
    }

    /** The whole banner container holding the email/phone prompt. */
    private static View findEmailBanner(View decor) {
        float density = decor.getResources().getDisplayMetrics().density;
        List<View> all = new ArrayList<>();
        collectVisibleViews(decor, decor, all);
        for (View x : all) {
            if (!(x instanceof TextView)) continue;
            CharSequence t = ((TextView) x).getText();
            if (t == null || !isEmailBannerText(SheinExtension.norm(
                    t.toString()))) {
                continue;
            }
            View target = x;
            View cur = x.getParent() instanceof View
                    ? (View) x.getParent() : null;
            for (int i = 0; i < 5 && cur != null && cur != decor; i++) {
                Original original = modified.get(cur);
                int curHeight = cur.getHeight() > 0 ? cur.getHeight()
                        : original != null ? original.measuredHeight : 0;
                int curWidth = cur.getWidth() > 0 ? cur.getWidth()
                        : original != null ? original.measuredWidth : 0;
                if (curHeight <= 0
                        || curHeight > 96 * density
                        || curWidth < decor.getWidth() * 0.6f) {
                    break;
                }
                String curText = visibleText(cur);
                if (curText.contains("mis pedidos")
                        || curText.contains("mi perfil")
                        || curText.contains("lista de deseos")
                        || curText.length() > 200) {
                    break;
                }
                target = cur;
                cur = cur.getParent() instanceof View
                        ? (View) cur.getParent() : null;
            }
            if (target != decor) return target;
        }
        return null;
    }

    private static boolean isSponsoredText(String text) {
        return text.contains("patrocinado") || text.contains("sponsored")
                || text.contains("promocionado")
                || text.contains("publicidad");
    }

    private static boolean isProductLike(String text) {
        return text.contains("$") || text.contains("mxn")
                || text.contains("marca ") || isSponsoredText(text);
    }

    /** Text of a functional profile section, never promoted feed. */
    private static boolean isFunctionalProfileText(String text) {
        return text.contains("mis pedidos") || text.contains("my orders")
                || text.contains("servicio al cliente")
                || text.contains("customer service")
                || text.contains("lista de deseos")
                || text.contains("wishlist")
                || text.contains("tarjeta de regalo")
                || text.contains("gift card")
                || text.contains("check in diario");
    }

    /**
     * Promoted rows to hide: sponsored-labelled sections anywhere on
     * home/profile, plus on profile the product grid below the
     * wishlist/history row. Known profile sections are never taken.
     */
    private static List<Section> promotedSections(String screen,
                                                  List<Section> sections) {
        List<Section> out = new ArrayList<>();
        boolean afterWishlist = false;
        for (Section section : sections) {
            String text = "";
            for (View v : section.views) text += visibleText(v) + " ";
            boolean known = "wallet_row".equals(section.key)
                    || "orders".equals(section.key)
                    || "services".equals(section.key)
                    || "game_card".equals(section.key)
                    || "saver_club".equals(section.key)
                    || "email_points".equals(section.key)
                    || "wishlist".equals(section.key);
            if ("wishlist".equals(section.key)) {
                afterWishlist = true;
                continue;
            }
            if (known) continue;
            if (isSponsoredText(text)) {
                out.add(section);
            } else if (SCREEN_PROFILE.equals(screen)
                    && isProductLike(text)
                    && !isFunctionalProfileText(text)) {
                // The whole product grid under the profile shortcuts,
                // not only while the wishlist row happens to be on
                // screen: requiring afterWishlist meant scrolling the
                // wishlist off restored the grid and scrolling back
                // hid it again, refreshing the list in a loop.
                out.add(section);
            } else if (SCREEN_PROFILE.equals(screen) && afterWishlist
                    && (section.label == null
                            || section.label.isEmpty())) {
                out.add(section);
            }
        }
        return out;
    }


    // ---------- profile promoted feed: data-level removal ----------

    private static Object callNoArg(Object target, String name) {
        Class<?> cls = target.getClass();
        while (cls != null) {
            try {
                Method m = cls.getDeclaredMethod(name);
                m.setAccessible(true);
                return m.invoke(target);
            } catch (Throwable ignored) {
                cls = cls.getSuperclass();
            }
        }
        return null;
    }

    private static Object callOneArg(Object target, String name,
                                     Class<?> type, Object arg) {
        Class<?> cls = target.getClass();
        while (cls != null) {
            try {
                Method m = cls.getDeclaredMethod(name, type);
                m.setAccessible(true);
                return m.invoke(target, arg);
            } catch (Throwable ignored) {
                cls = cls.getSuperclass();
            }
        }
        return null;
    }

    /** Backing item list of an adapter, matched by item count. */
    private static List<?> adapterBackingList(Object adapter,
                                               int itemCount) {
        List<?> best = null;
        Class<?> cls = adapter.getClass();
        while (cls != null && !cls.getName().startsWith("androidx.")
                && !cls.getName().startsWith("android.")) {
            for (java.lang.reflect.Field f : cls.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(
                        f.getModifiers())) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object value = f.get(adapter);
                    if (value instanceof List) {
                        List<?> list = (List<?>) value;
                        if (list.size() == itemCount) return list;
                        if (best == null && list.size() > 0
                                && Math.abs(list.size() - itemCount) <= 2) {
                            best = list;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            cls = cls.getSuperclass();
        }
        return best;
    }

    /**
     * Removes the promoted product feed from the profile list data.
     * Root cause of dev.7/dev.8: the grid is an endless paginated
     * feed in the same RecyclerView as Cupones/Mis pedidos; hiding
     * holders (GONE/height 0) underfilled the viewport, so the list
     * bound more holders and the load-more trigger appended page
     * after page -- endless refresh, blank bands and products that
     * kept coming. Taking the feed items (and its load-more footer)
     * out of the adapter list, and clearing the list scroll
     * listeners that drive pagination, leaves a short stable list
     * ending at the functional sections. Removed items are kept
     * and reinserted when the switch goes off; re-entering the tab
     * also reloads SHEIN's own data. If the adapter shape is not
     * recognised, nothing is hidden holder-by-holder (that is what
     * caused the loop) and the log says why.
     */
    /**
     * The profile screen (MainMeFragmentUI in 15.0.1) is one main
     * RecyclerView (MeBaseRecyclerView) holding header, sections and
     * the promoted feed, inside the main-tabs pager. The generic
     * scroll-container picker returned something else (its score
     * favoured a bigger wrapper), so dev.9 logged "sin lista
     * principal en perfil" and never removed the feed. Pick the
     * RecyclerView that actually holds profile sections/feed
     * holders, and log every candidate once so the Errors log shows
     * the real structure if this still misses.
     */
    /**
     * APK 15.0.1 structure (verified in classes2.dex): the profile
     * is MainMeFragmentUI with ONE main RecyclerView whose adapter
     * is MainMeFragmentAdapter (MultiItemTypeAdapter, data list in
     * field z). MainMeViewModel.assemMainMeData() rebuilds that
     * list on every data refresh: member card, spacing, floor
     * modules (Cupones/Mis pedidos/Check in...), then
     * getRecommendData() = FeedsHeader free-shipping CCCContent +
     * RecommendComponentProvider goods (CCCContent cards), then a
     * spacing footer. The MeDynamicServiceAdapter list dev.10
     * emptied is only the nested icon-chip strip (96%x8%), which
     * is why nothing visibly changed and items bounced 4<->8.
     * So: pick the RecyclerView by its exact adapter class, drop
     * feed items by their exact item classes, and re-drop them on
     * every scan/layout pass because assemMainMeData() re-adds
     * them whenever SHEIN refreshes profile data.
     */
    private static boolean isFeedItem(Object item) {
        if (item == null) return false;
        String cls = item.getClass().getName();
        return cls.equals("com.zzkko.si_ccc.domain.CCCContent")
                || cls.equals("com.shein.me.ui.domain.FeedsHeader")
                || cls.startsWith("com.zzkko.si_ccc.")
                || cls.startsWith("com.zzkko.si_goods_recommend.");
    }

    /** Functional profile item (floor/header), never feed. */
    private static boolean isFunctionalItem(Object item) {
        if (item == null || isFeedItem(item)) return false;
        String cls = item.getClass().getName();
        return cls.startsWith("com.shein.me.");
    }

    /**
     * Adapter/backing-list pairs, recursing into wrapper adapters
     * (ConcatAdapter-style fields holding sub-adapters). dev.11
     * looked only for an adapter literally named
     * MainMeFragmentAdapter; Kyra's log showed it never appears
     * under that name at runtime (the main list showed up as
     * RecyclerViewImpl with an adapter starting "Go..."), so the
     * main list is now identified by its content instead.
     */
    private static void collectAdapterPairs(Object adapter, int depth,
            List<Object[]> out, java.util.Set<Object> seen) {
        if (adapter == null || depth > 2 || !seen.add(adapter)) return;
        Object countObj = callNoArg(adapter, "getItemCount");
        int items = countObj instanceof Integer ? (Integer) countObj : -1;
        List<?> backing = adapterBackingList(adapter, items);
        if (backing != null && !backing.isEmpty()) {
            out.add(new Object[]{adapter, backing});
        }
        Class<?> cls = adapter.getClass();
        while (cls != null && !cls.getName().startsWith("android.")) {
            for (java.lang.reflect.Field f : cls.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object value = f.get(adapter);
                    if (value instanceof List) {
                        for (Object o : (List<?>) value) {
                            if (o != null && o.getClass().getName()
                                    .contains("Adapter")) {
                                collectAdapterPairs(o, depth + 1, out, seen);
                            }
                        }
                    } else if (value != null && value.getClass().getName()
                            .contains("Adapter")) {
                        collectAdapterPairs(value, depth + 1, out, seen);
                    }
                } catch (Throwable ignored) {
                }
            }
            cls = cls.getSuperclass();
        }
    }

    // ---------- dynamic profile engine ----------
    // Kyra, 2026-12-26: "Deja de hacerlo estatico, probablemente
    // todo en la app se maneje dinamicamente asi que haz que el
    // parche sea dinamico igual". She is right: dev.6-dev.12 chased
    // adapter names, item classes and one chosen list, and the app
    // moved every time (dev.12 picked the icon-chip strip and
    // declared the feed removed while the real list sat untouched).
    // Now every list that appears on the profile tab is observed,
    // every item/holder is classified by what it does at runtime,
    // and product/banner items are removed wherever they appear,
    // every time the data is repositioned. Known class names are
    // one signal among several, never the only one.

    private static final int CLS_OTRO = 0;
    private static final int CLS_PRODUCTO = 1;
    private static final int CLS_BANNER = 2;
    private static final int CLS_FUNCIONAL = 3;
    private static final int CLS_CHIP = 4;

    private static boolean hasMethod(Object target, String name) {
        Class<?> cls = target.getClass();
        while (cls != null) {
            try {
                cls.getDeclaredMethod(name);
                return true;
            } catch (Throwable ignored) {
                cls = cls.getSuperclass();
            }
        }
        return false;
    }

    /** Every adapter-backed list currently on screen, by behaviour. */
    private static List<ViewGroup> collectDynamicLists(View decor) {
        List<View> all = new ArrayList<>();
        collectVisibleViews(decor, decor, all);
        List<ViewGroup> out = new ArrayList<>();
        java.util.Set<View> seen = Collections.newSetFromMap(
                new java.util.IdentityHashMap<View, Boolean>());
        for (View v : all) {
            if (!(v instanceof ViewGroup) || !v.isShown()) continue;
            if (!seen.add(v)) continue;
            String cls = v.getClass().getName();
            boolean listLike = cls.contains("RecyclerView")
                    || cls.contains("ListView")
                    || cls.contains("GridView");
            if (!listLike && !hasMethod(v, "getChildAdapterPosition")) {
                continue;
            }
            if (callNoArg(v, "getAdapter") == null) continue;
            out.add((ViewGroup) v);
        }
        return out;
    }

    /**
     * Watches one list for data/layout changes so repositioned feed
     * and re-bound hidden holders are handled in the same visit,
     * not next scan. Throttled, re-entrancy guarded, and a no-op
     * when nothing classifies as product/banner, so it cannot loop.
     */
    private static void watchDynamicList(final ViewGroup list) {
        if (dynamicWatched.containsKey(list)) return;
        dynamicWatched.put(list, Boolean.TRUE);
        try {
            android.view.ViewTreeObserver vto = list.getViewTreeObserver();
            vto.addOnGlobalLayoutListener(
                    new android.view.ViewTreeObserver
                            .OnGlobalLayoutListener() {
                        public void onGlobalLayout() {
                            scheduleDynamicProfile();
                            scheduleFastReapply();
                        }
                    });
            vto.addOnScrollChangedListener(
                    new android.view.ViewTreeObserver
                            .OnScrollChangedListener() {
                        public void onScrollChanged() {
                            scheduleDynamicProfile();
                        }
                    });
        } catch (Throwable ignored) {
        }
    }

    private static void scheduleDynamicProfile() {
        if (dynamicApplying || dynamicPending) return;
        if (!SCREEN_PROFILE.equals(lastScreen) || !hidePromotedOn()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastDynamicAt < 300L) return;
        dynamicPending = true;
        main.postDelayed(new Runnable() {
            public void run() {
                dynamicPending = false;
                lastDynamicAt = System.currentTimeMillis();
                View decor = lastDecor.get();
                if (decor == null || !decor.isAttachedToWindow()) return;
                if (!SCREEN_PROFILE.equals(lastScreen)
                        || !hidePromotedOn()) {
                    return;
                }
                neutralizeProfileFeed(decor);
            }
        }, 120L);
    }

    private static boolean hasPriceSignal(String text) {
        return text.contains("$") || text.contains("mxn")
                || text.contains("\u20ac")
                || text.matches(".*[0-9]+\\s*%\\s*(dto|off|descuento).*");
    }

    private static boolean hasPromoSignal(String text) {
        return text.contains("dto") || text.contains("descuento")
                || text.contains("envio gratis")
                || text.contains("free shipping")
                || text.contains("no pares") || text.contains("regalo")
                || text.contains("oferta") || text.contains("promocion")
                || text.contains("patrocinado")
                || text.contains("sponsored")
                || text.contains("publicidad");
    }

    private static boolean isFunctionalAnchor(String text) {
        return isFunctionalProfileText(text)
                || text.contains("cupones") || text.contains("puntos")
                || text.contains("cartera") || text.contains("wallet")
                || text.contains("no pagado")
                || text.contains("procesando")
                || text.contains("enviado")
                || text.contains("devolucion")
                || text.contains("mi perfil")
                || text.contains("check in");
    }

    /** Big image inside a holder: product cards carry one. */
    private static boolean hasBigImage(View root, float density) {
        return bigImageCount(root, density) > 0;
    }

    private static int bigImageCount(View root, float density) {
        List<View> all = new ArrayList<>();
        collectVisibleViews(root, root, all);
        int n = 0;
        for (View v : all) {
            String cls = v.getClass().getName();
            if ((cls.contains("ImageView") || cls.contains("Fresco")
                    || cls.contains("Drawee"))
                    && v.getWidth() > 56 * density
                    && v.getHeight() > 56 * density) {
                n++;
            }
        }
        return n;
    }

    /**
     * A goods-cover carousel inside a holder (verified in the APK:
     * SUIGoodsCoverView is a ViewPager of product images inside ONE
     * card/floor, GoodsImageInfo items, no price text of its own).
     * dev.13 classified that nested pager list producto=0 and never
     * saw the floor that contains it as a product either.
     */
    private static boolean hasGoodsCover(View root) {
        List<View> all = new ArrayList<>();
        collectVisibleViews(root, root, all);
        for (View v : all) {
            String cls = v.getClass().getName();
            if (cls.contains("GoodsCover")
                    || cls.contains("si_goods_platform")) {
                return true;
            }
        }
        return false;
    }

    /** Classify a visible holder by shape, image and text. */
    private static int classifyHolder(View child, int listWidth,
                                      float density) {
        String text = visibleText(child);
        int w = child.getWidth();
        int h = child.getHeight();
        if (isFunctionalAnchor(text)) return CLS_FUNCIONAL;
        if (h > 0 && h <= 72 * density
                && (listWidth <= 0 || w <= listWidth * 0.45f)) {
            return CLS_CHIP;
        }
        if (h > 0 && h <= 56 * density) return CLS_CHIP;
        boolean price = hasPriceSignal(text);
        boolean promo = hasPromoSignal(text);
        boolean image = hasBigImage(child, density);
        boolean halfCard = listWidth > 0
                && w >= listWidth * 0.30f && w <= listWidth * 0.70f
                && h >= 100 * density;
        if (isSponsoredText(text)) return CLS_PRODUCTO;
        // Whole goods floor: full width, tall, carries a cover
        // carousel / several big images plus prices somewhere in
        // its text. That is the promoted grid as one floor item.
        if (image && (price || promo)
                && (hasGoodsCover(child)
                        || bigImageCount(child, density) >= 2)) {
            return CLS_PRODUCTO;
        }
        if (price && image) return CLS_PRODUCTO;
        if (halfCard && image && (price || promo)) return CLS_PRODUCTO;
        if (listWidth > 0 && w >= listWidth * 0.78f && promo
                && (h <= 220 * density || image)) {
            return CLS_BANNER;
        }
        if (halfCard && image && text.length() >= 8) {
            // Repeated half-width image cards under the functional
            // floors are the grid even when the price has not
            // rendered yet.
            return CLS_PRODUCTO;
        }
        return CLS_OTRO;
    }

    /** String/number field values of a data item, one level deep. */
    private static String itemFieldText(Object item) {
        StringBuilder sb = new StringBuilder();
        Class<?> cls = item.getClass();
        int scanned = 0;
        while (cls != null && !cls.getName().startsWith("android")
                && scanned < 60) {
            for (java.lang.reflect.Field f : cls.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(
                        f.getModifiers())) {
                    continue;
                }
                scanned++;
                try {
                    f.setAccessible(true);
                    Object value = f.get(item);
                    if (value instanceof CharSequence
                            || value instanceof Number) {
                        sb.append(' ').append(value);
                    }
                } catch (Throwable ignored) {
                }
            }
            cls = cls.getSuperclass();
        }
        return SheinExtension.norm(sb.toString());
    }

    /**
     * Classify a data item by its runtime signals: price, image
     * URL, promo copy, functional anchors, chip shape. Known feed
     * classes count as one strong signal, never the only one, so a
     * renamed feed still classifies by what it carries.
     */
    private static int classifyItem(Object item) {
        if (item == null) return CLS_OTRO;
        String cls = item.getClass().getName();
        String simple = item.getClass().getSimpleName();
        if (simple.contains("Chip")) return CLS_CHIP;
        String fields = itemFieldText(item);
        if (isFunctionalAnchor(fields)) return CLS_FUNCIONAL;
        int score = 0;
        if (isFeedItem(item)) score += 3;
        if (hasPriceSignal(fields)) score += 2;
        if (fields.contains("http")
                && (fields.contains(".jpg") || fields.contains(".png")
                        || fields.contains(".webp")
                        || fields.contains("image"))) {
            score += 2;
        }
        if (hasPromoSignal(fields)) score += 1;
        if (score >= 3) return CLS_PRODUCTO;
        if (score >= 1 && hasPromoSignal(fields)) return CLS_BANNER;
        return CLS_OTRO;
    }

    private static int holderPosition(ViewGroup list, View child,
                                      int fallback) {
        Object pos = callOneArg(list, "getChildAdapterPosition",
                View.class, child);
        if (pos instanceof Integer && (Integer) pos >= 0) {
            return (Integer) pos;
        }
        pos = callOneArg(list, "getChildLayoutPosition",
                View.class, child);
        if (pos instanceof Integer && (Integer) pos >= 0) {
            return (Integer) pos;
        }
        return fallback;
    }

    private static void clearPagination(ViewGroup list) {
        if (feedScrollCleared.containsKey(list)) return;
        feedScrollCleared.put(list, Boolean.TRUE);
        try {
            java.lang.reflect.Method m = list.getClass()
                    .getMethod("clearOnScrollListeners");
            m.invoke(list);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Dynamic promoted-feed removal: observe every list on the
     * profile tab, classify holders and data items by behaviour,
     * and remove product/banner items wherever they appear, each
     * time SHEIN repositions its data. Functional floors and icon
     * chips are never touched; pagination listeners are cleared on
     * lists we cleaned so removing items cannot trigger endless
     * page loads. Removed items are kept for exact restore.
     */
    private static void neutralizeProfileFeed(final View decor) {
        if (dynamicApplying) return;
        dynamicApplying = true;
        try {
            float density = decor.getResources()
                    .getDisplayMetrics().density;
            List<ViewGroup> lists = collectDynamicLists(decor);
            StringBuilder summary = new StringBuilder();
            int totalRemoved = 0;
            int totalProduct = 0;
            for (ViewGroup list : lists) {
                watchDynamicList(list);
                Object adapter = callNoArg(list, "getAdapter");
                if (adapter == null) continue;
                String adapterClass = adapter.getClass().getName()
                        .toLowerCase(java.util.Locale.US);
                // Hard guard: cart/checkout lists are never profile
                // feed, even if screen detection ever misfires again.
                if (adapterClass.contains("cart")
                        || adapterClass.contains("shoppingbag")
                        || adapterClass.contains("checkout")) {
                    continue;
                }
                Object countObj = callNoArg(adapter, "getItemCount");
                int itemCount = countObj instanceof Integer
                        ? (Integer) countObj : -1;
                List<Object[]> pairs = new ArrayList<>();
                collectAdapterPairs(adapter, 0, pairs,
                        Collections.newSetFromMap(
                                new java.util.IdentityHashMap<>()));
                // Backing list that matches the adapter count best.
                Object[] chosen = null;
                for (Object[] pair : pairs) {
                    List<?> data = (List<?>) pair[1];
                    if (chosen == null
                            || Math.abs(data.size() - itemCount)
                                    < Math.abs(((List<?>) chosen[1])
                                            .size() - itemCount)) {
                        chosen = pair;
                    }
                }
                int[] census = new int[5];
                java.util.Set<Integer> removePos =
                        new java.util.TreeSet<>();
                int listWidth = list.getWidth() > 0
                        ? list.getWidth() : decor.getWidth();
                for (int i = 0; i < list.getChildCount(); i++) {
                    View child = list.getChildAt(i);
                    if (child == null) continue;
                    int cls = classifyHolder(child, listWidth, density);
                    census[cls]++;
                    if (cls == CLS_PRODUCTO || cls == CLS_BANNER) {
                        int pos = holderPosition(list, child, -1);
                        if (pos >= 0) removePos.add(pos);
                    }
                }
                List<?> backing = chosen == null ? null
                        : (List<?>) chosen[1];
                int[] dataCensus = new int[5];
                if (backing != null) {
                    for (int i = 0; i < backing.size(); i++) {
                        int cls = classifyItem(backing.get(i));
                        dataCensus[cls]++;
                        if (cls == CLS_PRODUCTO || cls == CLS_BANNER) {
                            removePos.add(i);
                        }
                    }
                }
                int product = census[CLS_PRODUCTO]
                        + dataCensus[CLS_PRODUCTO];
                int banner = census[CLS_BANNER]
                        + dataCensus[CLS_BANNER];
                totalProduct += product + banner;
                int removedNow = 0;
                StringBuilder why = new StringBuilder();
                if (!removePos.isEmpty()) {
                    // Try EVERY backing candidate, not just the one
                    // whose size is closest: dev.13 detected
                    // banner=1 in the profile list and removed 0,
                    // because the chosen backing list mapped that
                    // holder position onto a functional/chip item
                    // and the safety check silently kept it.
                    List<Integer> positions =
                            new ArrayList<>(removePos);
                    Collections.sort(positions,
                            Collections.reverseOrder());
                    for (int pos : positions) {
                        boolean done = false;
                        String reason = "sin datos";
                        // Exact-size backing first, then the rest.
                        List<Object[]> ordered = new ArrayList<>(pairs);
                        Collections.sort(ordered,
                                new Comparator<Object[]>() {
                            public int compare(Object[] a, Object[] b) {
                                int da = Math.abs(((List<?>) a[1]).size()
                                        - itemCount);
                                int db = Math.abs(((List<?>) b[1]).size()
                                        - itemCount);
                                return da - db;
                            }
                        });
                        for (Object[] pair : ordered) {
                            @SuppressWarnings("unchecked")
                            List<Object> data =
                                    (List<Object>) pair[1];
                            if (pos < 0 || pos >= data.size()
                                    || data.size() <= 1) {
                                reason = "posicion fuera de datos";
                                continue;
                            }
                            Object item = data.get(pos);
                            int cls = classifyItem(item);
                            // Only items that classify as product
                            // or banner in the data itself are
                            // removed; unknown/functional/chip
                            // items are never deleted (the holder
                            // collapse fallback handles the rest).
                            if (cls != CLS_PRODUCTO
                                    && cls != CLS_BANNER) {
                                reason = "item "
                                        + item.getClass().getSimpleName()
                                        + " clasificado "
                                        + (cls == CLS_CHIP ? "chip"
                                        : cls == CLS_FUNCIONAL
                                                ? "funcional" : "otro");
                                continue;
                            }
                            List<Object[]> removed =
                                    removedFeedItems.get(data);
                            if (removed == null) {
                                removed = new ArrayList<>();
                                removedFeedItems.put(data, removed);
                            }
                            boolean already = false;
                            for (Object[] e : removed) {
                                if (e[1] == item) already = true;
                            }
                            if (!already) {
                                removed.add(new Object[]{pos, item});
                            }
                            data.remove(pos);
                            removedNow++;
                            done = true;
                            break;
                        }
                        if (!done) {
                            if (why.length() > 0) why.append(", ");
                            why.append("pos").append(pos)
                                    .append(": ").append(reason);
                        }
                    }
                    if (removedNow > 0) {
                        // One notify for the whole batch, not one
                        // per item (each notify rebinds everything
                        // and re-triggered this pass).
                        callNoArg(adapter, "notifyDataSetChanged");
                        clearPagination(list);
                        list.requestLayout();
                    }
                    if (removedNow == 0) {
                        // Data removal refused everywhere: collapse
                        // the classified holders themselves and cut
                        // pagination, so a detected banner/product
                        // floor never just stays on screen.
                        for (int i = 0; i < list.getChildCount(); i++) {
                            View child = list.getChildAt(i);
                            if (child == null) continue;
                            int cls = classifyHolder(child, listWidth,
                                    density);
                            if (cls == CLS_PRODUCTO
                                    || cls == CLS_BANNER) {
                                hideView(child, "extra:promoted:dyn");
                                removedNow++;
                            }
                        }
                        if (removedNow > 0) {
                            clearPagination(list);
                            if (why.length() > 0) why.append(", ");
                            why.append("colapsado holder");
                        }
                    }
                }
                totalRemoved += removedNow;
                if (summary.length() > 0) summary.append("; ");
                summary.append(list.getClass().getSimpleName())
                        .append(" adaptador=")
                        .append(adapter.getClass().getName())
                        .append(" items=").append(itemCount)
                        .append(" producto=").append(product)
                        .append(" banner=").append(banner)
                        .append(" funcional=")
                        .append(census[CLS_FUNCIONAL]
                                + dataCensus[CLS_FUNCIONAL])
                        .append(" chip=")
                        .append(census[CLS_CHIP]
                                + dataCensus[CLS_CHIP])
                        .append(" otro=")
                        .append(census[CLS_OTRO]
                                + dataCensus[CLS_OTRO])
                        .append(" retirados=").append(removedNow)
                        .append(why.length() > 0
                                ? " motivo=" + why : "");
            }
            feedLog("dinamico perfil: listas=" + lists.size()
                    + " producto+banner=" + totalProduct
                    + " retirados=" + totalRemoved
                    + " [" + summary + "]");
        } catch (Throwable t) {
            feedLog("error dinamico perfil: "
                    + t.getClass().getSimpleName());
        } finally {
            dynamicApplying = false;
        }
    }

    /** Puts every dynamically removed item back, switch off. */
    private static void restoreProfileFeed(View decor) {
        try {
            if (removedFeedItems.isEmpty()) return;
            int restored = 0;
            List<Object> backings =
                    new ArrayList<>(removedFeedItems.keySet());
            for (Object backingObj : backings) {
                List<Object[]> removed =
                        removedFeedItems.remove(backingObj);
                if (removed == null || removed.isEmpty()) continue;
                @SuppressWarnings("unchecked")
                List<Object> data = (List<Object>) backingObj;
                Collections.sort(removed, new Comparator<Object[]>() {
                    public int compare(Object[] a, Object[] b) {
                        return (Integer) a[0] - (Integer) b[0];
                    }
                });
                for (Object[] entry : removed) {
                    if (data.contains(entry[1])) continue;
                    int index = Math.min((Integer) entry[0],
                            data.size());
                    data.add(index, entry[1]);
                    restored++;
                }
            }
            for (ViewGroup list : collectDynamicLists(decor)) {
                Object adapter = callNoArg(list, "getAdapter");
                if (adapter != null) {
                    callNoArg(adapter, "notifyDataSetChanged");
                }
                list.requestLayout();
            }
            if (restored > 0) {
                feedLog("feed restaurado en perfil, elementos: "
                        + restored
                        + " (la paginacion vuelve al reentrar)");
            }
        } catch (Throwable ignored) {
        }
    }

    private static void feedLog(String message) {
        if (message.equals(lastFeedLog)) return;
        lastFeedLog = message;
        ErrorLog.log("promocionados", message);
    }

    // ---------- anti-flicker guards ----------

    /**
     * Watches the scrolling container for newly attached holders: a
     * recycled list binds a fresh visible holder for a hidden
     * section while scrolling, and waiting for the next 900 ms scan
     * made it flash. Re-applying right after attach keeps it hidden.
     */
    private static void watchHierarchy(View decor) {
        // Dynamic: watch every list on screen, not one chosen
        // container, so re-bound hidden holders are caught wherever
        // SHEIN puts them this refresh.
        for (ViewGroup list : collectDynamicLists(decor)) {
            watchDynamicList(list);
        }
        ViewGroup container = findScrollContainer(decor);
        if (container == null || hierarchyWatched.containsKey(container)) {
            return;
        }
        hierarchyWatched.put(container, Boolean.TRUE);
        // A global-layout listener, never SHEIN's own hierarchy
        // listener: recycled holders binding while scrolling trigger
        // a layout pass, and the fast reapply is throttled.
        container.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    public void onGlobalLayout() {
                        scheduleFastReapply();
                    }
                });
    }

    private static void scheduleFastReapply() {
        if (applying || fastReapplyPending || pendingScreen != null) return;
        if (lastScreen == null) return;
        // Only when a holder we hid actually reappeared (recycled
        // bind). Reacting to every global layout made our own
        // hide/restore trigger the next layout and the next reapply,
        // an endless refresh loop on the profile feed.
        boolean reappeared = false;
        synchronized (modified) {
            for (Map.Entry<View, Original> entry : modified.entrySet()) {
                View view = entry.getKey();
                if (entry.getValue().hiddenByUs
                        && view.isAttachedToWindow()
                        && view.getVisibility() == View.VISIBLE
                        && view.isShown()) {
                    reappeared = true;
                    break;
                }
            }
        }
        if (!reappeared) {
            // No holder we hid is back, but a saved hidden section
            // may have been re-bound as a fresh holder (new view,
            // same text/structure): re-apply by identity, throttled
            // harder so layout passes cannot loop.
            boolean hiddenSaved = lastScreen != null
                    && (!savedHidden(lastScreen).isEmpty()
                            || !savedHiddenItems(lastScreen).isEmpty());
            if (!hiddenSaved
                    || System.currentTimeMillis()
                            - lastFastReapplyAt < 700L) {
                return;
            }
        }
        long now = System.currentTimeMillis();
        if (now - lastFastReapplyAt < 250L) return;
        fastReapplyPending = true;
        main.postDelayed(new Runnable() {
            public void run() {
                fastReapplyPending = false;
                lastFastReapplyAt = System.currentTimeMillis();
                Activity activity = lastActivity.get();
                View decor = lastDecor.get();
                if (activity == null || decor == null
                        || activity.isFinishing()) {
                    return;
                }
                handle(activity, decor);
            }
        }, 30L);
    }

    /**
     * Per-view guard: if SHEIN rebinds a holder we hid and resets it
     * to visible, re-hide it in the same layout pass when it still
     * shows the hidden content, or restore it when the holder now
     * shows something else. This is what keeps a hidden section
     * stably hidden while scrolling.
     */
    private static void guardView(final View view) {
        if (guarded.containsKey(view)) return;
        guarded.put(view, Boolean.TRUE);
        view.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            public void onLayoutChange(View v, int left, int top,
                                       int right, int bottom,
                                       int oldLeft, int oldTop,
                                       int oldRight, int oldBottom) {
                checkGuardedView(v);
            }
        });
        view.addOnAttachStateChangeListener(
                new View.OnAttachStateChangeListener() {
                    public void onViewAttachedToWindow(View v) {
                        scheduleFastReapply();
                    }

                    public void onViewDetachedFromWindow(View v) {
                    }
                });
    }

    private static void checkGuardedView(View view) {
        if (applying) return;
        Original original = modified.get(view);
        if (original == null || !original.hiddenByUs) return;
        if (original.key != null && original.key.endsWith("#fit")) return;
        if (view.getVisibility() == View.GONE || !view.isShown()) return;
        String key = original.key == null ? "" : original.key;
        if (key.endsWith("#holder") || key.endsWith("#fit")) {
            key = key.substring(0, key.lastIndexOf('#'));
        }
        String screen = lastScreen;
        boolean stillHiddenContent = false;
        boolean switchOn = true;
        try {
            if ("extra:email_banner".equals(key)) {
                switchOn = hideEmailBannerOn();
                stillHiddenContent = isEmailBannerText(visibleText(view));
            } else if (key.startsWith("extra:promoted:")) {
                switchOn = hidePromotedOn();
                String text = visibleText(view);
                stillHiddenContent = !isFunctionalProfileText(text)
                        && (isSponsoredText(text)
                        || (SCREEN_PROFILE.equals(screen)
                                && isProductLike(text)));
            } else if (key.startsWith("item:")) {
                String rest = key.substring(5);
                int slash = rest.indexOf('/');
                String itemKey = slash >= 0 ? rest.substring(slash + 1) : "";
                switchOn = screen != null
                        && savedHiddenItems(screen).contains(rest);
                stillHiddenContent = itemKey.equals(
                        slug(firstLabel(view)))
                        || itemKey.startsWith(slug(firstLabel(view)) + "#");
            } else if (screen != null) {
                switchOn = savedHidden(screen).contains(key);
                String text = visibleText(view);
                String detected = keyFor(screen, text, firstLabel(view), 0);
                stillHiddenContent = key.equals(detected)
                        || key.startsWith(detected + "#");
            }
        } catch (Throwable ignored) {
        }
        if (switchOn && stillHiddenContent) {
            // Re-hide immediately, before the next frame is drawn.
            collapseView(view);
        } else if (!stillHiddenContent || !switchOn) {
            // The holder now shows something else (or the switch went
            // off): give it back instead of hiding the wrong thing.
            final View target = view;
            main.post(new Runnable() {
                public void run() {
                    Original current = modified.get(target);
                    if (current != null && current.hiddenByUs
                            && target.getVisibility() != View.GONE) {
                        restoreView(target);
                    }
                }
            });
        }
    }

    // ---------- visible / on-screen view collection ----------

    private static boolean isOwnView(View v) {
        Object tag = v.getTag();
        if (!(tag instanceof Integer)) return false;
        int id = (Integer) tag;
        return id == SheinExtension.COUPON_PANEL_TAG
                || id == SheinExtension.SETTINGS_ENTRY_TAG;
    }

    private static boolean isHorizontalPager(View v) {
        String cls = v.getClass().getName();
        return cls.contains("ViewPager") || cls.contains("HorizontalScrollView");
    }

    /**
     * Collects visible views inside {@code root}. Unlike
     * {@link SheinExtension#collectViews}, this prunes GONE/INVISIBLE
     * subtrees and off-screen horizontal pager pages, and uses higher
     * depth/count limits so hidden sibling tabs in MainTabsActivity
     * never hide the active tab (such as Profile / Yo).
     */
    private static void collectVisibleViews(View root, View decor,
                                            List<View> out) {
        int decorLeft = 0;
        int decorWidth = 0;
        if (decor != null && decor.getWidth() > 0) {
            int[] decorLoc = new int[2];
            decor.getLocationOnScreen(decorLoc);
            decorLeft = decorLoc[0];
            decorWidth = decor.getWidth();
        }
        collectVisibleViews(root, decorLeft, decorWidth, out, 0);
    }

    private static void collectVisibleViews(View v, int decorLeft,
                                            int decorWidth, List<View> out,
                                            int depth) {
        if (v == null || depth > 48 || out.size() > 12000) return;
        if (isOwnView(v)) return;
        boolean ours = modified.containsKey(v);
        if (!ours && v.getVisibility() != View.VISIBLE) return;
        out.add(v);
        if (!(v instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) v;
        if (decorWidth > 0 && isHorizontalPager(g)) {
            int[] loc = new int[2];
            for (int i = 0; i < g.getChildCount(); i++) {
                View child = g.getChildAt(i);
                if (child == null) continue;
                child.getLocationOnScreen(loc);
                int left = loc[0];
                int right = left + child.getWidth();
                if (right <= decorLeft + 4 || left >= decorLeft + decorWidth - 4) {
                    continue;
                }
                collectVisibleViews(child, decorLeft, decorWidth, out,
                        depth + 1);
            }
            return;
        }
        for (int i = 0; i < g.getChildCount(); i++) {
            collectVisibleViews(g.getChildAt(i), decorLeft, decorWidth, out,
                    depth + 1);
        }
    }

    // ---------- screen detection ----------

    private static String detectScreen(Activity activity, View decor) {
        if (!SheinExtension.isMainTabsActivity(activity)) return null;
        String text = visibleText(decor, decor);
        if (isCheckoutOrCouponText(text) || isCartText(text)) {
            return null;
        }

        int profileScore = profileAnchorScore(text);
        boolean profileClass = hasOnScreenViewClass(decor,
                "MainMe", "MeFragment", "ProfileFragment", "MeTab");
        // Never profileClass alone: the tab pager keeps the Yo
        // fragment in the hierarchy on every tab, so that alone
        // classified the cart as profile and the dynamic engine
        // removed cart products (dev.17 log, CartAdapter items=38).
        if (profileScore >= 4 || (profileScore >= 2 && profileClass)) {
            return SCREEN_PROFILE;
        }

        int navHits = bottomNavHitCount(decor, text);
        boolean homeClass = hasViewClass(decor,
                "ShopTab", "HomeV2", "HomeH5", "HomeFragment");
        int homeHits = homeAnchorScore(text);
        if ((homeClass || homeHits >= 2) && navHits >= 3
                && profileScore < 2) {
            return SCREEN_HOME;
        }
        return null;
    }

    /** Cart/checkout pages are never home/profile, whatever anchors show. */
    private static boolean isCartText(String text) {
        if (text.contains("ofertas del carrito")
                || text.contains("articulos seleccionados")
                || text.contains("responsabilidad de envio")
                || text.contains("forma de pago")
                || text.contains("realizar el pedido")
                || text.contains("cart offers")
                || text.contains("selected items")) {
            return true;
        }
        boolean cart = text.contains("carrito") || text.contains("cesta")
                || text.contains("shopping bag");
        boolean ship = text.contains("envio nacional")
                || text.contains("internacional")
                || text.contains("por categoria");
        return cart && ship;
    }

    /** View class present AND actually on screen (not a hidden tab). */
    private static boolean hasOnScreenViewClass(View decor,
                                                String... needles) {
        List<View> all = new ArrayList<>();
        collectVisibleViews(decor, decor, all);
        int[] decorLoc = new int[2];
        decor.getLocationOnScreen(decorLoc);
        int[] loc = new int[2];
        for (View v : all) {
            if (!v.isShown() || v.getWidth() < decor.getWidth() * 0.5f
                    || v.getHeight() < decor.getHeight() * 0.3f) continue;
            String cls = v.getClass().getName();
            boolean hit = false;
            for (String needle : needles) if (cls.contains(needle)) hit = true;
            if (!hit) continue;
            v.getLocationOnScreen(loc);
            if (loc[0] + v.getWidth() > decorLoc[0]
                    && loc[0] < decorLoc[0] + decor.getWidth()
                    && loc[1] + v.getHeight() > decorLoc[1]
                    && loc[1] < decorLoc[1] + decor.getHeight()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isCheckoutOrCouponText(String text) {
        if (text.contains("aplicar cupon") || text.contains("finalizar compra")
                || text.contains("checkout") || text.contains("total estimado")) {
            return true;
        }
        return text.contains("seleccionar todo")
                && (text.contains("pagar") || text.contains("subtotal"));
    }

    private static int profileAnchorScore(String text) {
        int score = 0;
        String[] strong = {"mis pedidos", "my orders", "mi perfil",
                "my profile", "shein saver", "shein club"};
        for (String s : strong) {
            if (text.contains(s)) score += 2;
        }
        String[] supporting = {"lista de deseos", "wishlist", "por pagar",
                "unpaid", "procesando", "processing", "enviado", "shipped",
                "por resenar", "devolucion", "returns", "cartera", "wallet",
                "tarjeta de regalo", "gift card", "servicio al cliente",
                "customer service", "check in diario", "check-in",
                "vistos recientemente", "recently viewed", "siguiendo",
                "following", "puntos", "points", "cupones", "coupons"};
        for (String s : supporting) {
            if (text.contains(s)) score += 1;
        }
        return score;
    }

    private static int homeAnchorScore(String text) {
        int score = 0;
        String[] anchors = {"venta flash", "flash sale", "envio gratis",
                "free shipping", "novedades", "recien llegado", "new in",
                "super ofertas", "ofertas", "mujer", "hombre", "ninos",
                "belleza", "hogar", "todo", "buscar", "search"};
        for (String s : anchors) {
            if (text.contains(s)) score++;
        }
        return score;
    }

    private static int bottomNavHitCount(View decor, String text) {
        String[] nav = {"comprar", "inicio", "categoria", "categorias",
                "trends", "tendencias", "cesta", "carrito", "bolsa",
                "yo", "perfil", "shop", "home", "category", "categories",
                "cart", "bag", "me"};
        Set<String> matched = new HashSet<>();
        for (String label : nav) {
            if (text.contains(" " + label + " ")
                    || text.startsWith(label + " ")
                    || text.endsWith(" " + label)) {
                matched.add(canonicalNavTab(label));
            }
        }
        if (matched.size() < 3 && decor.getHeight() > 0) {
            float density = decor.getResources().getDisplayMetrics().density;
            int[] decorLoc = new int[2];
            decor.getLocationOnScreen(decorLoc);
            int bottomThreshold = decorLoc[1] + decor.getHeight()
                    - (int) (100 * density);
            int[] loc = new int[2];
            List<View> all = new ArrayList<>();
            collectVisibleViews(decor, decor, all);
            for (View v : all) {
                if (!v.isShown() || v.getAlpha() <= 0.01f) continue;
                v.getLocationOnScreen(loc);
                if (loc[1] < bottomThreshold) continue;
                String label = viewLabelNorm(v);
                if (label.isEmpty()) continue;
                for (String key : nav) {
                    if (label.equals(key)) {
                        matched.add(canonicalNavTab(key));
                        break;
                    }
                }
            }
        }
        return matched.size();
    }

    private static String canonicalNavTab(String label) {
        if ("comprar".equals(label) || "inicio".equals(label)
                || "shop".equals(label) || "home".equals(label)) {
            return "home";
        }
        if ("categoria".equals(label) || "categorias".equals(label)
                || "category".equals(label) || "categories".equals(label)) {
            return "category";
        }
        if ("trends".equals(label) || "tendencias".equals(label)) {
            return "trends";
        }
        if ("cesta".equals(label) || "carrito".equals(label)
                || "bolsa".equals(label) || "cart".equals(label)
                || "bag".equals(label)) {
            return "cart";
        }
        if ("yo".equals(label) || "perfil".equals(label)
                || "me".equals(label)) {
            return "me";
        }
        return label;
    }

    private static String viewLabelNorm(View v) {
        String label = "";
        if (v instanceof TextView) {
            CharSequence t = ((TextView) v).getText();
            if (t != null) label = t.toString();
        }
        if (label.trim().isEmpty()) {
            CharSequence cd = v.getContentDescription();
            if (cd != null) label = cd.toString();
        }
        return SheinExtension.norm(label);
    }

    private static boolean hasViewClass(View decor, String... needles) {
        List<View> all = new ArrayList<>();
        collectVisibleViews(decor, decor, all);
        for (View v : all) {
            if (!v.isShown()) continue;
            String cls = v.getClass().getName();
            for (String needle : needles) {
                if (cls.contains(needle)) return true;
            }
        }
        return false;
    }

    private static String visibleText(View root) {
        return visibleText(root, null);
    }

    private static String visibleText(View root, View decor) {
        StringBuilder sb = new StringBuilder();
        List<View> all = new ArrayList<>();
        collectVisibleViews(root, decor, all);
        int decorLeft = 0;
        int decorTop = 0;
        int decorRight = Integer.MAX_VALUE;
        int decorBottom = Integer.MAX_VALUE;
        if (decor != null && decor.getWidth() > 0 && decor.getHeight() > 0) {
            int[] decorLoc = new int[2];
            decor.getLocationOnScreen(decorLoc);
            decorLeft = decorLoc[0];
            decorTop = decorLoc[1];
            decorRight = decorLeft + decor.getWidth();
            decorBottom = decorTop + decor.getHeight();
        }
        boolean rootOurs = modified.containsKey(root);
        int[] loc = new int[2];
        for (View x : all) {
            boolean ours = modified.containsKey(x) || rootOurs;
            if (!ours && (!x.isShown() || x.getAlpha() <= 0.01f)) continue;
            if (decor != null && !ours) {
                int w = x.getWidth();
                int h = x.getHeight();
                if (w <= 0 || h <= 0) continue;
                x.getLocationOnScreen(loc);
                if (loc[0] + w <= decorLeft || loc[0] >= decorRight
                        || loc[1] + h <= decorTop || loc[1] >= decorBottom) {
                    continue;
                }
            }
            if (x instanceof TextView) {
                CharSequence t = ((TextView) x).getText();
                if (t != null && t.length() > 0) sb.append(t).append(' ');
            }
            CharSequence cd = x.getContentDescription();
            if (cd != null && cd.length() > 0) sb.append(cd).append(' ');
        }
        return SheinExtension.norm(sb.toString());
    }

    // ---------- section detection (native views) ----------

    /**
     * Sections are the direct children of the screen's main scrolling
     * container (RecyclerView on the profile screen), filtered to big
     * blocks and labelled by their first visible text. Side-by-side
     * cards on the same row are merged into one section. If a wrapper
     * holds all sections inside one tall container, we drill into it.
     * The profile header (avatar, name, settings gear) and the bottom
     * bar are never editable.
     */
    static List<Section> detectSections(String screen, View decor) {
        List<Section> out = new ArrayList<>();
        int decorWidth = decor.getWidth();
        int decorHeight = decor.getHeight();
        if (decorWidth <= 0 || decorHeight <= 0) return out;
        float density = decor.getResources().getDisplayMetrics().density;
        int[] decorLoc = new int[2];
        decor.getLocationOnScreen(decorLoc);

        ViewGroup container = findScrollContainer(decor);
        if (container != null) {
            ViewGroup parent = container;
            for (int depth = 0; depth < 4; depth++) {
                if (parent.getChildCount() == 1
                        && parent.getChildAt(0) instanceof ViewGroup) {
                    ViewGroup only = (ViewGroup) parent.getChildAt(0);
                    if (only.getChildCount() >= 2
                            || only.getHeight() > container.getHeight()) {
                        parent = only;
                        continue;
                    }
                }
                break;
            }
            out = extractSectionsFromParent(screen, decor, parent, decorLoc,
                    decorWidth, decorHeight, density);
            // Drill into a single tall wrapper when needed (e.g. a
            // RecyclerView header or ScrollView holding nested blocks).
            ViewGroup cursor = parent;
            for (int depth = 0; depth < 3 && out.size() < 2; depth++) {
                ViewGroup next = findTallestWrapperChild(cursor, decorWidth,
                        decorHeight, density);
                if (next == null) break;
                List<Section> nested = extractSectionsFromParent(screen, decor,
                        next, decorLoc, decorWidth, decorHeight, density);
                if (nested.size() >= 2) {
                    out = nested;
                    break;
                }
                cursor = next;
            }
        }
        return out;
    }

    private static ViewGroup findTallestWrapperChild(ViewGroup parent,
                                                     int decorWidth,
                                                     int decorHeight,
                                                     float density) {
        ViewGroup best = null;
        int bestHeight = 0;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (!(child instanceof ViewGroup) || !child.isShown()) continue;
            if (child.getWidth() < decorWidth * 0.7f) continue;
            int h = child.getHeight();
            if (h < 120 * density || h > decorHeight * 1.5f) {
                // Allow taller wrappers too if they hold multiple children.
                if (((ViewGroup) child).getChildCount() < 2) continue;
            }
            if (((ViewGroup) child).getChildCount() < 2) continue;
            if (h > bestHeight) {
                bestHeight = h;
                best = (ViewGroup) child;
            }
        }
        return best;
    }

    private static List<Section> extractSectionsFromParent(
            String screen, View decor, ViewGroup parent, int[] decorLoc,
            int decorWidth, int decorHeight, float density) {
        List<Section> out = new ArrayList<>();
        List<Section> raw = new ArrayList<>();
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child == null || isOwnView(child)) continue;
            boolean ours = modified.containsKey(child);
            if (ours && child.getVisibility() == View.GONE) {
                Original original = modified.get(child);
                if (original != null && original.key != null
                        && original.key.startsWith("extra:promoted:")) {
                    // Already-collapsed feed holder: its approximated
                    // position only polluted section identity/order.
                    // The per-view guard keeps it hidden or gives it
                    // back if recycled into functional content.
                    continue;
                }
            }
            if (!ours && (!child.isShown()
                    || child.getVisibility() != View.VISIBLE
                    || child.getAlpha() <= 0.01f)) {
                continue;
            }
            int width = child.getWidth();
            int height = child.getHeight();
            if (ours && height <= 0) {
                Original original = modified.get(child);
                height = original != null && original.measuredHeight > 0
                        ? original.measuredHeight
                        : original != null && original.layoutHeight > 0
                                ? original.layoutHeight
                                : (int) (64 * density);
            }
            if (!ours && width < decorWidth * 0.4f) continue;
            if (ours && width <= 0) {
                Original original = modified.get(child);
                width = original != null && original.measuredWidth > 0
                        ? original.measuredWidth : decorWidth;
            }
            if (height < 28 * density) continue;
            if (!ours && height > decorHeight * 0.70f) continue;

            int[] loc = new int[2];
            child.getLocationOnScreen(loc);
            int left = loc[0] - decorLoc[0];
            int top = loc[1] - decorLoc[1];
            if (ours && child.getVisibility() == View.GONE) {
                // Collapsed by us: its screen position is unreliable,
                // approximate from the parent.
                int[] parentLoc = new int[2];
                parent.getLocationOnScreen(parentLoc);
                left = parentLoc[0] - decorLoc[0] + child.getLeft();
                top = parentLoc[1] - decorLoc[1] + child.getTop()
                        - parent.getScrollY();
            }
            int right = left + width;
            int bottom = top + height;
            if (bottom <= 0 || top >= decorHeight) continue;
            if (right <= 0 || left >= decorWidth) continue;
            // Bottom navigation bar is fixed, never a section.
            if (top > decorHeight - 68 * density && height < 80 * density) {
                continue;
            }

            String text = visibleText(child);
            if (isBottomNav(text)) continue;
            if (SCREEN_PROFILE.equals(screen) && isProfileHeader(text)) {
                continue;
            }
            Section section = new Section();
            section.views.add(child);
            section.left = Math.max(0, left);
            section.top = Math.max(0, top);
            section.right = Math.min(decorWidth, right);
            section.bottom = Math.min(decorHeight, bottom);
            section.label = firstLabel(child);
            section.key = keyFor(screen, text, section.label, i);
            raw.add(section);
        }

        Collections.sort(raw, new Comparator<Section>() {
            public int compare(Section a, Section b) {
                if (a.top != b.top) return a.top - b.top;
                return a.left - b.left;
            }
        });
        // Merge side-by-side cards sharing a row (SHEIN Saver / CLUB).
        for (Section section : raw) {
            Section last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && overlapRatio(last, section) > 0.5f
                    && !isCollapsedByUs(last) && !isCollapsedByUs(section)) {
                last.views.addAll(section.views);
                last.left = Math.min(last.left, section.left);
                last.top = Math.min(last.top, section.top);
                last.right = Math.max(last.right, section.right);
                last.bottom = Math.max(last.bottom, section.bottom);
                if (!last.label.contains(section.label)
                        && !section.label.isEmpty()) {
                    last.label = last.label.isEmpty()
                            ? section.label
                            : last.label + " · " + section.label;
                }
                StringBuilder mergedText = new StringBuilder();
                for (View v : last.views) {
                    mergedText.append(visibleText(v)).append(' ');
                }
                last.key = keyFor(screen, mergedText.toString(), last.label,
                        out.size());
            } else {
                out.add(section);
            }
            if (out.size() >= 24) break;
        }
        dedupeKeys(out);
        for (Section section : out) {
            detectItems(section, decorLoc, density);
        }
        return out;
    }

    private static boolean isCollapsedByUs(Section section) {
        for (View view : section.views) {
            Original original = modified.get(view);
            if (original != null && original.hiddenByUs
                    && view.getVisibility() == View.GONE) {
                return true;
            }
        }
        return false;
    }

    /**
     * Buttons/cards inside a section that can be hidden one by one
     * (Servicio al cliente, No pagado, Cupones/Puntos/Cartera,
     * category circles, product cards). For each meaningful label we
     * climb to the smallest container that still looks like one item
     * of a row: at most about half the section wide and tall enough
     * to hold an icon plus its label. A section needs at least two
     * such items; single-column sections get none.
     */
    private static void detectItems(Section section, int[] decorLoc,
                                    float density) {
        section.items.clear();
        int sectionWidth = section.right - section.left;
        if (sectionWidth <= 0) return;
        Map<View, String> byContainer = new LinkedHashMap<>();
        for (View root : section.views) {
            List<View> all = new ArrayList<>();
            collectVisibleViews(root, null, all);
            boolean rootOurs = modified.containsKey(root);
            for (View x : all) {
                if (!(x instanceof TextView)) continue;
                if (!x.isShown() && !modified.containsKey(x) && !rootOurs) {
                    continue;
                }
                CharSequence t = ((TextView) x).getText();
                if (t == null) continue;
                String label = t.toString().trim().replaceAll("\\s+", " ");
                if (label.length() < 2 || label.length() > 48) continue;
                if (label.matches("[0-9$€£%.,+\\- ]+")) continue;
                String normLabel = SheinExtension.norm(label);
                if (normLabel.equals("ver todo")
                        || normLabel.equals("see all")
                        || normLabel.equals("promocion")
                        || normLabel.equals("promotion")) {
                    continue;
                }
                View candidate = null;
                View cur = x;
                while (cur != null && cur != root) {
                    int w = cur.getWidth();
                    Original original = modified.get(cur);
                    if (w <= 0 && original != null) {
                        w = original.measuredWidth;
                    }
                    if (w > sectionWidth * 0.52f) break;
                    if (w >= 40 * density) candidate = cur;
                    cur = cur.getParent() instanceof View
                            ? (View) cur.getParent() : null;
                }
                if (candidate == null || candidate == root) continue;
                int h = candidate.getHeight();
                Original original = modified.get(candidate);
                if (h <= 0 && original != null) h = original.measuredHeight;
                if (h < 40 * density) continue;
                if (!byContainer.containsKey(candidate)) {
                    byContainer.put(candidate, label);
                }
            }
        }
        if (byContainer.size() < 2) return;
        List<Item> items = new ArrayList<>();
        int[] loc = new int[2];
        for (Map.Entry<View, String> entry : byContainer.entrySet()) {
            View view = entry.getKey();
            // The section header itself is not an item.
            if (entry.getValue().equals(section.label)) {
                view.getLocationOnScreen(loc);
                if (loc[1] - decorLoc[1] <= section.top + 8 * density) {
                    continue;
                }
            }
            Item item = new Item();
            item.view = view;
            item.label = entry.getValue();
            item.key = slug(item.label);
            if (item.key.isEmpty()) continue;
            Original original = modified.get(view);
            int w = view.getWidth() > 0 ? view.getWidth()
                    : original != null ? original.measuredWidth : 0;
            int h = view.getHeight() > 0 ? view.getHeight()
                    : original != null ? original.measuredHeight : 0;
            if (w <= 0 || h <= 0) continue;
            view.getLocationOnScreen(loc);
            item.left = Math.max(section.left, loc[0] - decorLoc[0]);
            item.top = Math.max(section.top, loc[1] - decorLoc[1]);
            item.right = Math.min(section.right, item.left + w);
            item.bottom = Math.min(section.bottom, item.top + h);
            if (item.right <= item.left || item.bottom <= item.top) continue;
            items.add(item);
        }
        if (items.size() < 2) return;
        Collections.sort(items, new Comparator<Item>() {
            public int compare(Item a, Item b) {
                if (Math.abs(a.top - b.top) > 24) return a.top - b.top;
                return a.left - b.left;
            }
        });
        Map<String, Integer> seen = new HashMap<>();
        for (Item item : items) {
            Integer count = seen.get(item.key);
            if (count == null) {
                seen.put(item.key, 1);
            } else {
                seen.put(item.key, count + 1);
                item.key = item.key + "#" + (count + 1);
            }
            section.items.add(item);
            if (section.items.size() >= 16) break;
        }
        if (section.items.size() < 2) section.items.clear();
    }

    private static float overlapRatio(Section a, Section b) {
        int overlap = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
        int smaller = Math.min(a.height(), b.height());
        if (smaller <= 0) return 0f;
        return overlap / (float) smaller;
    }

    private static void dedupeKeys(List<Section> sections) {
        Map<String, Integer> seen = new HashMap<>();
        for (Section section : sections) {
            Integer count = seen.get(section.key);
            if (count == null) {
                seen.put(section.key, 1);
            } else {
                seen.put(section.key, count + 1);
                section.key = section.key + "#" + (count + 1);
            }
        }
    }

    private static ViewGroup findScrollContainer(View decor) {
        List<View> all = new ArrayList<>();
        collectVisibleViews(decor, decor, all);
        int decorWidth = decor.getWidth();
        int decorHeight = decor.getHeight();
        int[] decorLoc = new int[2];
        decor.getLocationOnScreen(decorLoc);
        int[] loc = new int[2];

        ViewGroup best = null;
        long bestScore = 0;
        for (View v : all) {
            if (!(v instanceof ViewGroup) || !v.isShown()
                    || v.getAlpha() <= 0.01f) {
                continue;
            }
            String cls = v.getClass().getName();
            if (isHorizontalPager(v)) continue;
            boolean canScrollV = v.canScrollVertically(1)
                    || v.canScrollVertically(-1);
            boolean canScrollH = v.canScrollHorizontally(1)
                    || v.canScrollHorizontally(-1);
            if (canScrollH && !canScrollV) continue;

            boolean scrollable = cls.contains("RecyclerView")
                    || cls.contains("ScrollView")
                    || cls.contains("NestedScroll")
                    || cls.contains("ListView")
                    || canScrollV;
            if (!scrollable) continue;

            int w = v.getWidth();
            int h = v.getHeight();
            if (w < decorWidth * 0.7f) continue;
            if (h < decorHeight * 0.3f) continue;

            v.getLocationOnScreen(loc);
            int centerX = loc[0] + w / 2;
            if (centerX < decorLoc[0] + decorWidth * 0.15f
                    || centerX > decorLoc[0] + decorWidth * 0.85f) {
                continue;
            }

            long score = (long) w * h;
            // Prefer a RecyclerView and containers that actually scroll.
            if (cls.contains("RecyclerView")) score = score * 2;
            if (canScrollV) score = score + (score / 2);
            if (((ViewGroup) v).getChildCount() >= 2) {
                score = score + (score / 4);
            }
            if (score > bestScore) {
                bestScore = score;
                best = (ViewGroup) v;
            }
        }
        return best;
    }

    private static boolean isBottomNav(String text) {
        String[] nav = {"comprar", "inicio", "categoria", "trends",
                "tendencias", "cesta", "carrito", "shop", "category", "cart"};
        int hits = 0;
        for (String label : nav) if (text.contains(label)) hits++;
        return hits >= 3;
    }

    private static boolean isProfileHeader(String text) {
        return (text.contains("mi perfil") || text.contains("my profile"))
                && !text.contains("mis pedidos")
                && !text.contains("my orders")
                && !text.contains("shein saver")
                && !text.contains("shein club");
    }

    /** First meaningful visible text inside a section, for its label. */
    private static String firstLabel(View root) {
        List<View> all = new ArrayList<>();
        collectVisibleViews(root, null, all);
        boolean rootOurs = modified.containsKey(root);
        String best = "";
        int bestTop = Integer.MAX_VALUE;
        int[] loc = new int[2];
        for (View x : all) {
            if (!x.isShown() && !modified.containsKey(x) && !rootOurs) {
                continue;
            }
            String value = "";
            if (x instanceof TextView) {
                CharSequence t = ((TextView) x).getText();
                if (t != null) value = t.toString().trim();
            }
            if (value.isEmpty()) {
                CharSequence cd = x.getContentDescription();
                if (cd != null) value = cd.toString().trim();
            }
            if (value.length() < 2 || value.length() > 60) continue;
            if (value.matches("[0-9$€£%.,+\\- ]+")) continue;
            x.getLocationOnScreen(loc);
            if (loc[1] < bestTop) {
                bestTop = loc[1];
                best = value.replaceAll("\\s+", " ");
            }
        }
        return best;
    }

    /**
     * Stable key for a section: a known profile anchor when the text
     * matches one, otherwise a slug of its label with numbers and
     * prices stripped so changing counts do not change the key.
     */
    static String keyFor(String screen, String text, String label, int index) {
        if (SCREEN_PROFILE.equals(screen)) {
            String[][] anchors = {
                    {"email_points", "correo electronico verificado",
                            "verified email", "puntos por correo"},
                    {"saver_club", "shein saver", "shein club"},
                    {"wallet_row", "tarjeta de regalo", "gift card"},
                    {"promo_banner", "equilibrio restaurado", "promocion"},
                    {"orders", "mis pedidos", "my orders"},
                    {"services", "servicio al cliente", "check in diario",
                            "affiliate", "customer service"},
                    {"game_card", "no pares ahora",
                            "tu recompensa te espera"},
                    {"wishlist", "lista de deseos", "wishlist"},
            };
            for (String[] anchor : anchors) {
                for (int i = 1; i < anchor.length; i++) {
                    if (text.contains(anchor[i])) return anchor[0];
                }
            }
        }
        String slug = slug(label);
        if (slug.isEmpty()) slug = slug(text);
        if (slug.isEmpty()) slug = "section_" + index;
        return slug;
    }

    static String slug(String value) {
        String norm = SheinExtension.norm(value == null ? "" : value);
        StringBuilder sb = new StringBuilder();
        int words = 0;
        for (String word : norm.split("[^a-z0-9]+")) {
            if (word.isEmpty()) continue;
            if (word.matches("[0-9]+")) continue;
            if (sb.length() > 0) sb.append('_');
            sb.append(word);
            if (++words >= 5) break;
        }
        String out = sb.toString();
        return out.length() > 48 ? out.substring(0, 48) : out;
    }

    // ---------- real capture of the user's app ----------

    private interface SaveCallback {
        void onDone(boolean ok, String error);
    }

    private static boolean hasBlockingOverlay(View decor) {
        for (View root : SheinExtension.allWindowRoots()) {
            if (root == decor || root == null || isOwnView(root)) continue;
            if (!root.isShown() || root.getAlpha() <= 0.05f) continue;
            if (root.getWidth() > decor.getWidth() * 0.5f
                    && root.getHeight() > decor.getHeight() * 0.3f) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLoginScreenText(String text) {
        return (text.contains("iniciar sesion") || text.contains("contrasena")
                || text.contains("password"))
                && !text.contains("mis pedidos")
                && !text.contains("my orders");
    }

    /**
     * Refreshes the capture the editor works on. Only at the top of
     * the screen when a capture already exists, never with a modal
     * popup on top, throttled, and never while a saved layout is
     * hiding sections (the capture must show everything so hidden
     * sections can be brought back; resetting the layout lets it
     * refresh). The image stays in the app's private storage.
     */
    private static void maybeCapture(final Activity activity, final View decor,
                                     final String screen,
                                     final List<Section> sections) {
        try {
            long now = System.currentTimeMillis();
            if (captureInFlight && now - captureStartedAt < 6000L) return;

            boolean hasCapture = hasValidCapture(activity, screen);
            if (hasCapture && !savedHidden(screen).isEmpty()) return;
            if (hasCapture && !savedHiddenItems(screen).isEmpty()) return;
            if (hasCapture && !savedOrder(screen).isEmpty()) return;
            if (hasCapture && hidePromotedOn()) return;

            if (hasBlockingOverlay(decor)) return;
            String text = visibleText(decor, decor);
            if (isLoginScreenText(text)) return;

            // When refreshing an existing capture, stay strictly at top.
            // When no capture exists yet, allow capturing even if slightly
            // scrolled or if a pull-to-refresh header offsets the list.
            if (hasCapture) {
                ViewGroup container = findScrollContainer(decor);
                if (container != null && container.canScrollVertically(-1)) {
                    return;
                }
            }
            String signature = sectionsSignature(sections);
            Long last = lastCaptureAt.get(screen);
            if (hasCapture && signature
                    .equals(lastCaptureSignature.get(screen))) {
                return;
            }
            long minInterval = hasCapture ? 20000L : 2000L;
            if (last != null && now - last < minInterval) return;
            lastCaptureAt.put(screen, now);

            captureAndSave(activity, decor, screen, sections, signature, null);
        } catch (Throwable t) {
            Log.w(TAG, "capture fail", t);
        }
    }

    private static String sectionsSignature(List<Section> sections) {
        StringBuilder signature = new StringBuilder();
        for (Section s : sections) {
            signature.append(s.key).append(':')
                    .append(s.top / 8).append(':')
                    .append(s.height() / 8).append(':')
                    .append(s.items.size()).append(';');
        }
        return signature.toString();
    }

    private static void captureAndSave(final Activity activity,
                                       final View decor,
                                       final String screen,
                                       final List<Section> sections,
                                       final String signature,
                                       final SaveCallback done) {
        final Context appContext = activity.getApplicationContext();
        final int decorWidth = decor.getWidth();
        final int decorHeight = decor.getHeight();
        final List<Section> snapshot = copySections(sections);
        captureInFlight = true;
        captureStartedAt = System.currentTimeMillis();
        captureBitmap(activity, decor, new BitmapCallback() {
            public void onBitmap(Bitmap bitmap) {
                if (bitmap == null) {
                    captureInFlight = false;
                    if (done != null) done.onDone(false, "capture_failed");
                    return;
                }
                saveCapture(appContext, screen, bitmap, snapshot,
                        decorWidth, decorHeight, signature, done);
            }
        });
    }

    // ---------- automatic capture when missing ----------

    /**
     * Brings SHEIN's MainTabsActivity to the front, switches to the
     * requested tab if needed, captures its real sections, and reopens
     * SettingsActivity in editor mode once done.
     */
    static void startAutoCapture(Activity caller, String screen) {
        if (caller == null || screen == null) return;
        pendingScreen = screen;
        pendingDeadline = System.currentTimeMillis() + AUTO_CAPTURE_TIMEOUT_MS;
        pendingTabClicks = 0;
        pendingLastTabClickAt = 0;
        pendingScrollResetTried = false;
        pendingMatchedAt = 0;
        pendingSawMainTabs = false;
        lastAutoReason = "timeout";

        Intent target = null;
        Activity mainTabs = SheinExtension.lastMainTabsActivity();
        if (mainTabs != null) {
            target = new Intent(caller, mainTabs.getClass());
        } else {
            try {
                target = caller.getPackageManager()
                        .getLaunchIntentForPackage(caller.getPackageName());
            } catch (Throwable ignored) {
            }
        }
        if (target == null) {
            pendingScreen = null;
            openEditorAfterCapture(caller, screen, "no_main");
            return;
        }
        target.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            caller.startActivity(target);
            caller.finish();
            scheduleAutoCaptureTick(350L);
        } catch (Throwable t) {
            Log.w(TAG, "auto capture launch fail", t);
            pendingScreen = null;
            openEditorAfterCapture(caller, screen, "no_main");
        }
    }

    static void onActivityResumed(Activity a) {
        if (pendingScreen == null || a == null) return;
        if (SheinExtension.isMainTabsActivity(a)) {
            pendingSawMainTabs = true;
            scheduleAutoCaptureTick(250L);
        } else if (pendingSawMainTabs
                && !(a instanceof SettingsActivity)) {
            // The user navigated elsewhere after returning to SHEIN;
            // cancel quietly instead of stealing focus back.
            cancelAutoCapture();
        }
    }

    private static void cancelAutoCapture() {
        pendingScreen = null;
        pendingMatchedAt = 0;
        pendingSawMainTabs = false;
        lastAppliedSignature = "";
    }

    private static void scheduleAutoCaptureTick(long delayMs) {
        if (pendingLoopScheduled || pendingScreen == null) return;
        pendingLoopScheduled = true;
        main.postDelayed(new Runnable() {
            public void run() {
                pendingLoopScheduled = false;
                autoCaptureTick();
            }
        }, delayMs);
    }

    private static void autoCaptureTick() {
        final String targetScreen = pendingScreen;
        if (targetScreen == null) return;
        long now = System.currentTimeMillis();
        if (now > pendingDeadline) {
            String reason = lastAutoReason;
            Context ctx = SheinExtension.appContext();
            cancelAutoCapture();
            if (ctx != null) openEditorAfterCapture(ctx, targetScreen, reason);
            return;
        }
        if (captureInFlight && now - captureStartedAt < 6000L) {
            scheduleAutoCaptureTick(AUTO_CAPTURE_POLL_MS);
            return;
        }
        final Activity a = SheinExtension.currentActivity();
        if (a == null) {
            scheduleAutoCaptureTick(AUTO_CAPTURE_POLL_MS);
            return;
        }
        if (!SheinExtension.isMainTabsActivity(a)) {
            if (pendingSawMainTabs) {
                cancelAutoCapture();
                return;
            }
            scheduleAutoCaptureTick(AUTO_CAPTURE_POLL_MS);
            return;
        }
        pendingSawMainTabs = true;
        if (a.getWindow() == null) {
            scheduleAutoCaptureTick(AUTO_CAPTURE_POLL_MS);
            return;
        }
        final View decor = a.getWindow().getDecorView();
        if (decor.getWidth() <= 0 || decor.getHeight() <= 0) {
            scheduleAutoCaptureTick(AUTO_CAPTURE_POLL_MS);
            return;
        }

        // Restore any hidden/reordered views before screen detection so
        // hidden anchor sections (like "Mis pedidos") remain visible
        // for both detection and the fresh capture.
        if (!modified.isEmpty()) {
            restoreAllModified();
            pendingMatchedAt = 0;
            scheduleAutoCaptureTick(AUTO_CAPTURE_POLL_MS);
            return;
        }

        String text = visibleText(decor, decor);
        if (isLoginScreenText(text)) {
            lastAutoReason = "login";
            scheduleAutoCaptureTick(AUTO_CAPTURE_POLL_MS);
            return;
        }

        String screen = detectScreen(a, decor);
        if (!targetScreen.equals(screen)) {
            lastAutoReason = "wrong_tab";
            if (pendingTabClicks < 2 && now - pendingLastTabClickAt >= 1400L) {
                pendingLastTabClickAt = now;
                pendingTabClicks++;
                trySelectTab(decor, targetScreen);
                pendingMatchedAt = 0;
            }
            scheduleAutoCaptureTick(AUTO_CAPTURE_POLL_MS);
            return;
        }

        ViewGroup container = findScrollContainer(decor);
        if (container != null && container.canScrollVertically(-1)
                && !pendingScrollResetTried) {
            pendingScrollResetTried = true;
            scrollToTop(container);
            pendingMatchedAt = 0;
            scheduleAutoCaptureTick(450L);
            return;
        }

        List<Section> sections = detectSections(targetScreen, decor);
        if (sections.size() < 2) {
            requestWebSections(targetScreen, decor);
            List<Section> fromWeb = freshWebSections(targetScreen);
            if (fromWeb != null && fromWeb.size() >= 2) {
                sections = fromWeb;
            }
        }
        if (sections.size() < 2) {
            lastAutoReason = "no_sections";
            scheduleAutoCaptureTick(AUTO_CAPTURE_POLL_MS);
            return;
        }

        if (pendingMatchedAt == 0) {
            pendingMatchedAt = now;
            scheduleAutoCaptureTick(AUTO_CAPTURE_SETTLE_MS);
            return;
        }
        if (now - pendingMatchedAt < AUTO_CAPTURE_SETTLE_MS) {
            scheduleAutoCaptureTick(AUTO_CAPTURE_POLL_MS);
            return;
        }

        lastAutoReason = "capture_failed";
        final Context appContext = a.getApplicationContext();
        captureAndSave(a, decor, targetScreen, sections,
                sectionsSignature(sections), new SaveCallback() {
                    public void onDone(boolean ok, String error) {
                        if (ok) {
                            cancelAutoCapture();
                            openEditorAfterCapture(appContext, targetScreen,
                                    null);
                        } else if (pendingScreen != null) {
                            lastAutoReason = error != null
                                    ? error : "capture_failed";
                            pendingMatchedAt = 0;
                            scheduleAutoCaptureTick(AUTO_CAPTURE_POLL_MS);
                        }
                    }
                });
    }

    private static boolean trySelectTab(View decor, String screen) {
        String[] targets = SCREEN_PROFILE.equals(screen)
                ? new String[]{"yo", "me", "perfil", "profile"}
                : new String[]{"comprar", "shop", "inicio", "home"};
        float density = decor.getResources().getDisplayMetrics().density;
        int decorWidth = decor.getWidth();
        int[] decorLoc = new int[2];
        decor.getLocationOnScreen(decorLoc);
        int bottomThreshold = decorLoc[1] + decor.getHeight()
                - (int) (100 * density);
        int[] loc = new int[2];
        List<View> all = new ArrayList<>();
        collectVisibleViews(decor, decor, all);
        for (View v : all) {
            if (!v.isShown() || v.getAlpha() <= 0.01f) continue;
            v.getLocationOnScreen(loc);
            if (loc[1] < bottomThreshold) continue;
            String label = viewLabelNorm(v);
            if (label.isEmpty()) continue;
            boolean match = false;
            for (String target : targets) {
                if (label.equals(target)) {
                    match = true;
                    break;
                }
            }
            if (!match) continue;
            View cur = v;
            for (int i = 0; i < 5 && cur != null && cur != decor; i++) {
                if (cur.isClickable() && cur.isEnabled()
                        && cur.getWidth() > 0
                        && cur.getWidth() < decorWidth * 0.35f) {
                    try {
                        return cur.performClick();
                    } catch (Throwable ignored) {
                        return false;
                    }
                }
                cur = cur.getParent() instanceof View
                        ? (View) cur.getParent() : null;
            }
        }
        return false;
    }

    private static void scrollToTop(ViewGroup container) {
        try {
            if (container.getClass().getName().contains("RecyclerView")) {
                Method method = container.getClass()
                        .getMethod("scrollToPosition", int.class);
                method.invoke(container, 0);
                return;
            }
        } catch (Throwable ignored) {
        }
        try {
            container.scrollTo(0, 0);
        } catch (Throwable ignored) {
        }
    }

    private static void openEditorAfterCapture(Context context, String screen,
                                               String errorReason) {
        try {
            Intent intent = new Intent(context, SettingsActivity.class);
            intent.putExtra("customizeScreen", screen);
            intent.putExtra("autoCaptureDone", true);
            if (errorReason != null) {
                intent.putExtra("autoCaptureError", errorReason);
            }
            if (!(context instanceof Activity)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(intent);
        } catch (Throwable t) {
            Log.w(TAG, "reopen editor fail", t);
        }
    }

    private static List<Section> copySections(List<Section> sections) {
        List<Section> out = new ArrayList<>();
        for (Section s : sections) {
            Section copy = new Section();
            copy.key = s.key;
            copy.label = s.label;
            copy.left = s.left;
            copy.top = s.top;
            copy.right = s.right;
            copy.bottom = s.bottom;
            for (Item item : s.items) {
                Item itemCopy = new Item();
                itemCopy.key = item.key;
                itemCopy.label = item.label;
                itemCopy.left = item.left;
                itemCopy.top = item.top;
                itemCopy.right = item.right;
                itemCopy.bottom = item.bottom;
                copy.items.add(itemCopy);
            }
            out.add(copy);
        }
        return out;
    }

    private interface BitmapCallback {
        void onBitmap(Bitmap bitmap);
    }

    /** True when sampled pixels across the bitmap are all identical. */
    private static boolean isBlankBitmap(Bitmap bitmap) {
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        if (w <= 0 || h <= 0) return true;
        int first = bitmap.getPixel(w / 2, h / 2);
        int cols = 8;
        int rows = 16;
        for (int r = 0; r < rows; r++) {
            int y = Math.min(h - 1, (h * (r * 2 + 1)) / (rows * 2));
            for (int c = 0; c < cols; c++) {
                int x = Math.min(w - 1, (w * (c * 2 + 1)) / (cols * 2));
                if (bitmap.getPixel(x, y) != first) return false;
            }
        }
        return true;
    }

    /**
     * Captures the window with PixelCopy (it includes WebView/H5
     * content), falling back to drawing the decor view if PixelCopy
     * is unavailable, fails, times out, or returns a blank frame.
     */
    private static void captureBitmap(final Activity activity, final View decor,
                                      final BitmapCallback callback) {
        final int width = decor.getWidth();
        final int height = decor.getHeight();
        if (width <= 0 || height <= 0 || activity.getWindow() == null) {
            callback.onBitmap(null);
            return;
        }
        final Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap(width, height,
                    Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
            callback.onBitmap(null);
            return;
        }
        final AtomicBoolean finished = new AtomicBoolean(false);
        final Runnable timeout = new Runnable() {
            public void run() {
                if (finished.compareAndSet(false, true)) {
                    drawFallback(decor, bitmap, callback);
                }
            }
        };
        try {
            Class<?> pixelCopy = Class.forName("android.view.PixelCopy");
            Class<?> listenerClass = Class.forName(
                    "android.view.PixelCopy$OnPixelCopyFinishedListener");
            Object listener = Proxy.newProxyInstance(
                    LayoutCustomizer.class.getClassLoader(),
                    new Class<?>[]{listenerClass},
                    new InvocationHandler() {
                        public Object invoke(Object proxy, Method method,
                                             Object[] args) {
                            String name = method.getName();
                            if ("hashCode".equals(name)) {
                                return System.identityHashCode(proxy);
                            }
                            if ("equals".equals(name)) {
                                return proxy == (args != null && args.length > 0
                                        ? args[0] : null);
                            }
                            if ("toString".equals(name)) {
                                return "PixelCopyListener";
                            }
                            if (!finished.compareAndSet(false, true)) {
                                return null;
                            }
                            main.removeCallbacks(timeout);
                            int result = args != null && args.length > 0
                                    && args[0] instanceof Integer
                                    ? (Integer) args[0] : -1;
                            if (result == 0 && !isBlankBitmap(bitmap)) {
                                callback.onBitmap(bitmap);
                            } else {
                                drawFallback(decor, bitmap, callback);
                            }
                            return null;
                        }
                    });
            Method request = pixelCopy.getMethod("request",
                    android.view.Window.class, Bitmap.class,
                    listenerClass, Handler.class);
            main.postDelayed(timeout, 2500L);
            request.invoke(null, activity.getWindow(), bitmap, listener, main);
        } catch (Throwable t) {
            main.removeCallbacks(timeout);
            if (finished.compareAndSet(false, true)) {
                drawFallback(decor, bitmap, callback);
            }
        }
    }

    private static void drawFallback(final View decor, final Bitmap bitmap,
                                     final BitmapCallback callback) {
        Runnable task = new Runnable() {
            public void run() {
                try {
                    bitmap.eraseColor(Color.WHITE);
                    Canvas canvas = new Canvas(bitmap);
                    decor.draw(canvas);
                    callback.onBitmap(isBlankBitmap(bitmap) ? null : bitmap);
                } catch (Throwable t) {
                    callback.onBitmap(null);
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            main.post(task);
        }
    }

    private static void saveCapture(final Context context, final String screen,
                                    final Bitmap bitmap,
                                    final List<Section> sections,
                                    final int decorWidth,
                                    final int decorHeight,
                                    final String signature,
                                    final SaveCallback done) {
        new Thread(new Runnable() {
            public void run() {
                boolean ok = false;
                String error = "save_failed";
                Bitmap scaled = bitmap;
                try {
                    int targetWidth = Math.min(720, bitmap.getWidth());
                    float scale = targetWidth / (float) bitmap.getWidth();
                    if (scale < 1f) {
                        scaled = Bitmap.createScaledBitmap(bitmap, targetWidth,
                                Math.max(1, Math.round(
                                        bitmap.getHeight() * scale)), true);
                    }
                    File file = captureFile(context, screen);
                    File parent = file.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    File tmp = new File(file.getAbsolutePath() + ".tmp");
                    FileOutputStream out = new FileOutputStream(tmp);
                    boolean compressed = scaled.compress(
                            Bitmap.CompressFormat.PNG, 100, out);
                    out.flush();
                    out.close();
                    if (!compressed) {
                        tmp.delete();
                        error = "compress_failed";
                    } else {
                        boolean moved = tmp.renameTo(file);
                        if (!moved) {
                            if (file.exists()) file.delete();
                            moved = tmp.renameTo(file);
                        }
                        if (!moved) {
                            tmp.delete();
                            error = "rename_failed";
                        } else {
                            float boundScale = scaled.getWidth()
                                    / (float) Math.max(1, decorWidth);
                            List<Section> scaledSections = new ArrayList<>();
                            for (Section s : sections) {
                                Section copy = new Section();
                                copy.key = s.key;
                                copy.label = s.label;
                                copy.left = Math.round(s.left * boundScale);
                                copy.top = Math.round(s.top * boundScale);
                                copy.right = Math.round(s.right * boundScale);
                                copy.bottom = Math.round(s.bottom * boundScale);
                                copy.right = Math.min(copy.right,
                                        scaled.getWidth());
                                copy.bottom = Math.min(copy.bottom,
                                        scaled.getHeight());
                                for (Item item : s.items) {
                                    Item itemCopy = new Item();
                                    itemCopy.key = item.key;
                                    itemCopy.label = item.label;
                                    itemCopy.left = Math.round(
                                            item.left * boundScale);
                                    itemCopy.top = Math.round(
                                            item.top * boundScale);
                                    itemCopy.right = Math.min(
                                            scaled.getWidth(), Math.round(
                                                    item.right * boundScale));
                                    itemCopy.bottom = Math.min(
                                            scaled.getHeight(), Math.round(
                                                    item.bottom * boundScale));
                                    if (itemCopy.right > itemCopy.left
                                            && itemCopy.bottom
                                                    > itemCopy.top) {
                                        copy.items.add(itemCopy);
                                    }
                                }
                                if (copy.height() > 0) scaledSections.add(copy);
                            }
                            if (scaledSections.isEmpty()) {
                                file.delete();
                                error = "no_sections";
                            } else {
                                storeCaptureMeta(screen, scaledSections,
                                        scaled.getWidth(), scaled.getHeight());
                                lastCaptureSignature.put(screen, signature);
                                ok = true;
                                error = null;
                            }
                        }
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "save capture fail", t);
                } finally {
                    captureInFlight = false;
                }
                final boolean resultOk = ok;
                final String resultError = error;
                if (done != null) {
                    main.post(new Runnable() {
                        public void run() {
                            done.onDone(resultOk, resultError);
                        }
                    });
                }
            }
        }).start();
    }

    // ---------- applying the saved layout (native views) ----------

    private static void applyLayout(String screen, List<Section> sections) {
        List<String> order = savedOrder(screen);
        Set<String> hidden = savedHidden(screen);
        Set<String> hiddenItems = savedHiddenItems(screen);
        if (order.isEmpty() && hidden.isEmpty() && hiddenItems.isEmpty()) {
            if (!modified.isEmpty()) restoreLayoutModified();
            return;
        }
        List<Section> desired = desiredOrder(sections, order);

        StringBuilder signature = new StringBuilder(screen);
        for (Section s : desired) {
            // Volatile feed cards change key every scan; including
            // them made the signature never match and re-applied the
            // whole layout (with translations) endlessly.
            if (isVolatileFeedSection(screen, s)) continue;
            signature.append('|').append(s.key)
                    .append(hidden.contains(s.key) ? ":h" : ":v");
            for (Item item : s.items) {
                signature.append(',').append(item.key)
                        .append(hiddenItems.contains(
                                s.key + "/" + item.key) ? ":h" : ":v");
            }
        }
        // Still run when the signature matches but views were recycled
        // (a tracked view now shows a different section).
        boolean recycled = false;
        synchronized (modified) {
            for (Map.Entry<View, Original> entry : modified.entrySet()) {
                View view = entry.getKey();
                String key = entry.getValue().key;
                if (key != null && key.startsWith("extra:")) continue;
                if (view.isAttachedToWindow()
                        && !sectionContains(desired, view, key)) {
                    recycled = true;
                    break;
                }
            }
        }
        // New holder views for the same sections (recycled list) also
        // need the layout applied even when the signature is unchanged.
        if (!recycled) {
            for (Section section : desired) {
                boolean hide = hidden.contains(section.key);
                for (View view : section.views) {
                    if (hide && view.getVisibility() != View.GONE) {
                        recycled = true;
                        break;
                    }
                    if (!hide && modified.containsKey(view)
                            && view.getVisibility() == View.GONE) {
                        recycled = true;
                        break;
                    }
                }
                if (!recycled && !hide) {
                    for (Item item : section.items) {
                        if (item.view == null) continue;
                        boolean hideItem = hiddenItems.contains(
                                section.key + "/" + item.key);
                        if (hideItem
                                && item.view.getVisibility() != View.GONE) {
                            recycled = true;
                            break;
                        }
                        if (!hideItem && modified.containsKey(item.view)
                                && item.view.getVisibility() == View.GONE) {
                            recycled = true;
                            break;
                        }
                    }
                }
                if (recycled) break;
            }
        }
        if (!recycled && signature.toString().equals(lastAppliedSignature)) {
            return;
        }
        lastAppliedSignature = signature.toString();

        // Restore anything we modified that is now showing different
        // content (recycled holders). Off-screen holders keep their
        // record: restoring them was another flicker source, and the
        // per-view guard gives them back if they reappear changed.
        restoreStaleModified(desired, hiddenItems);

        // Hide / show whole sections, then single items inside the
        // visible ones. Idempotent: already-hidden views are left
        // exactly as they are, never restored first.
        for (Section section : desired) {
            boolean hide = hidden.contains(section.key);
            for (View view : section.views) {
                if (hide) {
                    hideView(view, section.key);
                } else {
                    Original original = modified.get(view);
                    if (original == null || original.key == null
                            || !original.key.startsWith("extra:")) {
                        restoreView(view);
                    }
                }
            }
            if (!hide) {
                boolean anyItemHidden = false;
                for (Item item : section.items) {
                    if (item.view == null) continue;
                    if (hiddenItems.contains(section.key + "/" + item.key)) {
                        anyItemHidden = true;
                        hideView(item.view,
                                "item:" + section.key + "/" + item.key);
                    } else {
                        Original original = modified.get(item.view);
                        if (original != null && original.key != null
                                && original.key.startsWith("item:")) {
                            restoreView(item.view);
                        }
                    }
                }
                fitSectionHolder(section, anyItemHidden);
            }
        }

        // Reorder only what the user actually ordered. Translating
        // every detected section (including volatile feed cards)
        // on every scan left ghost duplicates over the products.
        if (!order.isEmpty()) {
            List<Section> ordered = new ArrayList<>();
            for (Section s : desired) {
                if (order.contains(s.key)
                        && !isVolatileFeedSection(screen, s)) {
                    ordered.add(s);
                }
            }
            ViewGroup parent = commonParent(ordered);
            if (parent != null
                    && parent instanceof android.widget.LinearLayout) {
                reorderLinearChildren(parent, ordered);
            } else {
                reorderByTranslation(ordered, hidden);
            }
        }
    }

    /** Unknown product-feed card: identity changes as it recycles. */
    private static boolean isVolatileFeedSection(String screen,
                                                 Section section) {
        if ("wallet_row".equals(section.key)
                || "orders".equals(section.key)
                || "services".equals(section.key)
                || "game_card".equals(section.key)
                || "saver_club".equals(section.key)
                || "email_points".equals(section.key)
                || "wishlist".equals(section.key)) {
            return false;
        }
        String text = "";
        for (View v : section.views) text += visibleText(v) + " ";
        return isSponsoredText(text)
                || (SCREEN_PROFILE.equals(screen) && isProductLike(text)
                        && !isFunctionalProfileText(text));
    }

    private static List<Section> desiredOrder(List<Section> sections,
                                              List<String> order) {
        if (order.isEmpty()) return new ArrayList<>(sections);
        Map<String, Section> byKey = new LinkedHashMap<>();
        for (Section s : sections) byKey.put(s.key, s);
        List<Section> out = new ArrayList<>();
        for (String key : order) {
            Section s = byKey.remove(key);
            if (s != null) out.add(s);
        }
        out.addAll(byKey.values());
        return out;
    }

    private static boolean sectionContains(List<Section> sections, View view,
                                           String key) {
        for (Section s : sections) {
            if (s.key.equals(key) && s.views.contains(view)) return true;
        }
        return false;
    }

    private static ViewGroup commonParent(List<Section> sections) {
        ViewGroup parent = null;
        for (Section s : sections) {
            for (View v : s.views) {
                if (!(v.getParent() instanceof ViewGroup)) return null;
                ViewGroup p = (ViewGroup) v.getParent();
                if (parent == null) parent = p;
                else if (parent != p) return null;
            }
        }
        return parent;
    }

    /** Real reorder inside a LinearLayout, only when it changes. */
    private static void reorderLinearChildren(ViewGroup parent,
                                              List<Section> desired) {
        List<View> wanted = new ArrayList<>();
        for (Section s : desired) wanted.addAll(s.views);
        List<View> current = new ArrayList<>();
        int firstIndex = -1;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (wanted.contains(child)) {
                if (firstIndex < 0) firstIndex = i;
                current.add(child);
            }
        }
        if (firstIndex < 0 || current.equals(wanted)) return;
        for (View v : wanted) parent.removeView(v);
        int index = Math.min(firstIndex, parent.getChildCount());
        for (View v : wanted) parent.addView(v, index++);
    }

    /**
     * Visual reorder for RecyclerView-like parents: each visible
     * section is translated to the slot it should occupy. Layout
     * tops are recovered by subtracting the current translation, so
     * re-applying on every scan is stable.
     */
    private static void reorderByTranslation(List<Section> desired,
                                             Set<String> hidden) {
        List<Section> visible = new ArrayList<>();
        for (Section s : desired) {
            if (!hidden.contains(s.key)) visible.add(s);
        }
        if (visible.size() < 2) return;
        // Natural order = current layout order.
        List<Section> natural = new ArrayList<>(visible);
        Collections.sort(natural, new Comparator<Section>() {
            public int compare(Section a, Section b) {
                return layoutTop(a) - layoutTop(b);
            }
        });
        boolean sameOrder = true;
        for (int i = 0; i < visible.size(); i++) {
            if (visible.get(i) != natural.get(i)) {
                sameOrder = false;
                break;
            }
        }
        if (sameOrder) {
            for (Section s : visible) {
                for (View v : s.views) {
                    if (v.getTranslationY() != 0f) v.setTranslationY(0f);
                }
            }
            return;
        }
        int slotTop = layoutTop(natural.get(0));
        // Gaps between consecutive natural sections, reused per slot.
        List<Integer> gaps = new ArrayList<>();
        for (int i = 1; i < natural.size(); i++) {
            int gap = layoutTop(natural.get(i))
                    - (layoutTop(natural.get(i - 1))
                            + natural.get(i - 1).height());
            gaps.add(Math.max(0, Math.min(gap, 64)));
        }
        int cursor = slotTop;
        for (int i = 0; i < visible.size(); i++) {
            Section section = visible.get(i);
            int offset = cursor - layoutTop(section);
            for (View v : section.views) {
                rememberOriginal(v, section.key);
                v.setTranslationY(offset);
            }
            cursor += section.height();
            if (i < gaps.size()) cursor += gaps.get(i);
        }
    }

    private static int layoutTop(Section section) {
        // Screen top minus the translation we applied = layout top.
        float translation = section.views.isEmpty()
                ? 0f : section.views.get(0).getTranslationY();
        return Math.round(section.top - translation);
    }

    /**
     * Collapses a view so what follows fills its space: height and
     * margins to zero plus GONE, no blank gap left behind. Fully
     * idempotent: an already-collapsed view is not touched again,
     * so re-applying never triggers another layout pass (that was
     * part of the endless-refresh loop in recycled lists).
     */
    private static void collapseView(View view) {
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        boolean changed = false;
        if (lp != null) {
            if (lp.height != 0) {
                lp.height = 0;
                changed = true;
            }
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mlp =
                        (ViewGroup.MarginLayoutParams) lp;
                if (mlp.leftMargin != 0 || mlp.topMargin != 0
                        || mlp.rightMargin != 0
                        || mlp.bottomMargin != 0) {
                    mlp.setMargins(0, 0, 0, 0);
                    changed = true;
                }
            }
            if (changed) view.setLayoutParams(lp);
        }
        // Padding and minimum height also keep a blank band where
        // the section was; zero them so the next visible section
        // truly fills the space.
        if (view.getPaddingLeft() != 0 || view.getPaddingTop() != 0
                || view.getPaddingRight() != 0
                || view.getPaddingBottom() != 0) {
            view.setPadding(0, 0, 0, 0);
            changed = true;
        }
        if (view.getMinimumHeight() != 0) {
            view.setMinimumHeight(0);
            changed = true;
        }
        if (view.getVisibility() != View.GONE) {
            view.setVisibility(View.GONE);
            changed = true;
        }
        if (view.getTranslationY() != 0f) {
            view.setTranslationY(0f);
            changed = true;
        }
        // Only ask for layout when something actually changed:
        // unconditional requestLayout fed the listeners that
        // re-ran this pass forever while anything was hidden.
        if (changed) {
            ViewGroup parent = view.getParent() instanceof ViewGroup
                    ? (ViewGroup) view.getParent() : null;
            if (parent != null) parent.requestLayout();
        }
    }

    /** Collapses a view and remembers how to bring it back exactly. */
    private static void hideView(View view, String key) {
        rememberOriginal(view, key);
        Original original = modified.get(view);
        if (original != null) original.hiddenByUs = true;
        guardView(view);
        collapseView(view);
        // The section view is often an inner card: the holder root
        // the RecyclerView measures keeps its fixed height and
        // leaves the blank band Kyra sees (huge gap under the
        // profile header). Collapse the holder root too when it
        // holds only this section.
        View holder = holderRoot(view);
        if (holder != null && holder != view
                && (holderHoldsOnly(holder, view)
                        || holderTallerWithoutAnchors(holder, view))) {
            Original existing = modified.get(holder);
            if (existing == null || (existing.key != null
                    && existing.key.endsWith("#holder"))) {
                rememberOriginal(holder, key + "#holder");
                Original holderOriginal = modified.get(holder);
                if (holderOriginal != null) {
                    holderOriginal.hiddenByUs = true;
                }
                guardView(holder);
                collapseView(holder);
            }
        }
    }

    /** Direct child of a RecyclerView/scroll container above view. */
    private static View holderRoot(View view) {
        View cur = view;
        for (int i = 0; i < 8; i++) {
            if (!(cur.getParent() instanceof ViewGroup)) return null;
            ViewGroup parent = (ViewGroup) cur.getParent();
            String cls = parent.getClass().getName();
            if (cls.contains("RecyclerView")
                    || cls.contains("ScrollView")
                    || cls.contains("NestedScroll")) {
                return cur;
            }
            cur = parent;
        }
        return null;
    }

    /** True when the holder shows nothing beyond the hidden view. */
    private static boolean holderHoldsOnly(View holder, View view) {
        String holderText = visibleText(holder);
        String viewText = visibleText(view);
        if (holderText.isEmpty()) return true;
        String[] anchors = {"mis pedidos", "cupones", "cartera",
                "servicio al cliente", "lista de deseos",
                "check in diario", "mi perfil"};
        for (String anchor : anchors) {
            if (holderText.contains(anchor)
                    && !viewText.contains(anchor)) {
                return false;
            }
        }
        return holderText.length() <= viewText.length() + 24;
    }

    /** Holder much taller than the hidden view, no extra anchors. */
    private static boolean holderTallerWithoutAnchors(View holder,
                                                      View view) {
        if (holder.getHeight() <= view.getHeight() * 3 / 2 + 24) {
            return false;
        }
        String holderText = visibleText(holder);
        String viewText = visibleText(view);
        String[] anchors = {"mis pedidos", "cupones", "cartera",
                "servicio al cliente", "lista de deseos",
                "check in diario", "mi perfil", "puntos"};
        for (String anchor : anchors) {
            if (holderText.contains(anchor)
                    && !viewText.contains(anchor)) {
                return false;
            }
        }
        return true;
    }

    /**
     * A section card with some tiles hidden keeps the fixed height
     * the adapter gave its holder (near-empty Check-in card). Let
     * the holder wrap its remaining content; restored exactly when
     * nothing is hidden inside any more.
     */
    private static void fitSectionHolder(Section section,
                                         boolean anyItemHidden) {
        if (section.views.isEmpty()) return;
        View holder = holderRoot(section.views.get(0));
        if (holder == null) holder = section.views.get(0);
        if (!anyItemHidden) {
            Original existing = modified.get(holder);
            if (existing != null && existing.key != null
                    && existing.key.endsWith("#fit")) {
                restoreView(holder);
            }
            return;
        }
        Original existing = modified.get(holder);
        if (existing != null && existing.key != null
                && !existing.key.endsWith("#fit")) {
            return;
        }
        rememberOriginal(holder, section.key + "#fit");
        ViewGroup.LayoutParams lp = holder.getLayoutParams();
        if (lp != null && lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            holder.setLayoutParams(lp);
            holder.requestLayout();
        }
        for (View sectionView : section.views) {
            ViewGroup.LayoutParams slp = sectionView.getLayoutParams();
            if (slp != null && slp.height > 0
                    && modified.get(sectionView) == null) {
                slp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                sectionView.setLayoutParams(slp);
                sectionView.requestLayout();
            }
        }
    }

    private static void rememberOriginal(View view, String key) {
        synchronized (modified) {
            Original original = modified.get(view);
            if (original == null) {
                original = new Original();
                original.visibility = view.getVisibility();
                ViewGroup.LayoutParams lp = view.getLayoutParams();
                original.layoutHeight = lp != null ? lp.height : -2;
                original.measuredWidth = view.getWidth();
                original.measuredHeight = view.getHeight();
                original.translationY = view.getTranslationY();
                original.alpha = view.getAlpha();
                original.padLeft = view.getPaddingLeft();
                original.padTop = view.getPaddingTop();
                original.padRight = view.getPaddingRight();
                original.padBottom = view.getPaddingBottom();
                original.minHeight = view.getMinimumHeight();
                if (lp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams mlp =
                            (ViewGroup.MarginLayoutParams) lp;
                    original.marginLeft = mlp.leftMargin;
                    original.marginTop = mlp.topMargin;
                    original.marginRight = mlp.rightMargin;
                    original.marginBottom = mlp.bottomMargin;
                }
                modified.put(view, original);
            } else if (view.getVisibility() != View.GONE
                    && view.getHeight() > 0) {
                original.measuredWidth = view.getWidth();
                original.measuredHeight = view.getHeight();
            }
            original.key = key;
        }
    }

    private static void restoreView(View view) {
        Original original;
        synchronized (modified) {
            original = modified.remove(view);
        }
        if (original == null) return;
        if (original.key != null && !original.key.endsWith("#holder")
                && !original.key.endsWith("#fit")) {
            View holder = holderRoot(view);
            if (holder != null && holder != view) {
                Original holderOriginal = modified.get(holder);
                if (holderOriginal != null
                        && holderOriginal.key != null
                        && (holderOriginal.key.equals(
                                original.key + "#holder")
                            || holderOriginal.key.endsWith("#fit"))) {
                    restoreView(holder);
                }
            }
        }
        try {
            ViewGroup.LayoutParams lp = view.getLayoutParams();
            boolean changed = false;
            if (lp != null && lp.height != original.layoutHeight) {
                lp.height = original.layoutHeight;
                changed = true;
            }
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mlp =
                        (ViewGroup.MarginLayoutParams) lp;
                if (mlp.leftMargin != original.marginLeft
                        || mlp.topMargin != original.marginTop
                        || mlp.rightMargin != original.marginRight
                        || mlp.bottomMargin != original.marginBottom) {
                    mlp.setMargins(original.marginLeft,
                            original.marginTop, original.marginRight,
                            original.marginBottom);
                    changed = true;
                }
            }
            if (changed) view.setLayoutParams(lp);
            view.setPadding(original.padLeft, original.padTop,
                    original.padRight, original.padBottom);
            view.setMinimumHeight(original.minHeight);
            view.setVisibility(original.visibility);
            view.setTranslationY(original.translationY);
            view.setAlpha(original.alpha);
        } catch (Throwable ignored) {
        }
    }

    private static void restoreStaleModified(List<Section> desired,
                                             Set<String> hiddenItems) {
        List<View> stale = new ArrayList<>();
        synchronized (modified) {
            for (Map.Entry<View, Original> entry : modified.entrySet()) {
                View view = entry.getKey();
                String key = entry.getValue().key;
                if (key == null || key.startsWith("extra:")) continue;
                boolean current;
                if (key.startsWith("item:")) {
                    String rest = key.substring(5);
                    current = hiddenItems.contains(rest)
                            && itemViewPresent(desired, view, rest);
                } else {
                    current = sectionContains(desired, view, key);
                }
                if (current) continue;
                // Only give back holders that are on screen showing
                // something else. A holder that scrolled off keeps
                // its record, so the hidden section does not pop
                // back in when it returns.
                if (view.isAttachedToWindow()
                        && (view.isShown()
                        || view.getVisibility() == View.GONE)) {
                    stale.add(view);
                }
            }
        }
        for (View view : stale) restoreView(view);
    }

    private static boolean itemViewPresent(List<Section> sections, View view,
                                           String sectionItem) {
        for (Section section : sections) {
            for (Item item : section.items) {
                if (item.view == view
                        && sectionItem.equals(section.key + "/" + item.key)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Restores layout views only; extra-switch views stay as they are. */
    private static void restoreLayoutModified() {
        List<View> views = new ArrayList<>();
        synchronized (modified) {
            for (Map.Entry<View, Original> entry : modified.entrySet()) {
                String key = entry.getValue().key;
                if (key == null || !key.startsWith("extra:")) {
                    views.add(entry.getKey());
                }
            }
        }
        for (View view : views) restoreView(view);
        lastAppliedSignature = "";
    }

    static void restoreAllModified() {
        List<View> views;
        synchronized (modified) {
            views = new ArrayList<>(modified.keySet());
        }
        for (View view : views) restoreView(view);
        lastAppliedSignature = "";
    }

    // ---------- WebView / H5 fallback (home tab can be a web page) ----------

    private static final String WEB_BLOCKS_JS =
            "function norm(s){return (s||'').toString().normalize('NFD')"
            + ".replace(/[\\u0300-\\u036f]/g,'').toLowerCase();}"
            + "function slug(s){var w=norm(s).split(/[^a-z0-9]+/);var out=[];"
            + "for(var i=0;i<w.length&&out.length<5;i++){"
            + "if(w[i]&&!/^[0-9]+$/.test(w[i]))out.push(w[i]);}"
            + "return out.join('_').substring(0,48);}"
            + "function blocks(){"
            + "var els=document.querySelectorAll('div,section,article,li');"
            + "var cand=[];"
            + "for(var i=0;i<els.length;i++){var e=els[i];"
            + "var r=e.getBoundingClientRect();"
            + "var hidden=e.dataset&&e.dataset.morpheHidden==='1';"
            + "if(r.width<window.innerWidth*0.82)continue;"
            + "if(!hidden&&(r.height<36||r.height>window.innerHeight*0.45))continue;"
            + "if(r.bottom<0||r.top>window.innerHeight)continue;"
            + "var text=norm(e.innerText||e.textContent||'');"
            + "if(text.trim().length<2&&!hidden)continue;"
            + "if(r.top>window.innerHeight-90&&text.indexOf('comprar')>=0"
            + "&&text.indexOf('trends')>=0)continue;"
            + "if(text.indexOf('mi perfil')>=0&&text.indexOf('mis pedidos')<0"
            + "&&r.height<window.innerHeight*0.2)continue;"
            + "cand.push({e:e,r:r,text:text});}"
            + "cand.sort(function(a,b){return b.r.width*b.r.height"
            + "-a.r.width*a.r.height;});"
            + "var kept=[];"
            + "for(var i=0;i<cand.length;i++){var c=cand[i];var inside=false;"
            + "for(var j=0;j<kept.length;j++){var k=kept[j];"
            + "var ox=Math.min(c.r.right,k.r.right)-Math.max(c.r.left,k.r.left);"
            + "var oy=Math.min(c.r.bottom,k.r.bottom)-Math.max(c.r.top,k.r.top);"
            + "if(ox>0&&oy>0&&ox*oy>0.6*c.r.width*Math.max(1,c.r.height))"
            + "{inside=true;break;}}"
            + "if(!inside)kept.push(c);}"
            + "kept.sort(function(a,b){return a.r.top-b.r.top;});"
            + "for(var i=0;i<kept.length;i++){var c=kept[i];"
            + "if(!c.e.dataset.morpheKey){"
            + "c.e.dataset.morpheKey=slug(c.text)||('section_'+i);}}"
            + "for(var i=0;i<kept.length;i++)kept[i].items=itemsOf(kept[i]);"
            + "return kept;}"
            + "function itemsOf(c){"
            + "var els=c.e.querySelectorAll('a,li,div,span');"
            + "var byKey={};var out=[];"
            + "for(var i=0;i<els.length;i++){var e=els[i];"
            + "var r=e.getBoundingClientRect();"
            + "if(r.width<c.r.width*0.12||r.width>c.r.width*0.52)continue;"
            + "if(r.height<30)continue;"
            + "var label=(e.innerText||'').split('\\n')[0].trim();"
            + "if(label.length<2||label.length>48)continue;"
            + "if(/^[0-9$€£%.,+\\- ]+$/.test(label))continue;"
            + "var n=norm(label);"
            + "if(n==='ver todo'||n==='see all'||n==='promocion')continue;"
            + "var key=slug(label);if(!key||byKey[key])continue;"
            + "var inner=false;"
            + "for(var j=0;j<out.length;j++){"
            + "if(out[j].e.contains(e)||e.contains(out[j].e)){inner=true;break;}}"
            + "if(inner)continue;"
            + "byKey[key]=1;out.push({e:e,key:key,label:label,r:r});"
            + "if(out.length>=16)break;}"
            + "return out.length>=2?out:[];}";

    private static WebView largestWebView(View decor) {
        WebView best = null;
        long bestArea = 0;
        for (WebView w : SheinExtension.findWebViewsMain()) {
            if (!w.isShown()) continue;
            long area = (long) w.getWidth() * w.getHeight();
            if (area > bestArea) {
                bestArea = area;
                best = w;
            }
        }
        if (best != null && best.getWidth() < decor.getWidth() * 0.7f) {
            return null;
        }
        return best;
    }

    private static List<Section> freshWebSections(String screen) {
        Long at = webSectionsAt.get(screen);
        if (at == null || System.currentTimeMillis() - at > 15000) return null;
        return webSections.get(screen);
    }

    private static void requestWebSections(final String screen,
                                           final View decor) {
        long now = System.currentTimeMillis();
        long minInterval = pendingScreen != null ? 1200L : 3000L;
        if (now - lastWebRequestAt < minInterval) return;
        final WebView webView = largestWebView(decor);
        if (webView == null) return;
        lastWebRequestAt = now;
        final int[] decorLoc = new int[2];
        decor.getLocationOnScreen(decorLoc);
        final int[] webLoc = new int[2];
        webView.getLocationOnScreen(webLoc);
        final int offsetX = webLoc[0] - decorLoc[0];
        final int offsetY = webLoc[1] - decorLoc[1];
        final int webWidth = webView.getWidth();
        final int webHeight = webView.getHeight();
        String js = "(function(){try{" + WEB_BLOCKS_JS
                + "var list=blocks();"
                + "var out=[window.innerWidth+'|'+window.innerHeight];"
                + "for(var i=0;i<list.length&&i<24;i++){var c=list[i];"
                + "var label=(c.e.innerText||'').split('\\n')[0].trim()"
                + ".substring(0,60);"
                + "var r=c.r;"
                + "if(c.e.dataset.morpheHidden==='1'&&c.e.dataset.morpheRect){"
                + "var p=c.e.dataset.morpheRect.split(',');"
                + "r={left:+p[0],top:+p[1],right:+p[2],bottom:+p[3]};}"
                + "var items='';"
                + "for(var j=0;j<(c.items||[]).length;j++){var it=c.items[j];"
                + "if(items)items+=';';"
                + "items+=[it.key,it.label.replace(/[~;\\t\\n]/g,' '),"
                + "Math.round(it.r.left),Math.round(it.r.top),"
                + "Math.round(it.r.right),Math.round(it.r.bottom)].join('~');}"
                + "out.push([c.e.dataset.morpheKey,label,"
                + "c.text.substring(0,160).replace(/[\\t\\n]/g,' '),"
                + "Math.round(r.left),Math.round(r.top),"
                + "Math.round(r.right),Math.round(r.bottom),items]"
                + ".join('\\t'));}"
                + "return out.join('\\n');}catch(err){return '';}})()";
        try {
            webView.evaluateJavascript(js, new ValueCallback<String>() {
                public void onReceiveValue(String value) {
                    try {
                        List<Section> sections = parseWebSections(
                                screen, unescapeJsString(value), decor,
                                offsetX, offsetY, webWidth, webHeight);
                        if (sections.size() >= 2) {
                            webSections.put(screen, sections);
                            webSectionsAt.put(screen,
                                    System.currentTimeMillis());
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private static List<Section> parseWebSections(String screen, String payload,
                                                  View decor,
                                                  int offsetX, int offsetY,
                                                  int webWidth, int webHeight) {
        List<Section> out = new ArrayList<>();
        if (payload == null || payload.isEmpty()) return out;
        String[] lines = payload.split("\n");
        if (lines.length < 2) return out;
        String[] size = lines[0].split("\\|");
        if (size.length < 2) return out;
        int refW = webWidth > 0 ? webWidth : decor.getWidth();
        int refH = webHeight > 0 ? webHeight : decor.getHeight();
        float scaleX = refW / (float) Math.max(1, parseFloat(size[0]));
        float scaleY = refH / (float) Math.max(1, parseFloat(size[1]));
        for (int i = 1; i < lines.length; i++) {
            String[] parts = lines[i].split("\t", -1);
            if (parts.length < 7) continue;
            Section section = new Section();
            section.label = parts[1];
            section.key = keyFor(screen, parts[2], parts[1], i);
            if (section.key.startsWith("section_") && !parts[0].isEmpty()) {
                section.key = parts[0];
            }
            section.left = offsetX + Math.round(parseFloat(parts[3]) * scaleX);
            section.top = offsetY + Math.round(parseFloat(parts[4]) * scaleY);
            section.right = offsetX + Math.round(parseFloat(parts[5]) * scaleX);
            section.bottom = offsetY
                    + Math.round(parseFloat(parts[6]) * scaleY);
            section.left = Math.max(0, section.left);
            section.top = Math.max(0, section.top);
            section.right = Math.min(decor.getWidth(), section.right);
            section.bottom = Math.min(decor.getHeight(), section.bottom);
            if (parts.length >= 8) {
                Section rawItems = new Section();
                parseCapturedItems(rawItems, parts[7]);
                for (Item item : rawItems.items) {
                    item.left = offsetX + Math.round(item.left * scaleX);
                    item.top = offsetY + Math.round(item.top * scaleY);
                    item.right = offsetX + Math.round(item.right * scaleX);
                    item.bottom = offsetY + Math.round(item.bottom * scaleY);
                    item.left = Math.max(section.left, item.left);
                    item.top = Math.max(section.top, item.top);
                    item.right = Math.min(section.right, item.right);
                    item.bottom = Math.min(section.bottom, item.bottom);
                    if (item.right > item.left
                            && item.bottom > item.top) {
                        section.items.add(item);
                    }
                }
                if (section.items.size() < 2) section.items.clear();
            }
            if (section.height() > 0) out.add(section);
        }
        dedupeKeys(out);
        return out;
    }

    private static float parseFloat(String value) {
        try {
            return Float.parseFloat(value.trim());
        } catch (Throwable t) {
            return 0f;
        }
    }

    private static String unescapeJsString(String value) {
        if (value == null) return "";
        String s = value.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length() - 1);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char next = s.charAt(++i);
                if (next == 'n') sb.append('\n');
                else if (next == 't') sb.append('\t');
                else if (next == 'r') sb.append('\r');
                else if (next == 'u' && i + 4 < s.length()) {
                    try {
                        sb.append((char) Integer.parseInt(
                                s.substring(i + 1, i + 5), 16));
                        i += 4;
                    } catch (Throwable t) {
                        sb.append(next);
                    }
                } else {
                    sb.append(next);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Applies hide/order inside the H5 page itself. */
    private static void applyWebLayout(String screen, View decor) {
        long now = System.currentTimeMillis();
        if (now - lastWebApplyAt < 700) return;
        WebView webView = largestWebView(decor);
        if (webView == null) return;
        lastWebApplyAt = now;
        List<String> order = savedOrder(screen);
        Set<String> hidden = savedHidden(screen);
        Set<String> hiddenItems = savedHiddenItems(screen);
        String js = "(function(){try{" + WEB_BLOCKS_JS
                + "var order=" + jsArray(order) + ";"
                + "var hidden=" + jsArray(new ArrayList<>(hidden)) + ";"
                + "var hiddenItems="
                + jsArray(new ArrayList<>(hiddenItems)) + ";"
                + "window.__morpheHidden=hidden;"
                + "window.__morpheHiddenItems=hiddenItems;"
                + "if(!window.__morpheObs&&document.body){"
                + "var pending=false;"
                + "window.__morpheObs=new MutationObserver(function(){"
                + "if(pending)return;pending=true;"
                + "setTimeout(function(){pending=false;try{"
                + "var list2=blocks();"
                + "for(var i=0;i<list2.length;i++){var c2=list2[i];"
                + "if((window.__morpheHidden||[])"
                + ".indexOf(c2.e.dataset.morpheKey)>=0){"
                + "c2.e.dataset.morpheHidden='1';"
                + "c2.e.style.display='none';}"
                + "var items2=c2.items||[];"
                + "for(var j=0;j<items2.length;j++){"
                + "if((window.__morpheHiddenItems||[]).indexOf("
                + "c2.e.dataset.morpheKey+'/'+items2[j].key)>=0){"
                + "items2[j].e.dataset.morpheItemHidden='1';"
                + "items2[j].e.style.display='none';}}}"
                + "}catch(err){}},60);});"
                + "window.__morpheObs.observe(document.body,"
                + "{childList:true,subtree:true,"
                + "attributes:true,attributeFilter:['style','class']});}"
                + "var list=blocks();"
                + "var byKey={};"
                + "for(var i=0;i<list.length;i++)byKey[list[i].e.dataset.morpheKey]=list[i];"
                + "for(var i=0;i<list.length;i++){var c=list[i];var e=c.e;"
                + "if(hidden.indexOf(e.dataset.morpheKey)>=0){"
                + "if(e.dataset.morpheHidden!=='1'){"
                + "e.dataset.morpheDisplay=e.style.display||'';"
                + "e.dataset.morpheRect=[c.r.left,c.r.top,c.r.right,c.r.bottom].join(',');"
                + "e.dataset.morpheHidden='1';}"
                + "e.style.display='none';"
                + "}else if(e.dataset.morpheHidden==='1'){"
                + "e.style.display=e.dataset.morpheDisplay||'';"
                + "e.dataset.morpheHidden='';}"
                + "var items=c.items||[];"
                + "for(var j=0;j<items.length;j++){var it=items[j];"
                + "if(hiddenItems.indexOf(e.dataset.morpheKey+'/'+it.key)>=0){"
                + "if(it.e.dataset.morpheItemHidden!=='1'){"
                + "it.e.dataset.morpheItemDisplay=it.e.style.display||'';"
                + "it.e.dataset.morpheItemHidden='1';}"
                + "it.e.style.display='none';"
                + "}else if(it.e.dataset.morpheItemHidden==='1'){"
                + "it.e.style.display=it.e.dataset.morpheItemDisplay||'';"
                + "it.e.dataset.morpheItemHidden='';}}}"
                + "var visible=[];"
                + "for(var i=0;i<order.length;i++){"
                + "if(byKey[order[i]]&&hidden.indexOf(order[i])<0)"
                + "visible.push(byKey[order[i]]);}"
                + "for(var i=0;i<list.length;i++){"
                + "if(order.indexOf(list[i].e.dataset.morpheKey)<0"
                + "&&hidden.indexOf(list[i].e.dataset.morpheKey)<0)"
                + "visible.push(list[i]);}"
                + "if(visible.length>1){"
                + "var parent=visible[0].e.parentElement;var same=true;"
                + "for(var i=0;i<visible.length;i++)"
                + "if(visible[i].e.parentElement!==parent)same=false;"
                + "if(same&&parent){"
                + "for(var i=0;i<visible.length;i++)"
                + "parent.appendChild(visible[i].e);"
                + "}else{"
                + "var tops=visible.map(function(c){"
                + "return c.r.top-(parseFloat(c.e.dataset.morpheTy)||0);})"
                + ".sort(function(a,b){return a-b;});"
                + "var cursor=tops[0];"
                + "for(var i=0;i<visible.length;i++){var c=visible[i];"
                + "var layoutTop=c.r.top-(parseFloat(c.e.dataset.morpheTy)||0);"
                + "var ty=Math.round(cursor-layoutTop);"
                + "c.e.dataset.morpheTy=ty;"
                + "c.e.style.transform=ty?'translateY('+ty+'px)':'';"
                + "cursor+=c.r.height;}}}"
                + "return 'ok';}catch(err){return '';}})()";
        try {
            webView.evaluateJavascript(js, null);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Email/phone banner and sponsored rows inside the H5 page,
     * same switches as native. Restores them when a switch is off.
     */
    private static void applyWebExtras(String screen, View decor) {
        WebView webView = largestWebView(decor);
        if (webView == null) return;
        boolean email = hideEmailBannerOn();
        boolean promoted = hidePromotedOn();
        String js = "(function(){try{"
                + "function norm(s){return (s||'').toString()"
                + ".normalize('NFD').replace(/[\\u0300-\\u036f]/g,'')"
                + ".toLowerCase();}"
                + "var emailOn=" + email + ";var promotedOn=" + promoted + ";"
                + "var els=document.querySelectorAll('div,section,li,a,span');"
                + "for(var i=0;i<els.length;i++){var e=els[i];"
                + "var kind=e.dataset?e.dataset.morpheExtra:'';"
                + "if(kind&&((kind==='email'&&!emailOn)"
                + "||(kind==='promoted'&&!promotedOn))){"
                + "e.style.display=e.dataset.morpheExtraDisplay||'';"
                + "e.dataset.morpheExtra='';continue;}"
                + "if(kind)continue;"
                + "var r=e.getBoundingClientRect();"
                + "if(r.width<window.innerWidth*0.6||r.height<16"
                + "||r.height>window.innerHeight*0.35)continue;"
                + "var text=norm(e.innerText||e.textContent||'');"
                + "if(text.length>220)continue;"
                + "var isEmail=emailOn&&(text.indexOf("
                + "'correo electronico verificado')>=0"
                + "||text.indexOf('verified email')>=0"
                + "||text.indexOf('puntos por correo')>=0"
                + "||text.indexOf('vincula tu correo')>=0"
                + "||text.indexOf('vincula tu telefono')>=0"
                + "||text.indexOf('link your email')>=0"
                + "||text.indexOf('link your phone')>=0);"
                + "var isPromoted=promotedOn&&(text.indexOf('patrocinado')>=0"
                + "||text.indexOf('sponsored')>=0"
                + "||text.indexOf('promocionado')>=0);"
                + "if(isEmail||isPromoted){"
                + "e.dataset.morpheExtraDisplay=e.style.display||'';"
                + "e.dataset.morpheExtra=isEmail?'email':'promoted';"
                + "e.style.display='none';}}"
                + "return 'ok';}catch(err){return '';}})()";
        try {
            webView.evaluateJavascript(js, null);
        } catch (Throwable ignored) {
        }
    }

    private static String jsArray(List<String> values) {
        StringBuilder sb = new StringBuilder("[");
        for (String value : values) {
            if (sb.length() > 1) sb.append(',');
            sb.append('\'').append(value.replace("\\", "\\\\")
                    .replace("'", "\\'")).append('\'');
        }
        return sb.append(']').toString();
    }
}
