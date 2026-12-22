package app.kyra.extension.shein;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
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
 * Applying a saved layout: hidden sections are collapsed, and the
 * order is applied by really reordering the children when they share
 * a LinearLayout parent, or by a visual translation permutation when
 * the parent is a RecyclerView (whose children must not be moved by
 * hand). Everything is re-applied on each scan and restored when the
 * feature is turned off or the user leaves the screen, so a recycled
 * view can never stay hidden by mistake. This is a pre-release
 * feature: reordering inside recycled lists is best effort and may
 * need a tweak after testing on a real phone.
 */
@SuppressWarnings("unused")
final class LayoutCustomizer {

    static final String SCREEN_HOME = "home";
    static final String SCREEN_PROFILE = "profile";

    private static final String TAG = "MorpheShein";
    private static final Handler main = new Handler(Looper.getMainLooper());

    /** One detected section of the home/profile screen. */
    static final class Section {
        String key;
        String label;
        final List<View> views = new ArrayList<>();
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
        float translationY;
        String key;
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

    static List<String> savedOrder(String screen) {
        return readKeys("layout_" + screen + "_order");
    }

    static Set<String> savedHidden(String screen) {
        return new HashSet<>(readKeys("layout_" + screen + "_hidden"));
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
        SharedPreferences p = prefs();
        if (p == null) return;
        p.edit()
                .putString("layout_" + screen + "_order", joinKeys(order))
                .putString("layout_" + screen + "_hidden",
                        joinKeys(new ArrayList<>(hidden)))
                .apply();
        lastAppliedSignature = "";
    }

    static void resetLayout(String screen) {
        SharedPreferences p = prefs();
        if (p == null) return;
        p.edit()
                .remove("layout_" + screen + "_order")
                .remove("layout_" + screen + "_hidden")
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
                if (s.height() > 0 && s.right > s.left) out.add(s);
            } catch (Throwable ignored) {
            }
        }
        return out;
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
                    .append('\t').append(s.bottom);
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
    static void handle(Activity activity, View decor) {
        try {
            String screen = detectScreen(activity, decor);
            if (screen == null) {
                // Leaving home/profile: never leave a recycled view
                // hidden or moved on some other screen.
                if (!modified.isEmpty()) restoreAllModified();
                return;
            }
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
            if (sections.size() < 2) return;

            boolean enabled = SCREEN_PROFILE.equals(screen)
                    ? SheinExtension.pref("profileCustom", true)
                    : SheinExtension.pref("cleanerHome", true);
            if (enabled) {
                if (web) {
                    applyWebLayout(screen, decor);
                } else {
                    applyLayout(screen, sections);
                }
            } else if (!modified.isEmpty()) {
                restoreAllModified();
            }
            maybeCapture(activity, decor, screen, sections);
        } catch (Throwable t) {
            Log.w(TAG, "customize fail", t);
        }
    }

    // ---------- screen detection ----------

    private static String detectScreen(Activity activity, View decor) {
        String cls = activity.getClass().getName();
        if (!cls.contains("MainTabsActivity")) return null;
        String text = visibleText(decor);
        if (text.contains("mis cupones") || text.contains("aplicar cupon")
                || text.contains("my coupons") || text.contains("checkout")
                || text.contains("finalizar compra")) {
            return null;
        }
        boolean profileText = (text.contains("mi perfil")
                || text.contains("my profile"))
                && (text.contains("mis pedidos") || text.contains("my orders"));
        boolean profileClass = hasViewClass(decor, "MainMe", "MeFragment");
        if (profileText || profileClass) return SCREEN_PROFILE;

        int navHits = 0;
        String[] nav = {"comprar", "categoria", "trends", "cesta", "yo",
                "shop", "category", "cart", "me"};
        for (String label : nav) {
            if (text.contains(" " + label + " ")
                    || text.startsWith(label + " ")
                    || text.endsWith(" " + label)) {
                navHits++;
            }
        }
        boolean homeClass = hasViewClass(decor,
                "ShopTab", "HomeV2", "HomeH5");
        boolean homeText = text.contains("venta flash")
                || text.contains("flash sale")
                || text.contains("envio gratis")
                || text.contains("free shipping")
                || text.contains("novedades")
                || text.contains("recien llegado")
                || text.contains("new in");
        if ((homeClass || homeText) && navHits >= 3
                && !text.contains("mis pedidos")
                && !text.contains("lista de deseos")) {
            return SCREEN_HOME;
        }
        return null;
    }

