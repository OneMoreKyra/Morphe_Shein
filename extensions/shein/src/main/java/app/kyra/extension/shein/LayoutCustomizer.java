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
    private static final long AUTO_CAPTURE_TIMEOUT_MS = 10000L;
    private static final long AUTO_CAPTURE_POLL_MS = 350L;
    private static final long AUTO_CAPTURE_SETTLE_MS = 450L;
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
            // While an explicit auto-capture is running, let its fast loop
            // manage tab selection, restore, and capture without racing.
            if (pendingScreen != null) return;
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
        if (isCheckoutOrCouponText(text)) {
            return null;
        }

        int profileScore = profileAnchorScore(text);
        boolean profileClass = hasViewClass(decor,
                "MainMe", "MeFragment", "ProfileFragment", "MeTab");
        if (profileScore >= 3 || (profileScore >= 2 && profileClass)
                || profileClass) {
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
        int[] loc = new int[2];
        for (View x : all) {
            boolean ours = modified.containsKey(x);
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
            if (!ours && (!child.isShown()
                    || child.getVisibility() != View.VISIBLE
                    || child.getAlpha() <= 0.01f)) {
                continue;
            }
            int width = child.getWidth();
            int height = child.getHeight();
            if (ours && height <= 0) {
                Original original = modified.get(child);
                height = original != null && original.layoutHeight > 0
                        ? original.layoutHeight : (int) (64 * density);
            }
            if (!ours && width < decorWidth * 0.4f) continue;
            if (ours && width <= 0) width = decorWidth;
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
            if (hasCapture && !savedOrder(screen).isEmpty()) return;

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
                    .append(s.height() / 8).append(';');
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
        synchronized (modified) {
            for (Map.Entry<View, Original> entry : modified.entrySet()) {
                View view = entry.getKey();
                if (view.isAttachedToWindow()
                        && !sectionContains(desired, view,
                                entry.getValue().key)) {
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