    private static boolean hasViewClass(View decor, String... needles) {
        List<View> all = new ArrayList<>();
        SheinExtension.collectViews(decor, all, 0);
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
        StringBuilder sb = new StringBuilder();
        List<View> all = new ArrayList<>();
        SheinExtension.collectViews(root, all, 0);
        for (View x : all) {
            if (!x.isShown() && !modified.containsKey(x)) continue;
            if (x instanceof TextView) {
                CharSequence t = ((TextView) x).getText();
                if (t != null) sb.append(t).append(' ');
            }
            CharSequence cd = x.getContentDescription();
            if (cd != null) sb.append(cd).append(' ');
        }
        return SheinExtension.norm(sb.toString());
    }

    // ---------- section detection (native views) ----------

    /**
     * Sections are the direct children of the screen's main scrolling
     * container (RecyclerView on the profile screen), filtered to big
     * blocks and labelled by their first visible text. Side-by-side
     * cards on the same row are merged into one section. The profile
     * header (avatar, name, settings gear) and the bottom bar are
     * never editable.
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
        if (container == null) return out;
        ViewGroup parent = container;
        // ScrollView with a single wrapper: the wrapper's children are
        // the sections.
        if (container.getChildCount() == 1
                && container.getChildAt(0) instanceof ViewGroup
                && container.getChildAt(0).getHeight() > container.getHeight()) {
            parent = (ViewGroup) container.getChildAt(0);
        }

        List<Section> raw = new ArrayList<>();
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            boolean ours = modified.containsKey(child);
            if (!ours && (!child.isShown()
                    || child.getVisibility() != View.VISIBLE)) {
                continue;
            }
            int width = child.getWidth();
            int height = child.getHeight();
            if (ours && height <= 0) {
                Original original = modified.get(child);
                height = original != null && original.layoutHeight > 0
                        ? original.layoutHeight : (int) (64 * density);
            }
            if (width < decorWidth * 0.5f) continue;
            if (height < 30 * density) continue;
            if (height > decorHeight * 0.55f) continue;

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
            // Bottom navigation bar is fixed, never a section.
            if (top > decorHeight - 72 * density) continue;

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
            if (last != null && overlapRatio(last, section) > 0.5f) {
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
                String mergedText = "";
                for (View v : last.views) mergedText += visibleText(v) + " ";
                last.key = keyFor(screen, mergedText, last.label, out.size());
            } else {
                out.add(section);
            }
            if (out.size() >= 24) break;
        }
        dedupeKeys(out);
        return out;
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
        SheinExtension.collectViews(decor, all, 0);
        ViewGroup best = null;
        long bestArea = 0;
        for (View v : all) {
            if (!(v instanceof ViewGroup) || !v.isShown()) continue;
            String cls = v.getClass().getName();
            boolean scrollable = cls.contains("RecyclerView")
                    || cls.contains("ScrollView")
                    || cls.contains("NestedScroll");
            if (!scrollable) continue;
            if (v.getWidth() < decor.getWidth() * 0.8f) continue;
            if (v.getHeight() < decor.getHeight() * 0.35f) continue;
            long area = (long) v.getWidth() * v.getHeight();
            // Prefer a RecyclerView over a plain scroller of similar size.
            if (cls.contains("RecyclerView")) area = area * 2;
            if (area > bestArea) {
                bestArea = area;
                best = (ViewGroup) v;
            }
        }
        return best;
    }

    private static boolean isBottomNav(String text) {
        String[] nav = {"comprar", "categoria", "trends", "cesta",
                "shop", "category", "cart"};
        int hits = 0;
        for (String label : nav) if (text.contains(label)) hits++;
        return hits >= 3;
    }

    private static boolean isProfileHeader(String text) {
        return (text.contains("mi perfil") || text.contains("my profile"))
                && !text.contains("mis pedidos")
                && !text.contains("shein saver");
    }

    /** First meaningful visible text inside a section, for its label. */
    private static String firstLabel(View root) {
        List<View> all = new ArrayList<>();
        SheinExtension.collectViews(root, all, 0);
        String best = "";
        int bestTop = Integer.MAX_VALUE;
        int[] loc = new int[2];
        for (View x : all) {
            if (!x.isShown() && !modified.containsKey(x)) continue;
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

    /**
     * Refreshes the capture the editor works on. Only at the top of
     * the screen, never with a popup on top, throttled, and never
     * while a saved layout is hiding sections (the capture must show
     * everything so hidden sections can be brought back; resetting
     * the layout lets it refresh). The image stays in the app's
     * private storage.
     */
    private static void maybeCapture(final Activity activity, final View decor,
                                     final String screen,
                                     final List<Section> sections) {
        try {
            File file = captureFile(activity, screen);
            boolean hasCapture = file.exists()
                    && !capturedSections(screen).isEmpty();
            if (hasCapture && !savedHidden(screen).isEmpty()) return;
            if (hasCapture && !savedOrder(screen).isEmpty()) return;

            // No popup/dialog window over the screen.
            for (View root : SheinExtension.allWindowRoots()) {
                if (root != decor && root.isShown()
                        && root.getWidth() > decor.getWidth() * 0.4f) {
                    return;
                }
            }
            String text = visibleText(decor);
            if (text.contains("iniciar sesion") || text.contains("contrasena")
                    || text.contains("password")) {
                return;
            }
            // Only from the top, so the editor slices match what the
            // user sees when opening the tab.
            ViewGroup container = findScrollContainer(decor);
            if (container != null && container.canScrollVertically(-1)) {
                return;
            }
            StringBuilder signature = new StringBuilder();
            for (Section s : sections) {
                signature.append(s.key).append(':')
                        .append(s.top / 8).append(':')
                        .append(s.height() / 8).append(';');
            }
            long now = System.currentTimeMillis();
            Long last = lastCaptureAt.get(screen);
            if (hasCapture && signature.toString()
                    .equals(lastCaptureSignature.get(screen))) {
                return;
            }
            if (last != null && now - last < 20000) return;
            lastCaptureAt.put(screen, now);
            lastCaptureSignature.put(screen, signature.toString());

            final List<Section> snapshot = copySections(sections);
            captureBitmap(activity, decor, new BitmapCallback() {
                public void onBitmap(Bitmap bitmap) {
                    if (bitmap == null) return;
                    saveCapture(activity, screen, bitmap, snapshot,
                            decor.getWidth(), decor.getHeight());
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "capture fail", t);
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
            out.add(copy);
        }
        return out;
    }

    private interface BitmapCallback {
        void onBitmap(Bitmap bitmap);
    }

    /**
     * Captures the window with PixelCopy (it includes WebView/H5
     * content), falling back to drawing the decor view.
     */
    private static void captureBitmap(final Activity activity, final View decor,
                                      final BitmapCallback callback) {
        final int width = decor.getWidth();
        final int height = decor.getHeight();
        if (width <= 0 || height <= 0) {
            callback.onBitmap(null);
            return;
        }
        final Bitmap bitmap = Bitmap.createBitmap(
                width, height, Bitmap.Config.ARGB_8888);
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
                            int result = args != null && args.length > 0
                                    && args[0] instanceof Integer
                                    ? (Integer) args[0] : -1;
                            if (result == 0) {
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
            request.invoke(null, activity.getWindow(), bitmap, listener, main);
        } catch (Throwable t) {
            drawFallback(decor, bitmap, callback);
        }
    }

    private static void drawFallback(View decor, Bitmap bitmap,
                                     BitmapCallback callback) {
        try {
            Canvas canvas = new Canvas(bitmap);
            decor.draw(canvas);
            callback.onBitmap(bitmap);
        } catch (Throwable t) {
            callback.onBitmap(null);
        }
    }

    private static void saveCapture(final Context context, final String screen,
                                    final Bitmap bitmap,
                                    final List<Section> sections,
                                    final int decorWidth,
                                    final int decorHeight) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    int targetWidth = Math.min(720, bitmap.getWidth());
                    float scale = targetWidth / (float) bitmap.getWidth();
                    Bitmap scaled = scale < 1f
                            ? Bitmap.createScaledBitmap(bitmap, targetWidth,
                                    Math.max(1, Math.round(
                                            bitmap.getHeight() * scale)), true)
                            : bitmap;
                    File file = captureFile(context, screen);
                    FileOutputStream out = new FileOutputStream(file);
                    scaled.compress(Bitmap.CompressFormat.PNG, 100, out);
                    out.close();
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
                        copy.right = Math.min(copy.right, scaled.getWidth());
                        copy.bottom = Math.min(copy.bottom, scaled.getHeight());
                        if (copy.height() > 0) scaledSections.add(copy);
                    }
                    storeCaptureMeta(screen, scaledSections,
                            scaled.getWidth(), scaled.getHeight());
                } catch (Throwable t) {
                    Log.w(TAG, "save capture fail", t);
                }
            }
        }).start();
    }

    // ---------- applying the saved layout (native views) ----------

    private static void applyLayout(String screen, List<Section> sections) {
        List<String> order = savedOrder(screen);
        Set<String> hidden = savedHidden(screen);
        if (order.isEmpty() && hidden.isEmpty()) {
            if (!modified.isEmpty()) restoreAllModified();
            return;
        }
        List<Section> desired = desiredOrder(sections, order);

        StringBuilder signature = new StringBuilder(screen);
        for (Section s : desired) {
            signature.append('|').append(s.key)
                    .append(hidden.contains(s.key) ? ":h" : ":v");
        }
        // Still run when the signature matches but views were recycled
        // (a tracked view now shows a different section).
        boolean recycled = false;
        for (Map.Entry<View, Original> entry : modified.entrySet()) {
            View view = entry.getKey();
            if (view.isAttachedToWindow()
                    && !sectionContains(desired, view, entry.getValue().key)) {
                recycled = true;
                break;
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
                if (recycled) break;
            }
        }
        if (!recycled && signature.toString().equals(lastAppliedSignature)) {
            return;
        }
        lastAppliedSignature = signature.toString();

        // Restore anything we modified that is no longer a section
        // with the same key (recycled views included).
        restoreStaleModified(desired);

        // Hide / show.
        for (Section section : desired) {
            boolean hide = hidden.contains(section.key);
            for (View view : section.views) {
                if (hide) {
                    rememberOriginal(view, section.key);
                    ViewGroup.LayoutParams lp = view.getLayoutParams();
                    if (lp != null && lp.height != 0) {
                        lp.height = 0;
                        view.setLayoutParams(lp);
                    }
                    view.setVisibility(View.GONE);
                    view.setTranslationY(0f);
                } else {
                    restoreView(view);
                }
            }
        }

        // Reorder.
        ViewGroup parent = commonParent(desired);
        if (parent != null && parent instanceof android.widget.LinearLayout) {
            reorderLinearChildren(parent, desired);
        } else {
            reorderByTranslation(desired, hidden);
        }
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

    private static void rememberOriginal(View view, String key) {
        synchronized (modified) {
            Original original = modified.get(view);
            if (original == null) {
                original = new Original();
                original.visibility = view.getVisibility();
                ViewGroup.LayoutParams lp = view.getLayoutParams();
                original.layoutHeight = lp != null ? lp.height : -2;
                original.translationY = view.getTranslationY();
                modified.put(view, original);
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
        try {
            ViewGroup.LayoutParams lp = view.getLayoutParams();
            if (lp != null && lp.height != original.layoutHeight) {
                lp.height = original.layoutHeight;
                view.setLayoutParams(lp);
            }
            view.setVisibility(original.visibility);
            view.setTranslationY(original.translationY);
        } catch (Throwable ignored) {
        }
    }

    private static void restoreStaleModified(List<Section> desired) {
        List<View> stale = new ArrayList<>();
        synchronized (modified) {
            for (Map.Entry<View, Original> entry : modified.entrySet()) {
                if (!sectionContains(desired, entry.getKey(),
                        entry.getValue().key)) {
                    stale.add(entry.getKey());
                }
            }
        }
        for (View view : stale) restoreView(view);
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
            + "return kept;}";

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
        if (now - lastWebRequestAt < 3000) return;
        final WebView webView = largestWebView(decor);
        if (webView == null) return;
        lastWebRequestAt = now;
        final int[] decorLoc = new int[2];
        decor.getLocationOnScreen(decorLoc);
        final int[] webLoc = new int[2];
        webView.getLocationOnScreen(webLoc);
        final int offsetX = webLoc[0] - decorLoc[0];
        final int offsetY = webLoc[1] - decorLoc[1];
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
                + "out.push([c.e.dataset.morpheKey,label,"
                + "c.text.substring(0,160).replace(/[\\t\\n]/g,' '),"
                + "Math.round(r.left),Math.round(r.top),"
                + "Math.round(r.right),Math.round(r.bottom)].join('\\t'));}"
                + "return out.join('\\n');}catch(err){return '';}})()";
        try {
            webView.evaluateJavascript(js, new ValueCallback<String>() {
                public void onReceiveValue(String value) {
                    try {
                        List<Section> sections = parseWebSections(
                                screen, unescapeJsString(value), decor,
                                offsetX, offsetY);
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
                                                  int offsetX, int offsetY) {
        List<Section> out = new ArrayList<>();
        if (payload == null || payload.isEmpty()) return out;
        String[] lines = payload.split("\n");
        if (lines.length < 2) return out;
        String[] size = lines[0].split("\\|");
        if (size.length < 2) return out;
        float scaleX = decor.getWidth()
                / (float) Math.max(1, parseFloat(size[0]));
        float scaleY = decor.getHeight()
                / (float) Math.max(1, parseFloat(size[1]));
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
        if (now - lastWebApplyAt < 2000) return;
        WebView webView = largestWebView(decor);
        if (webView == null) return;
        lastWebApplyAt = now;
        List<String> order = savedOrder(screen);
        Set<String> hidden = savedHidden(screen);
        String js = "(function(){try{" + WEB_BLOCKS_JS
                + "var order=" + jsArray(order) + ";"
                + "var hidden=" + jsArray(new ArrayList<>(hidden)) + ";"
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
                + "e.dataset.morpheHidden='';}}"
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
