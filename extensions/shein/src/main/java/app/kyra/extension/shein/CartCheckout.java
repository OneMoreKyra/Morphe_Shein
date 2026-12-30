package app.kyra.extension.shein;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Checkable;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checkout/cart helpers, all dynamic (visible text and view shape,
 * never fixed class names):
 *  - leave checkout without the free-shipping retention popup;
 *  - shipping-protection add-on off by default;
 *  - local cart price history with a small chart per product.
 * Nothing here ever taps Continue, Place order or Pay.
 */
final class CartCheckout {
    private static final int PANEL_TAG = 7712410;
    private static final int PAGE_TAG = 7712412;
    private static final int GLOBAL_TAG = 7712413;
    private static final int WRAPPER_TAG = 7712414;
    private static final String BUTTON_PREFIX = "kyraHist:";
    private static final String HISTORY_KEY = "cartPriceHistoryData";
    private static final Pattern MONEY = Pattern.compile(
            "\\$\\s?(?:MXN\\s?)?([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]{1,2})?|[0-9]+(?:\\.[0-9]{1,2})?)",
            Pattern.CASE_INSENSITIVE);

    private static boolean insuranceDoneThisCheckout;
    private static boolean insuranceSeenThisCheckout;
    private static boolean insuranceVerifiedOff;
    private static int insuranceAttempts;
    private static long insuranceLastClickAt;
    private static double insuranceTotalBefore;
    private static String insuranceLastMotivo = "";
    private static int checkoutMissingScans;
    private static int lastCheckoutActivity;
    private static long lastRetentionClickAt;
    private static boolean pageOpen;
    private static Object backCallback;
    private static Object backDispatcher;
    private static boolean historyCleaned;
    private static String lastCartDiag = "";
    private static int lastVisibleTitles;
    private static String lastScanCounts = "";
    private static long lastCartDiagAt;
    private static java.util.List<CartItem> lastCartItems =
            new ArrayList<>();
    private static long lastModelReadAt;
    private static boolean listReturnPending;
    private static java.lang.ref.WeakReference<Activity> listActivity;
    private static java.lang.ref.WeakReference<View> listDecor;
    private static volatile boolean bgCheckRunning;

    private CartCheckout() {
    }

    static void handle(Activity a, View decor, String decorText) {
        try {
            if (SheinExtension.featureOn(
                    SheinExtension.FEATURE_CHECKOUT_EXIT, "checkoutExitNoPopup")) {
                handleRetentionPopup(decor, decorText);
            }
            boolean checkout = isCheckout(decorText);
            // The protection row itself only exists at checkout, so
            // its label is a checkout signal too: the payment block
            // can be collapsed or below the fold on some routes
            // (national vs international) and isCheckout missed it.
            boolean insuranceLabel = hasInsuranceLabel(decorText);
            if (checkout || insuranceLabel) {
                checkoutMissingScans = 0;
                int act = System.identityHashCode(a);
                if (act != lastCheckoutActivity) {
                    // A different activity is a new checkout entry.
                    lastCheckoutActivity = act;
                    resetInsuranceState();
                }
                if (SheinExtension.featureOn(
                        SheinExtension.FEATURE_SHIPPING_INSURANCE_OFF,
                        "shippingInsuranceOff")) {
                    handleShippingInsurance(a, decor);
                }
            } else if (++checkoutMissingScans >= 2
                    && (decorText.contains("ofertas del carrito")
                            || decorText.contains(
                                    "articulos seleccionados")
                            || decorText.contains("mi perfil")
                            || decorText.contains("envio nacional"))) {
                // Really left checkout (cart/home anchors visible):
                // the next entry must uncheck again. A sheet
                // covering the checkout (explanation, customer
                // service) must NOT reset: that restarted the
                // whole tap loop every time it was closed.
                resetInsuranceState();
                lastCheckoutActivity = 0;
            }
            boolean historyOn = SheinExtension.featureOn(
                    SheinExtension.FEATURE_CART_PRICE_HISTORY, "cartPriceHistory");
            if (pageOpen) {
                // The history page covers the cart; the global
                // button belongs to the cart only.
                removeHistoryButtons(decor);
                removeGlobalButton(decor);
                if (decor.findViewWithTag(PAGE_TAG) == null) pageOpen = false;
            } else if (historyOn && isCart(decorText) && !checkout) {
                java.util.List<CartItem> items = readCartItems(decor);
                recordCartItems(items, false, false);
                removeHistoryButtons(decor);
                int buttons = ensureGlobalButton(a, decor);
                int selected = 0;
                for (CartItem item : items) {
                    if (item.selected) selected++;
                }
                String diag = "productos carrito: " + items.size()
                        + ", seleccionados: " + selected
                        + ", fuente: " + lastCartSource
                        + ", boton historial: " + buttons
                        + (items.isEmpty()
                        ? ", motivo: sin productos en datos ni pantalla"
                        : buttons == 0
                        ? ", motivo: sin barra de filtros visible" : "");
                long now = System.currentTimeMillis();
                if (!diag.equals(lastCartDiag)
                        || now - lastCartDiagAt > 60000) {
                    lastCartDiag = diag;
                    lastCartDiagAt = now;
                    ErrorLog.log("carrito", diag);
                }
            } else {
                removeHistoryButtons(decor);
                removeGlobalButton(decor);
                removeHistoryPanel(decor);
            }
        } catch (Throwable t) {
            ErrorLog.log("carrito", "fallo: " + t.getClass().getSimpleName());
        }
    }

    // ---------- 1) leave checkout without retention popup ----------

    private static boolean isCheckout(String t) {
        return (t.contains("forma de pago") || t.contains("payment method")
                || t.contains("realizar el pedido") || t.contains("place order")
                || t.contains("confirmar pedido")
                || t.contains("confirm order")
                || t.contains("resumen del pedido")
                || t.contains("order summary"))
                && (t.contains("envio") || t.contains("shipping")
                || t.contains("pedido") || t.contains("order"));
    }

    private static boolean retentionText(String t) {
        boolean leave = t.contains("salir ahora") || t.contains("leave now")
                || t.contains("salir de todos modos");
        boolean lure = t.contains("envio gratis") || t.contains("free shipping")
                || t.contains("recompensas de envio") || t.contains("sigue pidiendo")
                || t.contains("keep ordering") || t.contains("no te lo pierdas")
                || t.contains("dont miss") || t.contains("don't miss")
                || t.contains("recompensas para ti");
        return leave && lure;
    }

    private static void handleRetentionPopup(View decor, String decorText) {
        long now = System.currentTimeMillis();
        if (now - lastRetentionClickAt < 2500) return;
        for (View root : SheinExtension.allWindowRoots()) {
            String text = SheinExtension.visibleViewText(root);
            if (!retentionText(text)) continue;
            // The popup's own way out is exactly what the user asked
            // for by pressing back/X; tapping it once finishes the
            // exit. "Continuar" is never touched.
            if (SheinExtension.clickExact(root, "salir ahora")
                    || SheinExtension.clickExact(root, "leave now")
                    || SheinExtension.clickExact(root, "salir de todos modos")) {
                lastRetentionClickAt = now;
                ErrorLog.log("checkout",
                        "salida sin popup de retencion de envio gratis");
                return;
            }
        }
        if (retentionText(decorText)) {
            if (SheinExtension.clickExact(decor, "salir ahora")
                    || SheinExtension.clickExact(decor, "leave now")) {
                lastRetentionClickAt = now;
                ErrorLog.log("checkout",
                        "salida sin popup de retencion de envio gratis");
            }
        }
    }

    // ---------- 2) shipping protection off by default ----------

    private static void resetInsuranceState() {
        insuranceDoneThisCheckout = false;
        insuranceSeenThisCheckout = false;
        insuranceVerifiedOff = false;
        insuranceAttempts = 0;
        insuranceLastClickAt = 0;
        insuranceTotalBefore = 0;
        insuranceLastMotivo = "";
    }

    private static boolean hasInsuranceLabel(String t) {
        return t.contains("responsabilidad de envio")
                || t.contains("proteccion de envio")
                || t.contains("garantia de envio")
                || t.contains("seguro de envio")
                || t.contains("shipping protection")
                || t.contains("shipping guarantee")
                || t.contains("shipping insurance");
    }

    private static void insuranceMotivo(String motivo) {
        if (motivo.equals(insuranceLastMotivo)) return;
        insuranceLastMotivo = motivo;
        ErrorLog.log("checkout", motivo);
    }

    private static void handleShippingInsurance(Activity a, final View decor) {
        if (insuranceDoneThisCheckout) return;
        // Network route already removed it in the checkout
        // calculation request: never tap the screen as well,
        // that tap is what opened customer service on re-entry.
        long rewrittenAt = NetworkHook.insuranceRewrittenAt();
        if (rewrittenAt > 0
                && System.currentTimeMillis() - rewrittenAt
                        < 10 * 60 * 1000L) {
            insuranceVerifiedOff = true;
            insuranceDoneThisCheckout = true;
            ErrorLog.log("checkout",
                    "responsabilidad desactivada por red, "
                            + "sin tocar la pantalla");
            return;
        }
        View row = findInsuranceRow(decor);
        if (row == null) {
            // Row may render late or below the fold; keep trying on
            // later scans instead of giving up for this checkout.
            insuranceMotivo("proteccion de envio no vista todavia, "
                    + "se sigue buscando");
            return;
        }
        insuranceSeenThisCheckout = true;
        List<View> toggles = findRowToggles(row);
        if (toggles.isEmpty()) {
            // No candidate aligned with the option price (the
            // info icon on the title line is excluded on
            // purpose): touch nothing instead of opening
            // customer service / the explanation.
            insuranceMotivo("responsabilidad de envio sin circulo "
                    + "alineado con el importe, no se toca");
            return;
        }
        Boolean checked = checkedState(toggles.get(0), row);
        if (checked != null && !checked) {
            if (!insuranceVerifiedOff) {
                insuranceVerifiedOff = true;
                ErrorLog.log("checkout", "responsabilidad de envio "
                        + "ya estaba desactivada");
            }
            insuranceDoneThisCheckout = true;
            return;
        }
        if (insuranceVerifiedOff) {
            // We verified it off and it is on again in the same
            // checkout: either the page re-rendered right after our
            // tap (retry a couple of times) or the user turned it
            // back on by hand (respect that).
            long sinceClick = System.currentTimeMillis()
                    - insuranceLastClickAt;
            if (sinceClick > 20000 || insuranceAttempts >= 2) {
                insuranceMotivo("responsabilidad de envio marcada "
                        + "de nuevo, se respeta la eleccion manual");
                insuranceDoneThisCheckout = true;
                return;
            }
            insuranceVerifiedOff = false;
        }
        if (checked == null && insuranceAttempts > 0) {
            // State is not exposed: only retry when the total proves
            // the last tap did nothing, never toggle blindly.
            double nowTotal = totalAmount(decor);
            if (insuranceTotalBefore > 0 && nowTotal > 0
                    && nowTotal < insuranceTotalBefore) {
                insuranceVerifiedOff = true;
                insuranceDoneThisCheckout = true;
                ErrorLog.log("checkout", "total bajo tras desactivar "
                        + "la responsabilidad");
                return;
            }
            if (insuranceTotalBefore <= 0 || nowTotal <= 0) {
                insuranceMotivo("responsabilidad de envio: estado y "
                        + "total no verificables, no se toca mas");
                insuranceDoneThisCheckout = true;
                return;
            }
        }
        if (System.currentTimeMillis() - insuranceLastClickAt < 1600) {
            // Wait for the post-tap verification before tapping
            // again; a second tap could turn it back on.
            return;
        }
        if (insuranceAttempts >= 2) {
            insuranceMotivo("responsabilidad de envio no se pudo "
                    + "desactivar tras varios intentos");
            insuranceDoneThisCheckout = true;
            return;
        }
        // Alternate targets per attempt: the check circle first,
        // then other small clickables at the row edges, row last.
        View toggle = toggles.get(
                Math.min(insuranceAttempts, toggles.size() - 1));
        final double totalBefore = totalAmount(decor);
        if (insuranceAttempts == 0) insuranceTotalBefore = totalBefore;
        // Tap the check control itself: its own click handler if
        // it has one, otherwise a real touch at its centre so
        // hit-testing reaches it. Tapping a container or the
        // title/info area is what opened the explanation.
        boolean clicked = false;
        try {
            if (toggle.hasOnClickListeners()
                    || toggle instanceof Checkable) {
                clicked = toggle.performClick();
            }
        } catch (Throwable ignored) {
            clicked = false;
        }
        if (!clicked) clicked = tapViewCentre(decor, toggle);
        if (!clicked) {
            try {
                clicked = toggle.performClick();
            } catch (Throwable ignored) {
                clicked = false;
            }
        }
        insuranceAttempts++;
        insuranceLastClickAt = System.currentTimeMillis();
        if (!clicked) {
            insuranceMotivo("responsabilidad de envio: el toque no "
                    + "fue aceptado, se reintenta con otro objetivo");
            return;
        }
        // Not "desactivada" yet: only the verification below may
        // say that. Logging it here hid the explanation-popup
        // failures behind a success line.
        ErrorLog.log("checkout",
                "responsabilidad de envio: toque al circulo, "
                        + "verificando");
        decor.postDelayed(new Runnable() {
            public void run() {
                try {
                    if (insuranceDoneThisCheckout) return;
                    // Total first: if it already dropped, the
                    // protection is off even if the explanation
                    // also opened; never retry into customer
                    // service after a proven drop.
                    double afterFirst = totalAmount(decor);
                    if (totalBefore > 0 && afterFirst > 0
                            && afterFirst < totalBefore) {
                        insuranceVerifiedOff = true;
                        insuranceDoneThisCheckout = true;
                        closeInsuranceExplanation(decor);
                        ErrorLog.log("checkout",
                                "total bajo tras desactivar la "
                                        + "responsabilidad");
                        return;
                    }
                    if (closeInsuranceExplanation(decor)) {
                        insuranceMotivo("responsabilidad de envio: "
                                + "se abrio la explicacion, "
                                + "se reintenta con el circulo");
                        // Retry on the next scan right away with
                        // the next candidate, not after a wait.
                        insuranceLastClickAt = 0;
                        return;
                    }
                    View rowNow = findInsuranceRow(decor);
                    Boolean state = rowNow == null ? null
                            : checkedState(
                                    findRowToggles(rowNow).isEmpty()
                                            ? rowNow
                                            : findRowToggles(rowNow).get(0),
                                    rowNow);
                    double after = totalAmount(decor);
                    boolean totalDropped = totalBefore > 0 && after > 0
                            && after < totalBefore;
                    if (state != null && !state) {
                        insuranceVerifiedOff = true;
                        insuranceDoneThisCheckout = true;
                        ErrorLog.log("checkout", totalDropped
                                ? "total bajo tras desactivar la "
                                        + "responsabilidad"
                                : "responsabilidad verificada desactivada");
                    } else if (state != null && state) {
                        // The tap did not toggle (custom view, or it
                        // opened the explanation): retry on the next
                        // scan with the next candidate target.
                        insuranceMotivo("responsabilidad de envio "
                                + "sigue marcada tras el toque, "
                                + "se reintenta");
                    } else if (totalDropped) {
                        insuranceVerifiedOff = true;
                        insuranceDoneThisCheckout = true;
                        ErrorLog.log("checkout",
                                "total bajo tras desactivar la "
                                        + "responsabilidad");
                    } else if (insuranceAttempts >= 2) {
                        // Total did not prove it and state is not
                        // exposed: stop instead of tapping other
                        // row icons (info/customer service) forever.
                        insuranceDoneThisCheckout = true;
                        insuranceMotivo("responsabilidad de envio: "
                                + "sin verificacion tras 2 toques, "
                                + "no se toca mas");
                    } else {
                        insuranceMotivo("responsabilidad desactivada, "
                                + "estado no verificable; se revisa "
                                + "en el siguiente escaneo");
                    }
                } catch (Throwable ignored) {
                }
            }
        }, 900);
    }

    static boolean tapViewCentre(View decor, View target) {
        try {
            int[] loc = new int[2];
            int[] dloc = new int[2];
            target.getLocationOnScreen(loc);
            decor.getLocationOnScreen(dloc);
            float x = loc[0] - dloc[0] + target.getWidth() / 2f;
            float y = loc[1] - dloc[1] + target.getHeight() / 2f;
            long now = android.os.SystemClock.uptimeMillis();
            android.view.MotionEvent down = android.view.MotionEvent
                    .obtain(now, now, android.view.MotionEvent.ACTION_DOWN,
                            x, y, 0);
            android.view.MotionEvent up = android.view.MotionEvent
                    .obtain(now, now + 60,
                            android.view.MotionEvent.ACTION_UP, x, y, 0);
            boolean handled = decor.dispatchTouchEvent(down);
            decor.dispatchTouchEvent(up);
            down.recycle();
            up.recycle();
            return handled;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** If a tap still opened the explanation sheet, close it so the
     *  next attempt can reach the check circle. */
    private static boolean closeInsuranceExplanation(View decor) {
        for (View root : SheinExtension.allWindowRoots()) {
            String text = SheinExtension.visibleViewText(root);
            if (!hasInsuranceLabel(text)) continue;
            boolean explains = text.contains("reembolso")
                    || text.contains("refund")
                    || text.contains("perdida") || text.contains("lost")
                    || text.contains("danado") || text.contains("damaged");
            if (!explains) continue;
            if (SheinExtension.clickExact(root, "entendido")
                    || SheinExtension.clickExact(root, "lo entiendo")
                    || SheinExtension.clickExact(root, "got it")
                    || SheinExtension.clickExact(root, "cerrar")
                    || SheinExtension.clickExact(root, "close")
                    || SheinExtension.clickExact(root, "ok")
                    || SheinExtension.clickExact(root, "\u00d7")
                    || SheinExtension.clickExact(root, "\u2715")
                    || clickSheetCloseX(root)) {
                ErrorLog.log("checkout", "explicacion de la "
                        + "responsabilidad cerrada, se reintenta");
                return true;
            }
        }
        return false;
    }

    /** The explanation sheet often closes only with a small X at
     *  its top-right corner, with no text button at all. */
    private static boolean clickSheetCloseX(View root) {
        List<View> all = new ArrayList<>();
        SheinExtension.collectViews(root, all, 0);
        int[] rootLoc = new int[2];
        root.getLocationOnScreen(rootLoc);
        float density = root.getResources().getDisplayMetrics().density;
        View best = null;
        for (View x : all) {
            if (x == root || !x.isShown() || !x.isClickable()) continue;
            if (x.getWidth() == 0 || x.getWidth() > 56 * density
                    || x.getHeight() > 56 * density) continue;
            if (x instanceof TextView
                    && ((TextView) x).getText() != null
                    && ((TextView) x).getText().length() > 2) continue;
            int[] loc = new int[2];
            x.getLocationOnScreen(loc);
            int cx = loc[0] + x.getWidth() / 2 - rootLoc[0];
            int cy = loc[1] + x.getHeight() / 2 - rootLoc[1];
            if (cx < root.getWidth() * 0.82f) continue;
            if (cy > root.getHeight() * 0.30f) continue;
            if (best == null || cy < best.getTop()) best = x;
        }
        if (best == null) return false;
        try {
            return best.performClick() || tapViewCentre(root, best);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static View findInsuranceRow(View decor) {
        List<View> all = new ArrayList<>();
        collectVisible(decor, decor, all, 0);
        View best = null;
        int bestScore = Integer.MIN_VALUE;
        for (View x : all) {
            if (!x.isShown() || !(x instanceof TextView)) continue;
            String own = SheinExtension.norm(
                    String.valueOf(((TextView) x).getText()));
            if (!hasInsuranceLabel(own)) continue;
            View cur = x;
            for (int i = 0; i < 12 && cur != null; i++) {
                if (cur.getWidth() >= decor.getWidth() * 0.6f
                        && cur.getHeight() > 0
                        && cur.getHeight() <= decor.getHeight() * 0.18f) {
                    String curText =
                            SheinExtension.visibleViewText(cur);
                    if (curText.contains("metodo de envio")
                            || curText.contains("entrega puntual")
                            || curText.contains("forma de pago")
                            || curText.contains("shipping method")
                            || curText.contains("payment method")) {
                        continue;
                    }
                    List<View> toggles = findRowToggles(cur);
                    if (!toggles.isEmpty()) {
                        // The option holder (checked circle + its
                        // price) must beat the title holder (info
                        // icon only): score by the best toggle in
                        // the container, price present, then
                        // smaller height.
                        int score = toggleScore(cur, toggles.get(0));
                        String text = SheinExtension.visibleViewText(cur);
                        if (MONEY.matcher(text).find()) score += 15;
                        score -= cur.getHeight() / 40;
                        if (score > bestScore) {
                            bestScore = score;
                            best = cur;
                        }
                    }
                }
                cur = cur.getParent() instanceof View
                        ? (View) cur.getParent() : null;
            }
        }
        return best;
    }

    /** Toggle candidates in likelihood order, chosen by the
     *  geometry of the option row. The check circle is a custom
     *  view with no checked state to read, and the info icon on
     *  the title line is clickable, small and at the right edge,
     *  so size/edge ordering tapped the info icon first and
     *  opened the explanation / customer service. The circle
     *  sits on the same line as the option price, to its left;
     *  the info icon sits on the title line. Candidates on the
     *  title line are excluded, candidates aligned with the
     *  price come first, and when none aligns the list is empty
     *  so nothing is touched. A real checked control always
     *  qualifies. */
    private static List<View> findRowToggles(View row) {
        List<View> all = new ArrayList<>();
        SheinExtension.collectViews(row, all, 0);
        int[] rowLoc = new int[2];
        row.getLocationOnScreen(rowLoc);
        float density = row.getResources().getDisplayMetrics().density;
        // Title line and price line inside this row, if present.
        int titleCy = -1;
        int priceCy = -1;
        int priceLeft = -1;
        for (View x : all) {
            if (!x.isShown() || !(x instanceof TextView)) continue;
            CharSequence raw = ((TextView) x).getText();
            if (raw == null) continue;
            String own = SheinExtension.norm(String.valueOf(raw));
            int[] loc = new int[2];
            x.getLocationOnScreen(loc);
            int cy = loc[1] + x.getHeight() / 2;
            if (titleCy < 0 && hasInsuranceLabel(own)) titleCy = cy;
            if (priceCy < 0 && MONEY.matcher(own).find()) {
                priceCy = cy;
                priceLeft = loc[0];
            }
        }
        final int fTitleCy = titleCy;
        final int fPriceCy = priceCy;
        final List<View> candidates = new ArrayList<>();
        for (View x : all) {
            if (x == row || !x.isShown() || !x.isEnabled()) continue;
            if (!x.isClickable() && !(x instanceof Checkable)) continue;
            if (x.getWidth() == 0 || x.getHeight() == 0) continue;
            if (x.getWidth() > row.getWidth() * 0.45f) continue;
            if (x instanceof TextView
                    && ((TextView) x).getText() != null
                    && ((TextView) x).getText().length() > 0) continue;
            if (x.getHeight() > row.getHeight()) continue;
            boolean checkedControl = (x instanceof Checkable
                    && ((Checkable) x).isChecked())
                    || hasCheckedState(x);
            boolean tiny = x.getWidth() < 14 * density
                    && x.getHeight() < 14 * density;
            if (tiny && !checkedControl
                    && !(x instanceof Checkable)) continue;
            int[] loc = new int[2];
            x.getLocationOnScreen(loc);
            int cx = loc[0] + x.getWidth() / 2;
            int cy = loc[1] + x.getHeight() / 2;
            // Strict fallback geometry (real row: text left in
            // two lines, price and circle right on one line):
            // small, near-square, at the far right edge and
            // aligned with the price. No bypass for checked
            // controls from other rows.
            boolean rightEdge = cx >= rowLoc[0] + row.getWidth() * 0.88f;
            if (!rightEdge) continue;
            if (x.getWidth() > 64 * density
                    || x.getHeight() > 64 * density) continue;
            {
                if (fPriceCy >= 0) {
                    int band = (int) (12 * density);
                    if (Math.abs(cy - fPriceCy) > band) continue;
                    if (fTitleCy >= 0
                            && Math.abs(cy - fTitleCy)
                                    < Math.abs(cy - fPriceCy)) {
                        continue;
                    }
                } else if (fTitleCy >= 0
                        && Math.abs(cy - fTitleCy)
                                <= 18 * density) {
                    continue;
                }
            }
            candidates.add(x);
        }
        java.util.Collections.sort(candidates,
                new java.util.Comparator<View>() {
                    public int compare(View p, View q) {
                        int sp = toggleScore(row, p, fPriceCy);
                        int sq = toggleScore(row, q, fPriceCy);
                        if (sp != sq) return Integer.compare(sq, sp);
                        int[] lp = new int[2];
                        int[] lq = new int[2];
                        p.getLocationOnScreen(lp);
                        q.getLocationOnScreen(lq);
                        int cxp = lp[0] + p.getWidth() / 2;
                        int cxq = lq[0] + q.getWidth() / 2;
                        if (cxp != cxq) return Integer.compare(cxq, cxp);
                        return Integer.compare(
                                p.getWidth() * p.getHeight(),
                                q.getWidth() * q.getHeight());
                    }
                });
        return candidates;
    }

    private static boolean hasCheckedState(View x) {
        for (int st : x.getDrawableState()) {
            if (st == android.R.attr.state_checked) return true;
        }
        String cd = SheinExtension.norm(
                String.valueOf(x.getContentDescription()));
        return cd.contains("seleccionado") && !cd.contains("no seleccionado")
                || cd.contains("selected") && !cd.contains("not selected")
                || cd.contains("checked") && !cd.contains("unchecked");
    }

    private static int toggleScore(View row, View x) {
        return toggleScore(row, x, -1);
    }

    private static int toggleScore(View row, View x, int priceCy) {
        int score = 0;
        if (x instanceof Checkable) {
            score += 40;
            if (((Checkable) x).isChecked()) score += 40;
        }
        if (hasCheckedState(x)) score += 50;
        if (x.hasOnClickListeners()) score += 10;
        int[] rowLoc = new int[2];
        int[] loc = new int[2];
        row.getLocationOnScreen(rowLoc);
        x.getLocationOnScreen(loc);
        int cx = loc[0] + x.getWidth() / 2;
        if (cx >= rowLoc[0] + row.getWidth() * 0.85f) score += 20;
        else if (cx >= rowLoc[0] + row.getWidth() * 0.65f) score += 10;
        if (priceCy >= 0) {
            int cy = loc[1] + x.getHeight() / 2;
            float density = row.getResources()
                    .getDisplayMetrics().density;
            int off = (int) (Math.abs(cy - priceCy) / density);
            score += Math.max(0, 60 - off * 2);
        }
        return score;
    }

    private static Boolean checkedState(View toggle, View row) {
        if (toggle instanceof Checkable) {
            return ((Checkable) toggle).isChecked();
        }
        List<View> all = new ArrayList<>();
        SheinExtension.collectViews(row, all, 0);
        for (View x : all) {
            if (x instanceof Checkable && x.isShown()) {
                return ((Checkable) x).isChecked();
            }
        }
        for (View x : all) {
            if (!x.isShown()) continue;
            for (int st : x.getDrawableState()) {
                if (st == android.R.attr.state_checked) return true;
            }
            String cd = SheinExtension.norm(
                    String.valueOf(x.getContentDescription()));
            if (cd.contains("no seleccionado")
                    || cd.contains("not selected")
                    || cd.contains("unchecked")
                    || cd.contains("desactivado")) {
                return false;
            }
            if (cd.contains("seleccionado") || cd.contains("selected")
                    || cd.contains("checked") || cd.contains("activado")) {
                return true;
            }
        }
        if (toggle.isSelected() || toggle.isActivated()) return true;
        return null;
    }

    private static double totalAmount(View decor) {
        String text = SheinExtension.visibleViewText(decor);
        double best = 0;
        for (String key : new String[]{"total", "realizar el pedido",
                "place order"}) {
            int at = text.indexOf(key);
            while (at >= 0) {
                String near = text.substring(Math.max(0, at - 40),
                        Math.min(text.length(), at + 80));
                Matcher m = MONEY.matcher(near);
                while (m.find()) {
                    double v = parseMoney(m.group(1));
                    if (v > best) best = v;
                }
                at = text.indexOf(key, at + key.length());
            }
        }
        return best;
    }

    private static double parseMoney(String s) {
        try {
            return Double.parseDouble(s.replace(",", ""));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    // ---------- 3) cart price history ----------

    /**
     * One scheduled check, fully in the background: SHEIN's own
     * cart request is invoked inside the process (the same one the
     * cart screen uses, with the app's own session handling; no
     * tokens or cookies are read), and the fresh cart model it
     * parses is read locally. No activity is opened, nothing is
     * tapped and no "tap to check" notification is posted. If fresh
     * data does not arrive, the check is postponed silently and
     * only the log says so. Only product fields are read and the
     * log carries counts only.
     *
     * @return true when fresh prices were recorded
     */
    static boolean runBackgroundPriceCheck(Context context) {
        if (bgCheckRunning) return false;
        bgCheckRunning = true;
        try {
            Object before = cachedCartInfo();
            String beforePrint = itemsFingerprint(
                    itemsFromCartInfo(before));
            if (!invokeInternalCartRequest(context)) {
                ErrorLog.log("carrito", "rastreo en segundo plano: "
                        + "sin datos frescos, se pospone");
                return false;
            }
            long started = System.currentTimeMillis();
            long deadline = started + 45000;
            while (System.currentTimeMillis() < deadline) {
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
                Object now = cachedCartInfo();
                if (now == null) continue;
                List<CartItem> items = itemsFromCartInfo(now);
                if (items.isEmpty()) continue;
                boolean fresh = now != before
                        || !itemsFingerprint(items).equals(beforePrint);
                if (!fresh
                        && System.currentTimeMillis() - started
                                < 15000) {
                    continue;
                }
                // The internal request was invoked and the cart
                // model reads back: identical prices are a valid
                // check with no changes, not missing data. Only
                // no readable cart at all is "sin datos frescos".
                recordCartItems(items, true, true);
                ErrorLog.log("carrito", "rastreo en segundo plano: "
                        + (fresh
                                ? "precios revisados sin abrir la "
                                        + "app, productos: "
                                : "precios revisados, sin cambios, "
                                        + "productos: ")
                        + items.size());
                return true;
            }
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "sin datos frescos, se pospone");
            return false;
        } catch (Throwable t) {
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "sin datos frescos, se pospone ("
                    + t.getClass().getSimpleName() + ")");
            return false;
        } finally {
            bgCheckRunning = false;
        }
    }

    private static String itemsFingerprint(List<CartItem> items) {
        StringBuilder sb = new StringBuilder();
        for (CartItem item : items) {
            sb.append(SheinExtension.norm(item.key()))
                    .append('=').append(item.price).append(';');
        }
        return sb.toString();
    }

    /** SHEIN's in-process cart cache bean, or null. */
    private static Object cachedCartInfo() {
        try {
            Class<?> utils = Class.forName(
                    "com.shein.cart.util.CartCacheUtils");
            Object singleton = null;
            for (java.lang.reflect.Field f
                    : utils.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(
                        f.getModifiers())
                        && f.getType() == utils) {
                    f.setAccessible(true);
                    singleton = f.get(null);
                    break;
                }
            }
            if (singleton == null) return null;
            Object best = null;
            for (java.lang.reflect.Field f
                    : utils.getDeclaredFields()) {
                if (!f.getType().getSimpleName()
                        .equals("CartInfoBean")) {
                    continue;
                }
                f.setAccessible(true);
                Object bean = f.get(singleton);
                if (bean != null
                        && !itemsFromCartInfo(bean).isEmpty()) {
                    best = bean;
                }
            }
            return best;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Products from a parsed cart bean; product fields only. */
    private static List<CartItem> itemsFromCartInfo(Object bean) {
        List<CartItem> out = new ArrayList<>();
        if (bean == null) return out;
        try {
            java.util.Set<Object> seen = Collections.newSetFromMap(
                    new java.util.IdentityHashMap<Object, Boolean>());
            List<Object> beans = new ArrayList<>();
            String[] lists = {"goodsList", "groupList", "mallList",
                    "resultList"};
            boolean anyList = false;
            for (String name : lists) {
                Object value = fieldValue(bean, name);
                if (value != null) {
                    anyList = true;
                    collectCartBeans(value, 0, seen, beans);
                }
            }
            if (!anyList) collectCartBeans(bean, 0, seen, beans);
            java.util.Set<String> keys = new java.util.HashSet<>();
            for (Object b : beans) {
                CartItem item = cartItemFromBean(b);
                if (item == null) continue;
                String dedupe = SheinExtension.norm(item.key())
                        + "|" + item.price + "|" + item.selected;
                if (!keys.add(dedupe)) continue;
                out.add(item);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /**
     * Ask SHEIN itself for fresh cart data, in process and with no
     * UI: its cart request class takes a proceed-predicate and a
     * result handler; the parsed result lands in the app's own
     * cart cache, which cachedCartInfo() then reads. Nothing about
     * the session is touched or read here.
     */
    private static boolean invokeInternalCartRequest(Context context) {
        try {
            ClassLoader loader = context.getClassLoader();
            Class<?> requestClass = Class.forName(
                    "com.shein.cart.shoppingbag2.request.CartRequest2",
                    true, loader);
            java.lang.reflect.Method target = null;
            for (java.lang.reflect.Method m
                    : requestClass.getDeclaredMethods()) {
                Class<?>[] params = m.getParameterTypes();
                if (params.length == 3
                        && params[0] == String.class
                        && params[1].isInterface()
                        && params[1].getSimpleName()
                                .equals("Function1")
                        && params[2].getSimpleName()
                                .equals("NetworkResultHandler")) {
                    target = m;
                    break;
                }
            }
            if (target == null) return false;
            Class<?>[] params = target.getParameterTypes();
            Object proceed = java.lang.reflect.Proxy.newProxyInstance(
                    loader, new Class<?>[]{params[1]},
                    new java.lang.reflect.InvocationHandler() {
                        public Object invoke(Object proxy,
                                java.lang.reflect.Method method,
                                Object[] args) {
                            String name = method.getName();
                            if (name.equals("toString")) {
                                return "morphePriceCheck";
                            }
                            if (name.equals("hashCode")) {
                                return System.identityHashCode(proxy);
                            }
                            if (name.equals("equals")) {
                                return proxy == args[0];
                            }
                            return Boolean.TRUE;
                        }
                    });
            java.lang.reflect.Constructor<?> handlerCtor =
                    params[2].getDeclaredConstructor();
            handlerCtor.setAccessible(true);
            Object handler = handlerCtor.newInstance();
            java.lang.reflect.Constructor<?> requestCtor =
                    requestClass.getDeclaredConstructor();
            requestCtor.setAccessible(true);
            Object request = requestCtor.newInstance();
            target.setAccessible(true);
            target.invoke(request, "", proceed, handler);
            return true;
        } catch (Throwable t) {
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "no se pudo pedir el carrito ("
                    + t.getClass().getSimpleName() + ")");
            return false;
        }
    }

    private static void maybeNotifyPriceChange(CartItem item,
                                               double oldPrice,
                                               double prevMin) {
        String mode = SheinExtension.priceNotifyMode();
        boolean down = item.price < oldPrice;
        boolean historic = item.price < prevMin - 0.005;
        boolean send;
        if ("none".equals(mode)) send = false;
        else if ("up".equals(mode)) send = !down;
        else if ("both".equals(mode)) send = true;
        else if ("historic".equals(mode)) send = historic;
        else send = down; // "down" default
        double pct = oldPrice > 0
                ? (item.price - oldPrice) * 100.0 / oldPrice : 0;
        ErrorLog.log("carrito", "precio " + (down ? "bajo" : "subio")
                + (historic ? " (minimo historico)" : "")
                + ", cambio " + String.format(Locale.US, "%+.1f%%", pct)
                + (send ? ", notificado" : ", sin notificacion"));
        if (!send) return;
        Context c = SheinExtension.appContext();
        if (c == null) return;
        try {
            NotificationManager nm = (NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            String channel = "morphe_shein_prices";
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(
                        channel,
                        SheinExtension.t("Historial de precios",
                                "Price history"),
                        NotificationManager.IMPORTANCE_DEFAULT));
            }
            String title = item.title.length() > 48
                    ? item.title.substring(0, 48) + "\u2026" : item.title;
            String text = money(oldPrice) + " \u2192 " + money(item.price)
                    + " (" + String.format(Locale.US, "%+.1f%%", pct) + ")"
                    + (historic ? SheinExtension.t(
                            " \u00b7 m\u00ednimo hist\u00f3rico",
                            " \u00b7 lowest ever") : "");
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, channel)
                    : new Notification.Builder(c);
            b.setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle()
                            .bigText(text))
                    .setAutoCancel(true);
            nm.notify(7712420 + Math.abs(productId(item).hashCode() % 1000),
                    b.build());
        } catch (Throwable ignored) {
        }
    }

    private static boolean isCart(String t) {
        // The bottom nav says Cesta/Comprar on every tab, so those
        // alone never prove the cart is the visible page.
        if (t.contains("ofertas del carrito")
                || t.contains("articulos seleccionados")
                || t.contains("cart offers")
                || t.contains("selected items")) return true;
        boolean cart = t.contains("carrito") || t.contains("shopping bag")
                || t.contains("my cart");
        boolean ship = t.contains("envio nacional")
                || t.contains("por categoria") || t.contains("internacional");
        return cart && ship;
    }

    private static final class Point {
        long ts;
        double price;
    }

    private static final class Product {
        String id;
        String title;
        final List<Point> points = new ArrayList<>();
    }

    private static Map<String, Product> loadHistory() {
        Map<String, Product> out = new LinkedHashMap<>();
        SharedPreferences p = SheinExtension.prefs();
        if (p == null) return out;
        String data = p.getString(HISTORY_KEY, "");
        if (data == null || data.isEmpty()) return out;
        for (String line : data.split("\n")) {
            String[] f = line.split("\\|", -1);
            if (f.length < 4) continue;
            // Never drop a stored product here. An earlier build
            // "cleaned" entries whose variant had no slash (for
            // example a plain size like 38) and saved over the
            // file, so the user's price history vanished between
            // updates. Whatever is stored stays stored.
            try {
                Product pr = out.get(f[0]);
                if (pr == null) {
                    pr = new Product();
                    pr.id = f[0];
                    pr.title = f[1];
                    out.put(f[0], pr);
                }
                Point pt = new Point();
                pt.ts = Long.parseLong(f[2]);
                pt.price = Double.parseDouble(f[3]);
                pr.points.add(pt);
            } catch (Throwable ignored) {
            }
        }
        return mergeStoredDuplicates(out);
    }

    /** Old dev.16 entries mixed promo labels in as products. */
    private static boolean isStoredProductTitle(String stored) {
        if (stored == null) return false;
        int sep = stored.lastIndexOf(" \u00b7 ");
        if (sep < 0) return false;
        String title = stored.substring(0, sep).trim();
        String variant = stored.substring(sep + 3).trim();
        return isRealTitle(title)
                && (variant.isEmpty() || isVariantText(variant));
    }

    /**
     * The same product is written differently depending on the
     * source: the screen shows a short title and a variant like
     * "azul real / 38", the cart data carries the long title and
     * maybe just "38". Match stored history tolerantly (shared
     * title words + compatible variant) so records survive
     * updates and source changes instead of starting over.
     */
    private static java.util.Set<String> wordSet(String text) {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (text == null) return out;
        for (String w : SheinExtension.norm(text).split("[^a-z0-9]+")) {
            if (w.length() >= 2) out.add(w);
        }
        return out;
    }

    private static String[] splitKey(String key) {
        if (key == null) return new String[]{"", ""};
        int sep = key.lastIndexOf(" \u00b7 ");
        if (sep < 0) return new String[]{key.trim(), ""};
        return new String[]{key.substring(0, sep).trim(),
                key.substring(sep + 3).trim()};
    }

    private static boolean variantCompatible(String a, String b) {
        java.util.Set<String> wa = wordSet(a);
        java.util.Set<String> wb = wordSet(b);
        if (wa.isEmpty() || wb.isEmpty()) return true;
        java.util.Set<String> numsA = new java.util.HashSet<>();
        java.util.Set<String> numsB = new java.util.HashSet<>();
        for (String w : wa) if (w.matches("[0-9]+")) numsA.add(w);
        for (String w : wb) if (w.matches("[0-9]+")) numsB.add(w);
        if (!numsA.isEmpty() && !numsB.isEmpty()) {
            for (String w : numsA) if (numsB.contains(w)) return true;
            return false;
        }
        int shared = 0;
        for (String w : wa) if (wb.contains(w)) shared++;
        return shared * 2 >= Math.min(wa.size(), wb.size());
    }

    private static double titleOverlap(String a, String b) {
        java.util.Set<String> wa = wordSet(a);
        java.util.Set<String> wb = wordSet(b);
        if (wa.isEmpty() || wb.isEmpty()) return 0;
        int shared = 0;
        for (String w : wa) if (wb.contains(w)) shared++;
        return (double) shared / Math.min(wa.size(), wb.size());
    }

    private static Product findHistoryProduct(
            Map<String, Product> history, CartItem item) {
        Product exact = history.get(productId(item));
        if (exact != null) return exact;
        Product best = null;
        double bestScore = 0;
        for (Product pr : history.values()) {
            String[] parts = splitKey(pr.title);
            if (!variantCompatible(parts[1], item.variant)) continue;
            double score = titleOverlap(parts[0], item.title);
            if (score >= 0.6 && score > bestScore) {
                bestScore = score;
                best = pr;
            }
        }
        return best;
    }

    /** Fold stored duplicates of one product into a single record. */
    private static Map<String, Product> mergeStoredDuplicates(
            Map<String, Product> in) {
        Map<String, Product> out = new LinkedHashMap<>();
        for (Product pr : in.values()) {
            String[] parts = splitKey(pr.title);
            Product match = null;
            for (Product kept : out.values()) {
                String[] kp = splitKey(kept.title);
                if (variantCompatible(kp[1], parts[1])
                        && titleOverlap(kp[0], parts[0]) >= 0.6) {
                    match = kept;
                    break;
                }
            }
            if (match == null) {
                out.put(pr.id, pr);
            } else {
                for (Point pt : pr.points) {
                    boolean dup = false;
                    for (Point q : match.points) {
                        if (q.ts == pt.ts && q.price == pt.price) {
                            dup = true;
                            break;
                        }
                    }
                    if (!dup) match.points.add(pt);
                }
                java.util.Collections.sort(match.points,
                        new java.util.Comparator<Point>() {
                            public int compare(Point a, Point b) {
                                return Long.compare(a.ts, b.ts);
                            }
                        });
                if (pr.title.length() > match.title.length()) {
                    match.title = pr.title;
                }
            }
        }
        return out;
    }

    private static void saveHistory(Map<String, Product> map) {
        SharedPreferences p = SheinExtension.prefs();
        if (p == null) return;
        StringBuilder sb = new StringBuilder();
        int products = 0;
        for (Product pr : map.values()) {
            if (++products > 300) break;
            int from = Math.max(0, pr.points.size() - 120);
            for (int i = from; i < pr.points.size(); i++) {
                Point pt = pr.points.get(i);
                sb.append(pr.id).append('|')
                        .append(pr.title.replace("|", " ")
                                .replace("\n", " "))
                        .append('|').append(pt.ts)
                        .append('|').append(pt.price).append('\n');
            }
        }
        p.edit().putString(HISTORY_KEY, sb.toString()).apply();
    }

    private static void recordCartItems(List<CartItem> items,
                                        boolean force,
                                        boolean notifyChanges) {
        if (items.isEmpty()) return;
        Map<String, Product> history = loadHistory();
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (CartItem item : items) {
            if (item.price <= 0) continue;
            Product pr = findHistoryProduct(history, item);
            if (pr == null) {
                pr = new Product();
                pr.id = productId(item);
                pr.title = item.key();
                history.put(pr.id, pr);
            } else if (!item.key().equals(pr.title)
                    && item.key().length() >= pr.title.length()) {
                // Same product, fuller writing: keep the old id and
                // every point, just refresh the stored label.
                pr.title = item.key();
                changed = true;
            }
            Point last = pr.points.isEmpty() ? null
                    : pr.points.get(pr.points.size() - 1);
            double prevMin = Double.MAX_VALUE;
            for (Point pt : pr.points) prevMin = Math.min(prevMin, pt.price);
            if (force || last == null
                    || Math.abs(last.price - item.price) > 0.005
                    || now - last.ts > 6L * 60 * 60 * 1000) {
                Point pt = new Point();
                pt.ts = now;
                pt.price = item.price;
                pr.points.add(pt);
                changed = true;
                if (notifyChanges && last != null
                        && Math.abs(last.price - item.price) > 0.005) {
                    maybeNotifyPriceChange(item, last.price, prevMin);
                }
            }
        }
        if (changed) {
            saveHistory(history);
            ErrorLog.log("carrito", "historial de precios actualizado, "
                    + "productos: " + history.size());
        }
    }

    private static final class CartItem {
        View row;
        View anchor;
        View rightEdge;
        String title;
        String variant;
        double price;
        int titleCount;
        boolean selected;
        String imageUrl;

        String key() {
            return title + " \u00b7 " + variant;
        }
    }

    private static boolean isPromoText(String n) {
        String[] promo = {
                "venta flash", "flash sale", "de dto", "% dto", "dto ",
                "ultimo dia", "last day", "envio gratis", "free shipping",
                "lista de deseos", "wish list", "wishlist", "entrega en",
                "delivery in", "menos del", "obten ", "agrega ",
                "descuento", "discount", "cupon", "coupon", "puntos",
                "points", "total", "subtotal", "pagar", "checkout",
                "carrito", "cesta", "shopping bag", "envio nacional",
                "internacional", "international", "local", "anadir",
                "add ", "gratis", "free", "recompensa", "reward",
                "mas bajo", "lowest", "pagado", "paid", "oferta",
                "sale", "promocion", "promo", "ahorra", "save ",
                "devolucion", "return", "garantia", "warranty"};
        for (String x : promo) if (n.contains(x)) return true;
        return n.matches(".*\\d+\\s*%.*")
                || n.matches(".*-\\d+%.*");
    }

    private static boolean isRealTitle(String raw) {
        if (raw == null) return false;
        String t = raw.trim();
        if (t.length() < 10 || t.length() > 160) return false;
        String n = SheinExtension.norm(t);
        if (isPromoText(n)) return false;
        if (MONEY.matcher(t).find()) return false;
        int letters = 0;
        for (int i = 0; i < t.length(); i++) {
            if (Character.isLetter(t.charAt(i))) letters++;
        }
        return letters >= 8;
    }

    private static boolean isVariantText(String raw) {
        if (raw == null) return false;
        String t = raw.trim();
        if (t.length() < 3 || t.length() > 220) return false;
        String n = SheinExtension.norm(t);
        if (MONEY.matcher(t).find()) return false;
        return t.contains("/")
                || n.startsWith("talla") || n.startsWith("size")
                || n.startsWith("color") || n.contains(" talla ")
                || n.contains(" size ");
    }

    private static boolean isOrangePrice(int color) {
        int r = Color.red(color);
        int g = Color.green(color);
        int b = Color.blue(color);
        return r > 200 && g > 40 && g < 170 && b < 130;
    }


    /**
     * Visible-only collector: hidden pager tabs keep thousands of
     * views in the hierarchy and the generic collector's cap cut
     * the scan before the international cart section. Prune
     * invisible subtrees and our own injected views.
     */
    private static void collectVisible(View decor, View v,
                                       List<View> out, int depth) {
        // Deep cap: the international cart section lives inside a
        // nested list several levels below the national one, and a
        // 26-level cap cut the scan before reaching it, so only
        // the first (national) product ever got its history link.
        // Off-screen subtrees are pruned below, so walking deeper
        // stays bounded.
        if (v == null || depth > 80 || out.size() > 40000) return;
        if (v.getVisibility() != View.VISIBLE || v.getAlpha() == 0f) {
            return;
        }
        if (v != decor && v.getWidth() > 0 && v.getHeight() > 0) {
            // The tab pager keeps the other tabs VISIBLE but parked
            // off-screen; walking them filled the scan cap before
            // the international cart section was reached, so only
            // the first product ever got its history link.
            int[] loc = new int[2];
            int[] dloc = new int[2];
            v.getLocationOnScreen(loc);
            decor.getLocationOnScreen(dloc);
            int x = loc[0] - dloc[0];
            int y = loc[1] - dloc[1];
            if (x + v.getWidth() <= 0 || x >= decor.getWidth()
                    || y + v.getHeight() <= 0
                    || y >= decor.getHeight()) {
                return;
            }
        }
        Object tag = v.getTag();
        if (tag instanceof String
                && ((String) tag).startsWith(BUTTON_PREFIX)) return;
        if (tag instanceof Integer
                && ((Integer) tag == PANEL_TAG
                        || (Integer) tag == PAGE_TAG)) return;
        out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                collectVisible(decor, g.getChildAt(i), out, depth + 1);
            }
        }
    }

    private static boolean onScreen(View decor, View v) {
        if (v.getWidth() == 0 || v.getHeight() == 0) return false;
        int[] loc = new int[2];
        int[] dloc = new int[2];
        v.getLocationOnScreen(loc);
        decor.getLocationOnScreen(dloc);
        int x = loc[0] - dloc[0];
        int y = loc[1] - dloc[1];
        return x + v.getWidth() > 0 && x < decor.getWidth()
                && y + v.getHeight() > 0 && y < decor.getHeight();
    }

    /**
     * Product rows by their visible anchors: a real title, the
     * variant under it and the big main price under that, all in
     * the same column. Container scanning missed the
     * international rows: their long variant text counted as a
     * second title inside the row, so the row was rejected as a
     * section holding several products, and only the national
     * product ever got its link.
     */
    private static List<CartItem> scanCartItems(View decor) {
        List<CartItem> out = new ArrayList<>();
        List<View> all = new ArrayList<>();
        collectVisible(decor, decor, all, 0);
        float density = decor.getResources().getDisplayMetrics().density;
        int decorW = decor.getWidth();
        int decorH = decor.getHeight();
        // Everything below the sold-out / recommendations header
        // is not a cart product. Find the cutoff first, in its own
        // pass: traversal order is not screen order, so a header
        // found late used to let recommendation rows in (and a
        // header found early in a parked tab cut real rows).
        int cutoffY = Integer.MAX_VALUE;
        int[] dloc0 = new int[2];
        decor.getLocationOnScreen(dloc0);
        for (View x : all) {
            if (!(x instanceof TextView) || !x.isShown()
                    || !onScreen(decor, x)) continue;
            String n = SheinExtension.norm(
                    String.valueOf(((TextView) x).getText()).trim());
            if (n.contains("articulos agotados")
                    || n.contains("invalid items")
                    || n.contains("algo parecido")
                    || n.contains("tambien te puede gustar")
                    || n.contains("you may also like")) {
                int[] loc = new int[2];
                x.getLocationOnScreen(loc);
                cutoffY = Math.min(cutoffY, loc[1] - dloc0[1]);
            }
        }
        List<TextView> titles = new ArrayList<>();
        List<TextView> variants = new ArrayList<>();
        List<TextView> prices = new ArrayList<>();
        List<Double> priceValues = new ArrayList<>();
        java.util.Set<String> visibleTitles = new java.util.HashSet<>();
        for (View x : all) {
            if (!(x instanceof TextView) || !x.isShown()
                    || !onScreen(decor, x)) continue;
            TextView tv = (TextView) x;
            String raw = String.valueOf(tv.getText()).trim();
            if (raw.isEmpty()) continue;
            String n = SheinExtension.norm(raw);
            int[] loc = new int[2];
            tv.getLocationOnScreen(loc);
            int[] dloc = new int[2];
            decor.getLocationOnScreen(dloc);
            int y = loc[1] - dloc[1];
            if (y > decorH - 64 * density) continue;
            if (y >= cutoffY) continue;
            int left = loc[0] - dloc[0];
            // Product text sits right of the thumbnail; store and
            // section headers start at the left edge.
            boolean inColumn = left >= decorW * 0.15f;
            if (!inColumn) continue;
            // Title vs variant by how SHEIN draws them, not by a
            // slash: titles are larger and near-black, variants
            // smaller and grey. A long variant used to count as a
            // second title and its row was rejected.
            float textDp = tv.getTextSize() / density;
            int color = tv.getCurrentTextColor();
            boolean dark = Color.red(color) < 110
                    && Color.green(color) < 110
                    && Color.blue(color) < 110;
            if (isRealTitle(raw) && textDp >= 13f && dark) {
                titles.add(tv);
                visibleTitles.add(n);
                continue;
            }
            if (isVariantText(raw)) {
                variants.add(tv);
                continue;
            }
            double value = mainPriceValue(tv, raw, density);
            if (value > 0) {
                prices.add(tv);
                priceValues.add(value);
            }
        }
        lastVisibleTitles = visibleTitles.size();
        lastScanCounts = "titulos=" + titles.size()
                + " variantes=" + variants.size()
                + " precios=" + prices.size();
        java.util.Set<String> usedTitles = new java.util.HashSet<>();
        for (int i = 0; i < prices.size(); i++) {
            TextView priceView = prices.get(i);
            int[] ploc = new int[2];
            priceView.getLocationOnScreen(ploc);
            int[] dloc = new int[2];
            decor.getLocationOnScreen(dloc);
            int priceTop = ploc[1] - dloc[1];
            int priceLeft = ploc[0] - dloc[0];
            if (priceTop >= cutoffY) continue;
            // The product title is the closest real title above
            // the price in the same column.
            TextView bestTitle = null;
            int bestGap = Integer.MAX_VALUE;
            for (TextView t : titles) {
                int[] tloc = new int[2];
                t.getLocationOnScreen(tloc);
                int titleBottom = tloc[1] - dloc[1] + t.getHeight();
                int titleLeft = tloc[0] - dloc[0];
                int gap = priceTop - titleBottom;
                if (gap < -4 * density || gap > 220 * density) continue;
                if (Math.abs(titleLeft - priceLeft) > 140 * density) continue;
                if (gap < bestGap) {
                    bestGap = gap;
                    bestTitle = t;
                }
            }
            if (bestTitle == null) continue;
            String title = String.valueOf(bestTitle.getText()).trim();
            if (!usedTitles.add(SheinExtension.norm(title))) continue;
            String variant = "";
            int bestVariantGap = Integer.MAX_VALUE;
            for (TextView v : variants) {
                int[] vloc = new int[2];
                v.getLocationOnScreen(vloc);
                int vTop = vloc[1] - dloc[1];
                int vLeft = vloc[0] - dloc[0];
                if (vTop >= priceTop || vTop < priceTop - 200 * density) {
                    continue;
                }
                if (Math.abs(vLeft - priceLeft) > 140 * density) continue;
                int gap = priceTop - vTop;
                if (gap < bestVariantGap) {
                    bestVariantGap = gap;
                    variant = String.valueOf(v.getText()).trim();
                }
            }
            CartItem item = new CartItem();
            item.row = priceView;
            item.anchor = priceView;
            item.rightEdge = widestAncestor(decor, priceView);
            item.title = title;
            item.variant = variant;
            item.price = priceValues.get(i);
            item.titleCount = 1;
            out.add(item);
        }
        java.util.Collections.sort(out,
                new java.util.Comparator<CartItem>() {
                    public int compare(CartItem a, CartItem b) {
                        int[] la = new int[2];
                        int[] lb = new int[2];
                        a.anchor.getLocationOnScreen(la);
                        b.anchor.getLocationOnScreen(lb);
                        return Integer.compare(la[1], lb[1]);
                    }
                });
        return out;
    }

    /** Big main price only; the crossed comparison price is not it. */
    private static double mainPriceValue(TextView tv, String raw,
                                         float density) {
        boolean struck = (tv.getPaintFlags()
                & android.graphics.Paint.STRIKE_THRU_TEXT_FLAG) != 0;
        if (struck) return 0;
        Matcher m = MONEY.matcher(raw);
        if (m.find()) {
            boolean main = isOrangePrice(tv.getCurrentTextColor())
                    && tv.getTextSize() >= 12 * density
                    || tv.getTextSize() >= 17 * density;
            return main ? parseMoney(m.group(1)) : 0;
        }
        if (raw.matches("[0-9]{1,3}(,[0-9]{3})*(\\.[0-9]{1,2})?")
                && tv.getTextSize() >= 15 * density
                && isOrangePrice(tv.getCurrentTextColor())) {
            return parseMoney(raw);
        }
        return 0;
    }

    /** Widest ancestor still inside the cart, for the right edge. */
    private static View widestAncestor(View decor, View v) {
        View best = v;
        android.view.ViewParent p = v.getParent();
        while (p instanceof View && p != decor) {
            View pv = (View) p;
            if (pv.getWidth() >= decor.getWidth() * 0.72f
                    && pv.getWidth() <= decor.getWidth()) {
                best = pv;
            }
            p = pv.getParent();
        }
        return best;
    }

    private static boolean isAncestor(View maybeParent, View v) {
        android.view.ViewParent p = v.getParent();
        while (p instanceof View) {
            if (p == maybeParent) return true;
            p = ((View) p).getParent();
        }
        return false;
    }

    private static void removeHistoryPanel(View decor) {
        if (!(decor instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) decor;
        for (int i = g.getChildCount() - 1; i >= 0; i--) {
            View c = g.getChildAt(i);
            Object tag = c.getTag();
            if (tag instanceof Integer && (Integer) tag == PANEL_TAG) {
                g.removeView(c);
            }
        }
    }

    private static String productId(CartItem item) {
        return Integer.toHexString(
                SheinExtension.norm(item.key()).hashCode());
    }

    // Buttons live on the decor but are repositioned in the same
    // frame the list scrolls (pre-draw), so they stay glued to
    // their row with zero lag. Injecting them inside the holder
    // broke SHEIN's own row binding: the first cart product
    // rendered empty and no button showed (dev.19).
    private static final java.util.Map<View, CartItem> buttonRows =
            new java.util.WeakHashMap<>();
    private static java.lang.ref.WeakReference<View> preDrawDecor;

    private static int ensureHistoryButtons(final Activity a,
                                             final View decor,
                                             List<CartItem> items) {
        removeHistoryPanel(decor);
        if (!(decor instanceof FrameLayout)) return 0;
        FrameLayout frame = (FrameLayout) decor;
        List<View> existing = new ArrayList<>();
        for (int i = 0; i < frame.getChildCount(); i++) {
            View x = frame.getChildAt(i);
            Object tag = x.getTag();
            if (tag instanceof String
                    && ((String) tag).startsWith(BUTTON_PREFIX)) {
                existing.add(x);
            }
        }
        float density = a.getResources().getDisplayMetrics().density;
        List<View> used = new ArrayList<>();
        for (final CartItem item : items) {
            String id = productId(item);
            TextView button = null;
            for (View x : existing) {
                if (!used.contains(x)
                        && (BUTTON_PREFIX + id).equals(x.getTag())) {
                    button = (TextView) x;
                    break;
                }
            }
            if (button == null) {
                button = new TextView(a);
                button.setText(SheinExtension.t("Historial \u203a",
                        "History \u203a"));
                button.setTextSize(12);
                button.setTextColor(0xFFFA6338);
                button.setGravity(Gravity.CENTER);
                int px = (int) (8 * density);
                int py = (int) (4 * density);
                button.setPadding(px, py, px, py);
                GradientDrawable pill = new GradientDrawable();
                pill.setColor(Color.WHITE);
                pill.setCornerRadius(12 * density);
                pill.setStroke(Math.max(1, (int) density), 0xFFE8E8E8);
                button.setBackground(pill);
                button.setClickable(true);
                button.setTag(BUTTON_PREFIX + id);
            }
            if (button.getParent() != frame) {
                if (button.getParent() instanceof ViewGroup) {
                    ((ViewGroup) button.getParent()).removeView(button);
                }
                frame.addView(button, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            button.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    openProductPage(a, decor, item);
                }
            });
            buttonRows.put(button, item);
            used.add(button);
        }
        for (View x : existing) {
            if (!used.contains(x)) {
                buttonRows.remove(x);
                if (x.getParent() instanceof ViewGroup) {
                    ((ViewGroup) x.getParent()).removeView(x);
                }
            }
        }
        if (preDrawDecor == null || preDrawDecor.get() != decor) {
            // A new activity means a new decor: re-hook, or buttons
            // created before layout stay hidden forever.
            preDrawDecor = new java.lang.ref.WeakReference<>(decor);
            decor.getViewTreeObserver().addOnPreDrawListener(
                    new android.view.ViewTreeObserver.OnPreDrawListener() {
                        public boolean onPreDraw() {
                            positionHistoryButtons(decor);
                            return true;
                        }
                    });
        }
        positionHistoryButtons(decor);
        int visible = 0;
        for (View b : used) {
            if (b.getVisibility() == View.VISIBLE) visible++;
        }
        return visible;
    }

    /** Glue each link under its row's quantity, same frame. */
    private static void positionHistoryButtons(View decor) {
        if (buttonRows.isEmpty()) return;
        if (decor.findViewWithTag(PAGE_TAG) != null) {
            // The history page is open: no row links over it.
            for (View b : buttonRows.keySet()) {
                b.setVisibility(View.GONE);
            }
            return;
        }
        float density = decor.getResources()
                .getDisplayMetrics().density;
        int[] decorLoc = new int[2];
        decor.getLocationOnScreen(decorLoc);
        for (Map.Entry<View, CartItem> e
                : new ArrayList<>(buttonRows.entrySet())) {
            View button = e.getKey();
            CartItem item = e.getValue();
            View anchor = item == null ? null : item.anchor;
            if (button.getParent() == null || anchor == null
                    || !anchor.isShown() || !onScreen(decor, anchor)) {
                button.setVisibility(View.GONE);
                continue;
            }
            int bw = button.getWidth();
            int bh = button.getHeight();
            if (bw == 0 || bh == 0) {
                button.measure(
                        View.MeasureSpec.makeMeasureSpec(0,
                                View.MeasureSpec.UNSPECIFIED),
                        View.MeasureSpec.makeMeasureSpec(0,
                                View.MeasureSpec.UNSPECIFIED));
                bw = button.getMeasuredWidth();
                bh = button.getMeasuredHeight();
                if (bw == 0 || bh == 0) continue;
            }
            int[] loc = new int[2];
            anchor.getLocationOnScreen(loc);
            int right = decor.getWidth();
            if (item.rightEdge != null && item.rightEdge.isShown()) {
                int[] rloc = new int[2];
                item.rightEdge.getLocationOnScreen(rloc);
                right = rloc[0] - decorLoc[0] + item.rightEdge.getWidth();
            }
            float x = right - bw - 12 * density;
            float y = loc[1] - decorLoc[1] + anchor.getHeight()
                    + 4 * density;
            boolean visible = y + bh > 0
                    && y < decor.getHeight() - 56 * density
                    && x + bw > 0 && x < decor.getWidth();
            button.setVisibility(visible ? View.VISIBLE : View.GONE);
            if (visible) {
                button.setX(x);
                button.setY(y);
                button.bringToFront();
            }
        }
    }

    private static void removeHistoryButtons(View decor) {
        buttonRows.clear();
        if (!(decor instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) decor;
        for (int i = g.getChildCount() - 1; i >= 0; i--) {
            View x = g.getChildAt(i);
            Object tag = x.getTag();
            if (tag instanceof String
                    && ((String) tag).startsWith(BUTTON_PREFIX)) {
                g.removeView(x);
            }
        }
    }


    // ---------- cart data model (already parsed by SHEIN) ----------

    private static String lastCartSource = "ninguna";

    /**
     * Products from the cart data SHEIN already loaded in process
     * (CartItemBean / CartItemBean2 behind the cart adapter), read
     * by reflection. No network is touched and only product fields
     * are read: title, variant, price, selected and image. If the
     * model is not found (future SHEIN version), fall back to the
     * old on-screen scan so the feature degrades instead of dying.
     */
    private static List<CartItem> readCartItems(View decor) {
        return readCartItems(decor, false);
    }

    private static List<CartItem> readCartItems(View decor,
                                                boolean force) {
        long now = System.currentTimeMillis();
        if (!force && !lastCartItems.isEmpty()
                && now - lastModelReadAt < 3000) {
            return lastCartItems;
        }
        List<CartItem> items = readModelCartItems(decor);
        boolean fromModel = !items.isEmpty();
        // Union with the on-screen scan: whichever source misses a
        // product (a group not bound yet, a price drawn with
        // spans), the other one can still contribute it.
        List<CartItem> screen = scanCartItems(decor);
        boolean fromScreen = false;
        for (CartItem extra : screen) {
            boolean dup = false;
            for (CartItem kept : items) {
                if (variantCompatible(kept.variant, extra.variant)
                        && titleOverlap(kept.title, extra.title) >= 0.6) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                items.add(extra);
                fromScreen = true;
            }
        }
        lastCartSource = fromModel && fromScreen ? "datos+pantalla"
                : fromModel ? "datos" : fromScreen ? "pantalla"
                : "ninguna";
        if (!items.isEmpty()) {
            lastCartItems = items;
            lastModelReadAt = now;
        }
        return items;
    }

    private static List<CartItem> readModelCartItems(View decor) {
        List<CartItem> out = new ArrayList<>();
        try {
            List<View> all = new ArrayList<>();
            SheinExtension.collectViews(decor, all, 0);
            // The whole cart model (national + international
            // groups, selected or not, out of stock) hangs off the
            // activity / view-model graph, not only off the rows
            // already bound on screen. Processing is purely local:
            // only product fields are read, nothing personal is
            // stored or logged.
            java.util.Set<Object> seen = Collections.newSetFromMap(
                    new java.util.IdentityHashMap<Object, Boolean>());
            List<Object> beans = new ArrayList<>();
            for (View v : all) {
                Object adapter = callNoArg(v, "getAdapter");
                if (adapter != null) {
                    collectCartBeans(adapter, 0, seen, beans);
                }
                Object tag = v.getTag();
                if (tag != null && !(tag instanceof String)
                        && !(tag instanceof Integer)) {
                    collectCartBeans(tag, 0, seen, beans);
                }
                if (beans.size() >= 300) break;
            }
            if (beans.size() < 10) {
                Object ctx = decor.getContext();
                if (ctx != null) collectCartBeans(ctx, 0, seen, beans);
            }
            for (Object bean : beans) {
                CartItem item = cartItemFromBean(bean);
                if (item == null) continue;
                boolean dup = false;
                for (CartItem kept : out) {
                    if (kept.selected == item.selected
                            && variantCompatible(kept.variant,
                                    item.variant)
                            && titleOverlap(kept.title,
                                    item.title) >= 0.6) {
                        // Keep the fuller writing of the two.
                        if (item.key().length() > kept.key().length()) {
                            kept.title = item.title;
                            kept.variant = item.variant;
                        }
                        if (kept.imageUrl == null
                                || kept.imageUrl.isEmpty()) {
                            kept.imageUrl = item.imageUrl;
                        }
                        dup = true;
                        break;
                    }
                }
                if (!dup) out.add(item);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static boolean isCartBean(Object o) {
        if (o == null) return false;
        String name = o.getClass().getSimpleName();
        return name.equals("CartItemBean") || name.equals("CartItemBean2");
    }

    /** Bounded walk of the adapter object graph looking for beans. */
    private static void collectCartBeans(Object o, int depth,
            java.util.Set<Object> seen, List<Object> beans) {
        if (o == null || depth > 9 || beans.size() >= 300
                || seen.size() > 60000 || !seen.add(o)) {
            return;
        }
        if (isCartBean(o)) {
            beans.add(o);
            return;
        }
        if (o instanceof List) {
            List<?> list = (List<?>) o;
            int n = Math.min(list.size(), 1000);
            for (int i = 0; i < n; i++) {
                collectCartBeans(list.get(i), depth + 1, seen, beans);
            }
            return;
        }
        if (o instanceof Map) {
            int n = 0;
            for (Object value : ((Map<?, ?>) o).values()) {
                if (++n > 500) break;
                collectCartBeans(value, depth + 1, seen, beans);
            }
            return;
        }
        Class<?> cls = o.getClass();
        String clsName = cls.getName();
        if (cls.isArray()) {
            int n = Math.min(java.lang.reflect.Array.getLength(o), 200);
            for (int i = 0; i < n; i++) {
                collectCartBeans(java.lang.reflect.Array.get(o, i),
                        depth + 1, seen, beans);
            }
            return;
        }
        if (clsName.startsWith("java.") || clsName.startsWith("android.")
                || clsName.startsWith("androidx.")
                || clsName.startsWith("kotlin.")
                || o instanceof View || o instanceof Context) {
            return;
        }
        while (cls != null && !cls.getName().startsWith("java.")
                && !cls.getName().startsWith("android.")) {
            for (java.lang.reflect.Field f : cls.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(
                        f.getModifiers())) {
                    continue;
                }
                String fname = f.getName().toLowerCase(Locale.US);
                // Recommendations and promos are not cart products;
                // walking them only burns the budget before the
                // international group is reached.
                if (fname.contains("recommend") || fname.contains("promo")
                        || fname.contains("associated")
                        || fname.contains("lure")
                        || fname.contains("window")
                        || fname.contains("decor")
                        || fname.contains("handler")
                        || fname.contains("looper")
                        || fname.contains("binder")) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object value = f.get(o);
                    if (value == null || value instanceof String
                            || value instanceof Number
                            || value instanceof Boolean
                            || value instanceof View
                            || value instanceof Context) {
                        continue;
                    }
                    collectCartBeans(value, depth + 1, seen, beans);
                } catch (Throwable ignored) {
                }
            }
            cls = cls.getSuperclass();
        }
    }

    private static Object callNoArg(Object target, String name) {
        Class<?> cls = target.getClass();
        while (cls != null) {
            try {
                java.lang.reflect.Method m =
                        cls.getDeclaredMethod(name);
                m.setAccessible(true);
                return m.invoke(target);
            } catch (Throwable ignored) {
                cls = cls.getSuperclass();
            }
        }
        return null;
    }

    private static Object fieldValue(Object target, String name) {
        if (target == null) return null;
        Class<?> cls = target.getClass();
        while (cls != null) {
            try {
                java.lang.reflect.Field f = cls.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (Throwable ignored) {
                cls = cls.getSuperclass();
            }
        }
        return null;
    }

    private static String stringField(Object target, String... names) {
        for (String name : names) {
            Object value = fieldValue(target, name);
            if (value instanceof String) {
                String text = ((String) value).trim();
                if (!text.isEmpty()) return text;
            }
        }
        return "";
    }

    private static boolean boolField(Object target, String... names) {
        for (String name : names) {
            Object value = fieldValue(target, name);
            if (value instanceof Boolean) return (Boolean) value;
            if (value instanceof String) {
                String text = ((String) value).trim();
                if (text.equals("1") || text.equalsIgnoreCase("true")) {
                    return true;
                }
                if (text.equals("0") || text.equalsIgnoreCase("false")) {
                    return false;
                }
            }
            if (value instanceof Number) {
                return ((Number) value).intValue() != 0;
            }
        }
        return false;
    }

    private static double priceValue(Object priceBean) {
        if (priceBean == null) return 0;
        if (priceBean instanceof Number) {
            return ((Number) priceBean).doubleValue();
        }
        String amount = stringField(priceBean, "amount",
                "amountWithSymbol");
        if (amount.isEmpty() && priceBean instanceof String) {
            amount = (String) priceBean;
        }
        Matcher m = MONEY.matcher(amount.replace(",", ""));
        if (m.find()) {
            try {
                return Double.parseDouble(m.group(1));
            } catch (Throwable ignored) {
            }
        }
        try {
            return Double.parseDouble(
                    amount.replaceAll("[^0-9.]", ""));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static CartItem cartItemFromBean(Object bean) {
        try {
            if (boolField(bean, "isGift", "isCouponGift", "giveaway")) {
                return null;
            }
            Object product = fieldValue(bean, "product");
            if (product != null
                    && "1".equals(stringField(product, "isGift"))) {
                return null;
            }
            String title = stringField(bean, "proTitle");
            String goodsName = stringField(product, "goodsName");
            if (goodsName.length() > title.length()) title = goodsName;
            if (title.isEmpty()) {
                title = stringField(bean, "goodsName");
            }
            // The model is SHEIN's own cart data, not screen text:
            // long international titles are real products, so the
            // screen title gates (length, promo words) must not
            // reject them here.
            if (title.length() < 4 || title.length() > 800) return null;
            int letters = 0;
            for (int i = 0; i < title.length(); i++) {
                if (Character.isLetter(title.charAt(i))) letters++;
            }
            if (letters < 4) return null;
            // Richest variant writing available, so it matches the
            // variant stored from the screen ("azul real / 38",
            // not just "38").
            String variant = "";
            String[] parts = {
                    stringField(product, "attrValueStdName"),
                    stringField(bean, "goodsAttr"),
                    stringField(product, "sizeAttr")};
            for (String part : parts) {
                if (part == null || part.isEmpty()) continue;
                String nPart = SheinExtension.norm(part);
                if (SheinExtension.norm(variant).contains(nPart)) {
                    continue;
                }
                variant = variant.isEmpty() ? part
                        : variant + " / " + part;
            }
            double price = priceValue(fieldValue(bean, "salePrice"));
            if (price <= 0) {
                price = priceValue(fieldValue(bean, "unitPrice"));
            }
            if (price <= 0) {
                price = priceValue(fieldValue(product, "salePrice"));
            }
            if (price <= 0) {
                price = priceValue(fieldValue(bean,
                        "single_discount_price"));
            }
            if (price <= 0) {
                price = priceValue(fieldValue(product, "specialPrice"));
            }
            if (price <= 0) {
                price = priceValue(fieldValue(bean, "totalPrice"));
            }
            if (price <= 0) return null;
            CartItem item = new CartItem();
            item.title = title;
            item.variant = variant;
            item.price = price;
            item.selected = boolField(bean, "isChecked", "is_checked");
            item.imageUrl = stringField(product, "goodsImage",
                    "originalImage");
            return item;
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ---------- one global history button in the filter bar ----------

    private static TextView globalChip(Activity a, float density) {
        TextView chip = new TextView(a);
        chip.setTag(GLOBAL_TAG);
        chip.setText(SheinExtension.t("Historial \u203a",
                "History \u203a"));
        chip.setTextSize(14);
        chip.setTextColor(0xFF222222);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        int px = (int) (14 * density);
        int py = (int) (8 * density);
        chip.setPadding(px, py, px, py);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFF5F5F5);
        bg.setCornerRadius(8 * density);
        chip.setBackground(bg);
        chip.setClickable(true);
        return chip;
    }

    /**
     * One chip inside the cart filter bar itself (Todo / Articulos
     * seleccionados / Local), never overlaid on top of the cart:
     * an overlay covered the "Internacional" header. When the bar
     * is a plain horizontal layout the chip is inserted into it;
     * when it is a scrolling list the bar is wrapped in a row
     * with the chip, so the chip takes real space in the bar and
     * pushes nothing over anything else.
     */
    private static int ensureGlobalButton(final Activity a,
                                          final View decor) {
        try {
            float density = a.getResources().getDisplayMetrics().density;
            List<View> all = new ArrayList<>();
            SheinExtension.collectViews(decor, all, 0);
            View todo = null;
            View selected = null;
            for (View v : all) {
                if (!v.isShown() || !(v instanceof TextView)
                        || Integer.valueOf(GLOBAL_TAG).equals(v.getTag())) {
                    continue;
                }
                String own = SheinExtension.norm(
                        String.valueOf(((TextView) v).getText()));
                if (own.equals("todo") || own.equals("all")) todo = v;
                if (own.equals("articulos seleccionados")
                        || own.equals("selected items")) {
                    selected = v;
                }
            }
            if (todo == null || selected == null) {
                removeGlobalButton(decor);
                return 0;
            }
            View existing = decor.findViewWithTag(GLOBAL_TAG);
            TextView chip = existing instanceof TextView
                    ? (TextView) existing : globalChip(a, density);
            chip.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    openHistoryList(a, decor);
                }
            });
            // Common container of Todo + selected items = the bar.
            View bar = null;
            View todoChild = todo;
            android.view.ViewParent parent = todo.getParent();
            while (parent instanceof View) {
                View candidate = (View) parent;
                if (isAncestor(candidate, selected)) {
                    bar = candidate;
                    break;
                }
                todoChild = candidate;
                parent = candidate.getParent();
            }
            if (bar == null || bar.getHeight() > 96 * density
                    || bar.getWidth() < decor.getWidth() * 0.5f) {
                removeGlobalButton(decor);
                return 0;
            }
            // Already placed inside the bar (or its wrapper row).
            if (chip.getParent() == bar
                    || (chip.getParent() instanceof View
                    && Integer.valueOf(WRAPPER_TAG).equals(
                            ((View) chip.getParent()).getTag()))) {
                chip.setVisibility(View.VISIBLE);
                return 1;
            }
            if (chip.getParent() instanceof ViewGroup) {
                ((ViewGroup) chip.getParent()).removeView(chip);
            }
            ViewGroup barParent = bar.getParent() instanceof ViewGroup
                    ? (ViewGroup) bar.getParent() : null;
            if (bar instanceof LinearLayout
                    && ((LinearLayout) bar).getOrientation()
                    == LinearLayout.HORIZONTAL) {
                LinearLayout row = (LinearLayout) bar;
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins((int) (6 * density), 0,
                        (int) (6 * density), 0);
                lp.gravity = Gravity.CENTER_VERTICAL;
                int at = row.indexOfChild(todoChild) + 1;
                row.addView(chip, Math.max(0, at), lp);
                chip.setVisibility(View.VISIBLE);
                return 1;
            }
            if (bar instanceof ScrollView
                    || bar.getClass().getSimpleName()
                            .contains("HorizontalScrollView")) {
                ViewGroup inner = bar instanceof ViewGroup
                        && ((ViewGroup) bar).getChildCount() > 0
                        && ((ViewGroup) bar).getChildAt(0)
                                instanceof LinearLayout
                        ? (ViewGroup) ((ViewGroup) bar).getChildAt(0)
                        : null;
                if (inner != null) {
                    LinearLayout.LayoutParams lp =
                            new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.setMargins((int) (6 * density), 0,
                            (int) (6 * density), 0);
                    lp.gravity = Gravity.CENTER_VERTICAL;
                    inner.addView(chip, 0, lp);
                    chip.setVisibility(View.VISIBLE);
                    return 1;
                }
            }
            // Scrolling list bar: wrap it in a row with the chip so
            // the chip lives in the bar and covers nothing.
            if (barParent == null) return 0;
            int index = barParent.indexOfChild(bar);
            ViewGroup.LayoutParams barLp = bar.getLayoutParams();
            LinearLayout wrap = new LinearLayout(a);
            wrap.setTag(WRAPPER_TAG);
            wrap.setOrientation(LinearLayout.HORIZONTAL);
            wrap.setGravity(Gravity.CENTER_VERTICAL);
            barParent.removeView(bar);
            LinearLayout.LayoutParams chipLp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            chipLp.setMargins((int) (12 * density), 0,
                    (int) (6 * density), 0);
            chipLp.gravity = Gravity.CENTER_VERTICAL;
            wrap.addView(chip, chipLp);
            wrap.addView(bar, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            barParent.addView(wrap, index, barLp);
            chip.setVisibility(View.VISIBLE);
            return 1;
        } catch (Throwable t) {
            ErrorLog.log("carrito", "boton historial fallo: "
                    + t.getClass().getSimpleName());
            return 0;
        }
    }

    private static void removeGlobalButton(View decor) {
        try {
            View chip = decor.findViewWithTag(GLOBAL_TAG);
            if (chip == null) return;
            ViewGroup parent = chip.getParent() instanceof ViewGroup
                    ? (ViewGroup) chip.getParent() : null;
            if (parent == null) return;
            if (Integer.valueOf(WRAPPER_TAG).equals(parent.getTag())) {
                // Unwrap: give the filter bar its place back.
                ViewGroup grand = parent.getParent() instanceof ViewGroup
                        ? (ViewGroup) parent.getParent() : null;
                View bar = null;
                for (int i = parent.getChildCount() - 1; i >= 0; i--) {
                    View c = parent.getChildAt(i);
                    if (c != chip) bar = c;
                    parent.removeView(c);
                }
                if (grand != null && bar != null) {
                    int index = grand.indexOfChild(parent);
                    ViewGroup.LayoutParams lp = parent.getLayoutParams();
                    grand.removeView(parent);
                    grand.addView(bar, Math.max(0, index), lp);
                }
            } else {
                parent.removeView(chip);
            }
        } catch (Throwable ignored) {
        }
    }

    /** Status bar height, so added pages never slide under it. */
    private static int statusBarHeight(Activity a) {
        try {
            int id = a.getResources().getIdentifier(
                    "status_bar_height", "dimen", "android");
            if (id > 0) {
                return a.getResources().getDimensionPixelSize(id);
            }
        } catch (Throwable ignored) {
        }
        return (int) (24 * a.getResources()
                .getDisplayMetrics().density);
    }

    /** Gear at the top right: mod settings, cart section. */
    private static TextView settingsGear(final Activity a,
                                         float density) {
        TextView gear = new TextView(a);
        gear.setText("\u2699");
        gear.setTextSize(22);
        gear.setTextColor(0xFF222222);
        gear.setGravity(Gravity.CENTER);
        int pad = (int) (16 * density);
        gear.setPadding(pad, (int) (6 * density), pad,
                (int) (6 * density));
        gear.setClickable(true);
        gear.setContentDescription(SheinExtension.t(
                "Ajustes del carrito", "Cart settings"));
        gear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    android.content.Intent intent =
                            new android.content.Intent(
                                    a, SettingsActivity.class);
                    // 04 Cart and checkout, where price
                    // tracking lives.
                    intent.putExtra("initialTab", 4);
                    a.startActivity(intent);
                } catch (Throwable ignored) {
                }
            }
        });
        return gear;
    }

    /** Product list: selected first, then the rest. */
    private static void openHistoryList(final Activity a,
                                        final View decor) {
        if (!(decor instanceof FrameLayout)) return;
        List<CartItem> items = readCartItems(decor, true);
        if (items.isEmpty()) {
            items = lastCartItems;
        } else {
            // A flaky read must not shrink the list the user just
            // saw in the cart: keep last known products too.
            for (CartItem known : lastCartItems) {
                boolean dup = false;
                for (CartItem kept : items) {
                    if (variantCompatible(kept.variant, known.variant)
                            && titleOverlap(kept.title,
                                    known.title) >= 0.6) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) items.add(known);
            }
        }
        recordCartItems(items, false, false);
        removeGlobalButton(decor);
        removeHistoryButtons(decor);
        listReturnPending = false;
        closeProductPage(decor);
        listActivity = new java.lang.ref.WeakReference<>(a);
        listDecor = new java.lang.ref.WeakReference<>(decor);
        float density = a.getResources().getDisplayMetrics().density;
        int pad = (int) (16 * density);

        LinearLayout page = new LinearLayout(a);
        page.setTag(PAGE_TAG);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Color.WHITE);
        page.setClickable(true);
        page.setPadding(0, statusBarHeight(a), 0, 0);

        LinearLayout header = new LinearLayout(a);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(a);
        back.setText("\u2039");
        back.setTextSize(30);
        back.setTextColor(0xFF222222);
        back.setPadding(pad, (int) (6 * density), pad,
                (int) (6 * density));
        back.setClickable(true);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                listReturnPending = false;
                closeProductPage(decor);
            }
        });
        header.addView(back);
        TextView headerTitle = new TextView(a);
        headerTitle.setText(SheinExtension.t("Historial de precios",
                "Price history"));
        headerTitle.setTextSize(17);
        headerTitle.setTextColor(0xFF222222);
        headerTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(headerTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(settingsGear(a, density));
        page.addView(header);
        page.addView(divider(a, density));

        ScrollView scroll = new ScrollView(a);
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        List<CartItem> sorted = new ArrayList<>();
        for (CartItem item : items) {
            if (item.selected) sorted.add(item);
        }
        int selectedCount = sorted.size();
        for (CartItem item : items) {
            if (!item.selected) sorted.add(item);
        }
        if (sorted.isEmpty()) {
            TextView empty = new TextView(a);
            empty.setText(SheinExtension.t(
                    "No se encontraron productos en tu carrito.",
                    "No products were found in your cart."));
            empty.setTextSize(14);
            empty.setTextColor(0xFF888888);
            empty.setPadding(pad, pad, pad, pad);
            body.addView(empty);
        }
        boolean selectedHeader = false;
        boolean restHeader = false;
        for (final CartItem item : sorted) {
            if (item.selected && !selectedHeader) {
                selectedHeader = true;
                body.addView(listSection(a, density, SheinExtension.t(
                        "Seleccionados", "Selected")));
            }
            if (!item.selected && !restHeader) {
                restHeader = true;
                body.addView(listSection(a, density, SheinExtension.t(
                        selectedCount > 0 ? "No seleccionados"
                                : "Productos de tu carrito",
                        selectedCount > 0 ? "Not selected"
                                : "Items in your cart")));
            }
            body.addView(historyListRow(a, decor, density, item));
            body.addView(divider(a, density));
        }

        ((FrameLayout) decor).addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pageOpen = true;
        page.setFocusable(true);
        page.setFocusableInTouchMode(true);
        page.requestFocus();
        page.setOnKeyListener(new View.OnKeyListener() {
            public boolean onKey(View v, int keyCode,
                                 android.view.KeyEvent event) {
                if (keyCode == android.view.KeyEvent.KEYCODE_BACK
                        && event.getAction()
                        == android.view.KeyEvent.ACTION_UP) {
                    listReturnPending = false;
                    closeProductPage(decor);
                    return true;
                }
                return false;
            }
        });
        registerBackCallback(a, decor);
        ErrorLog.log("carrito", "lista historial abierta, productos: "
                + sorted.size() + ", seleccionados: " + selectedCount
                + ", fuente: " + lastCartSource);
    }

    private static TextView listSection(Activity a, float density,
                                        String text) {
        TextView section = new TextView(a);
        section.setText(text);
        section.setTextSize(13);
        section.setTextColor(0xFF888888);
        section.setTypeface(null, android.graphics.Typeface.BOLD);
        int pad = (int) (16 * density);
        section.setPadding(pad, (int) (14 * density), pad,
                (int) (6 * density));
        section.setBackgroundColor(0xFFFAFAFA);
        return section;
    }

    private static View historyListRow(final Activity a,
                                       final View decor,
                                       float density,
                                       final CartItem item) {
        int pad = (int) (16 * density);
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(pad, (int) (12 * density), pad,
                (int) (12 * density));
        row.setClickable(true);

        final ImageView image = new ImageView(a);
        int size = (int) (64 * density);
        image.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundColor(0xFFF5F5F5);
        row.addView(image);
        loadItemImage(image, item.imageUrl);

        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding((int) (12 * density), 0,
                (int) (8 * density), 0);
        TextView title = new TextView(a);
        title.setText(item.title);
        title.setTextSize(14);
        title.setTextColor(0xFF222222);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(title);
        if (item.variant != null && !item.variant.isEmpty()) {
            TextView variant = new TextView(a);
            variant.setText(item.variant);
            variant.setTextSize(12);
            variant.setTextColor(0xFF888888);
            variant.setMaxLines(1);
            variant.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(variant);
        }
        TextView price = new TextView(a);
        price.setText(money(item.price));
        price.setTextSize(15);
        price.setTextColor(0xFFFA6338);
        price.setTypeface(null, android.graphics.Typeface.BOLD);
        price.setPadding(0, (int) (4 * density), 0, 0);
        texts.addView(price);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = new TextView(a);
        arrow.setText("\u203a");
        arrow.setTextSize(24);
        arrow.setTextColor(0xFFBBBBBB);
        row.addView(arrow);

        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                listReturnPending = true;
                openProductPage(a, decor, item);
            }
        });
        return row;
    }

    private static final java.util.Map<String,
            android.graphics.Bitmap> imageCache =
            new java.util.LinkedHashMap<>();

    private static void loadItemImage(final ImageView image,
                                      final String url) {
        if (url == null || !url.startsWith("http")) return;
        synchronized (imageCache) {
            android.graphics.Bitmap cached = imageCache.get(url);
            if (cached != null) {
                image.setImageBitmap(cached);
                return;
            }
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    java.net.HttpURLConnection conn =
                            (java.net.HttpURLConnection)
                                    new java.net.URL(url).openConnection();
                    conn.setConnectTimeout(6000);
                    conn.setReadTimeout(6000);
                    java.io.InputStream in = conn.getInputStream();
                    final android.graphics.Bitmap bitmap =
                            android.graphics.BitmapFactory.decodeStream(in);
                    in.close();
                    if (bitmap == null) return;
                    synchronized (imageCache) {
                        if (imageCache.size() > 40) imageCache.clear();
                        imageCache.put(url, bitmap);
                    }
                    image.post(new Runnable() {
                        public void run() {
                            image.setImageBitmap(bitmap);
                        }
                    });
                } catch (Throwable ignored) {
                }
            }
        }).start();
    }

    /** Each product gets its own page, styled like SHEIN itself. */
    private static void openProductPage(final Activity a,
                                        final View decor,
                                        final CartItem item) {
        if (!(decor instanceof FrameLayout)) return;
        boolean returnToList = listReturnPending;
        listReturnPending = false;
        removeHistoryButtons(decor);
        removeGlobalButton(decor);
        closeProductPage(decor);
        listReturnPending = returnToList;
        Map<String, Product> history = loadHistory();
        Product pr = findHistoryProduct(history, item);
        if (pr == null) {
            pr = new Product();
            pr.id = productId(item);
            pr.title = item.key();
            Point pt = new Point();
            pt.ts = System.currentTimeMillis();
            pt.price = item.price;
            pr.points.add(pt);
            history.put(pr.id, pr);
            saveHistory(history);
        }
        float density = a.getResources().getDisplayMetrics().density;
        int pad = (int) (16 * density);

        LinearLayout page = new LinearLayout(a);
        page.setTag(PAGE_TAG);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Color.WHITE);
        page.setClickable(true);
        page.setPadding(0, statusBarHeight(a), 0, 0);

        LinearLayout header = new LinearLayout(a);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(a);
        back.setText("\u2039");
        back.setTextSize(30);
        back.setTextColor(0xFF222222);
        back.setPadding(pad, (int) (6 * density), pad, (int) (6 * density));
        back.setClickable(true);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                closeProductPage(decor);
            }
        });
        header.addView(back);
        TextView headerTitle = new TextView(a);
        headerTitle.setText(SheinExtension.t("Historial de precios",
                "Price history"));
        headerTitle.setTextSize(17);
        headerTitle.setTextColor(0xFF222222);
        headerTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(headerTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(settingsGear(a, density));
        page.addView(header);
        page.addView(divider(a, density));

        ScrollView scroll = new ScrollView(a);
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(pad, pad, pad, pad);
        scroll.addView(body);
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView title = new TextView(a);
        title.setText(item.title);
        title.setTextSize(15);
        title.setTextColor(0xFF222222);
        body.addView(title);
        TextView variant = new TextView(a);
        variant.setText(item.variant);
        variant.setTextSize(13);
        variant.setTextColor(0xFF888888);
        body.addView(variant);

        double first = pr.points.get(0).price;
        double last = pr.points.get(pr.points.size() - 1).price;
        double min = first;
        double max = first;
        for (Point pt : pr.points) {
            min = Math.min(min, pt.price);
            max = Math.max(max, pt.price);
        }
        double change = last - first;
        double pct = first > 0 ? change * 100.0 / first : 0;
        SimpleDateFormat fmt = new SimpleDateFormat("dd MMM yyyy",
                Locale.getDefault());

        TextView price = new TextView(a);
        price.setText(money(last));
        price.setTextSize(26);
        price.setTextColor(0xFFFA6338);
        price.setTypeface(null, android.graphics.Typeface.BOLD);
        price.setPadding(0, (int) (10 * density), 0, 0);
        body.addView(price);

        ChartView chart = new ChartView(a, pr.points);
        body.addView(chart, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (190 * density)));

        body.addView(statRow(a, density,
                SheinExtension.t("Precio inicial", "Starting price"),
                money(first)));
        body.addView(statRow(a, density,
                SheinExtension.t("Precio actual", "Current price"),
                money(last)));
        body.addView(statRow(a, density,
                SheinExtension.t("M\u00ednimo", "Lowest"), money(min)));
        body.addView(statRow(a, density,
                SheinExtension.t("M\u00e1ximo", "Highest"), money(max)));
        body.addView(statRow(a, density,
                SheinExtension.t("Cambio", "Change"),
                (change >= 0 ? "+" : "") + money(change) + " ("
                        + String.format(Locale.US, "%+.1f%%", pct) + ")"));
        body.addView(statRow(a, density,
                SheinExtension.t("Registros", "Records"),
                String.valueOf(pr.points.size())));
        body.addView(statRow(a, density,
                SheinExtension.t("Desde", "Since"),
                fmt.format(new Date(pr.points.get(0).ts))));
        body.addView(statRow(a, density,
                SheinExtension.t("\u00daltimo registro", "Last record"),
                fmt.format(new Date(pr.points.get(pr.points.size() - 1).ts))));
        if (pr.points.size() == 1) {
            TextView one = new TextView(a);
            one.setText(SheinExtension.t(
                    "Un solo registro por ahora. La gr\u00e1fica crecer\u00e1 "
                            + "cuando el precio cambie o vuelvas otro d\u00eda.",
                    "Only one record so far. The chart will grow when the "
                            + "price changes or you come back another day."));
            one.setTextSize(13);
            one.setTextColor(0xFF888888);
            one.setPadding(0, pad, 0, 0);
            body.addView(one);
        }
        TextView note = new TextView(a);
        note.setText(SheinExtension.t(
                "Solo en tu tel\u00e9fono. Empieza a registrar desde que "
                        + "instalas esta versi\u00f3n, cada vez que ves tu carrito.",
                "Only on your phone. Recording starts when you install "
                        + "this version, each time you view your cart."));
        note.setTextSize(12);
        note.setTextColor(0xFFAAAAAA);
        note.setPadding(0, pad, 0, pad);
        body.addView(note);

        TextView delete = new TextView(a);
        delete.setText(SheinExtension.t(
                "Borrar historial de este producto",
                "Delete this product's history"));
        delete.setTextSize(15);
        delete.setTextColor(Color.WHITE);
        delete.setGravity(Gravity.CENTER);
        delete.setPadding(0, (int) (14 * density), 0, (int) (14 * density));
        delete.setBackgroundColor(0xFF222222);
        delete.setClickable(true);
        final String deleteId = pr.id;
        delete.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Map<String, Product> h = loadHistory();
                h.remove(deleteId);
                h.remove(productId(item));
                saveHistory(h);
                ErrorLog.log("carrito",
                        "historial de un producto borrado");
                closeProductPage(decor);
            }
        });
        body.addView(delete, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        ((FrameLayout) decor).addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pageOpen = true;
        // Back must close this page and return to the cart. The page
        // is an overlay on SHEIN's activity, so without this the
        // system back gesture reached SHEIN itself, which read it
        // as "press again to exit" and then left the app.
        page.setFocusable(true);
        page.setFocusableInTouchMode(true);
        page.requestFocus();
        page.setOnKeyListener(new View.OnKeyListener() {
            public boolean onKey(View v, int keyCode,
                                 android.view.KeyEvent event) {
                if (keyCode == android.view.KeyEvent.KEYCODE_BACK
                        && event.getAction()
                        == android.view.KeyEvent.ACTION_UP) {
                    closeProductPage(decor);
                    return true;
                }
                return false;
            }
        });
        registerBackCallback(a, decor);
    }

    private static View divider(Activity a, float density) {
        View d = new View(a);
        d.setBackgroundColor(0xFFEEEEEE);
        d.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, (int) density)));
        return d;
    }

    private static View statRow(Activity a, float density,
                                String label, String value) {
        LinearLayout wrap = new LinearLayout(a);
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, (int) (12 * density), 0, (int) (12 * density));
        TextView l = new TextView(a);
        l.setText(label);
        l.setTextSize(14);
        l.setTextColor(0xFF888888);
        row.addView(l, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = new TextView(a);
        v.setText(value);
        v.setTextSize(14);
        v.setTextColor(0xFF222222);
        row.addView(v);
        wrap.addView(row);
        wrap.addView(divider(a, density));
        return wrap;
    }

    /** Predictive-back gesture (API 33+) bypasses key events, so
     *  register an overlay-priority callback by reflection; it is
     *  unregistered as soon as the page closes. */
    private static void registerBackCallback(final Activity a,
                                             final View decor) {
        unregisterBackCallback();
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            Class<?> callbackClass =
                    Class.forName("android.window.OnBackInvokedCallback");
            Object callback = java.lang.reflect.Proxy.newProxyInstance(
                    CartCheckout.class.getClassLoader(),
                    new Class<?>[]{callbackClass},
                    new java.lang.reflect.InvocationHandler() {
                        public Object invoke(Object proxy,
                                             java.lang.reflect.Method method,
                                             Object[] args) {
                            if ("onBackInvoked".equals(method.getName())) {
                                decor.post(new Runnable() {
                                    public void run() {
                                        closeProductPage(decor);
                                    }
                                });
                            }
                            return null;
                        }
                    });
            Object dispatcher = a.getClass()
                    .getMethod("getOnBackInvokedDispatcher").invoke(a);
            dispatcher.getClass().getMethod(
                    "registerOnBackInvokedCallback", int.class,
                    callbackClass).invoke(dispatcher, 1000000, callback);
            backCallback = callback;
            backDispatcher = dispatcher;
        } catch (Throwable ignored) {
            backCallback = null;
            backDispatcher = null;
        }
    }

    private static void unregisterBackCallback() {
        if (backCallback == null || backDispatcher == null) return;
        try {
            Class<?> callbackClass =
                    Class.forName("android.window.OnBackInvokedCallback");
            backDispatcher.getClass().getMethod(
                    "unregisterOnBackInvokedCallback", callbackClass)
                    .invoke(backDispatcher, backCallback);
        } catch (Throwable ignored) {
        }
        backCallback = null;
        backDispatcher = null;
    }

    private static void closeProductPage(View decor) {
        pageOpen = false;
        unregisterBackCallback();
        if (!(decor instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) decor;
        for (int i = g.getChildCount() - 1; i >= 0; i--) {
            View c = g.getChildAt(i);
            Object tag = c.getTag();
            if (tag instanceof Integer && (Integer) tag == PAGE_TAG) {
                g.removeView(c);
            }
        }
        if (listReturnPending) {
            listReturnPending = false;
            Activity a = listActivity == null ? null : listActivity.get();
            View d = listDecor == null ? null : listDecor.get();
            if (a != null && d == decor) openHistoryList(a, decor);
        }
    }

    private static String money(double v) {
        return String.format(Locale.US, "$%.2f", v);
    }

    private static final class ChartView extends View {
        private final List<Point> points;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);

        ChartView(Activity a, List<Point> points) {
            super(a);
            this.points = points;
            float density = a.getResources().getDisplayMetrics().density;
            line.setColor(0xFFFA6338);
            line.setStrokeWidth(2.5f * density);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setStrokeCap(Paint.Cap.ROUND);
            fill.setColor(0x1FFA6338);
            fill.setStyle(Paint.Style.FILL);
            dot.setColor(0xFFFA6338);
            dot.setStyle(Paint.Style.FILL);
            grid.setColor(0xFFEEEEEE);
            grid.setStrokeWidth(Math.max(1f, density));
            label.setColor(0xFFAAAAAA);
            label.setTextSize(11f * density);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (points.isEmpty()) return;
            float density = getResources().getDisplayMetrics().density;
            float left = 56 * density;
            float right = getWidth() - 10 * density;
            float top = 14 * density;
            float bottom = getHeight() - 26 * density;
            double min = Double.MAX_VALUE;
            double max = -Double.MAX_VALUE;
            long t0 = points.get(0).ts;
            long t1 = points.get(points.size() - 1).ts;
            for (Point pt : points) {
                min = Math.min(min, pt.price);
                max = Math.max(max, pt.price);
            }
            double lo = min;
            double hi = max;
            if (hi - lo < 0.01) {
                hi += 0.5;
                lo -= 0.5;
            }
            // Gridlines with price labels, SHEIN-grey.
            label.setTextAlign(Paint.Align.RIGHT);
            for (int i = 0; i <= 2; i++) {
                float y = top + (bottom - top) * i / 2f;
                canvas.drawLine(left, y, right, y, grid);
                double v = hi - (hi - lo) * i / 2.0;
                canvas.drawText(money(v), left - 6 * density,
                        y + 4 * density, label);
            }
            Path path = new Path();
            Path area = new Path();
            for (int i = 0; i < points.size(); i++) {
                Point pt = points.get(i);
                float x = points.size() == 1 ? (left + right) / 2f
                        : left + (right - left)
                        * (t1 == t0 ? (float) i / (points.size() - 1)
                        : (float) (pt.ts - t0) / (float) (t1 - t0));
                float y = top + (bottom - top)
                        * (1f - (float) ((pt.price - lo) / (hi - lo)));
                if (i == 0) {
                    path.moveTo(x, y);
                    area.moveTo(x, bottom);
                    area.lineTo(x, y);
                } else {
                    path.lineTo(x, y);
                    area.lineTo(x, y);
                }
                if (i == points.size() - 1) area.lineTo(x, bottom);
                canvas.drawCircle(x, y, 3.5f * density, dot);
            }
            if (points.size() > 1) {
                area.close();
                canvas.drawPath(area, fill);
                canvas.drawPath(path, line);
                for (int i = 0; i < points.size(); i++) {
                    Point pt = points.get(i);
                    float x = left + (right - left)
                            * (t1 == t0 ? (float) i / (points.size() - 1)
                            : (float) (pt.ts - t0) / (float) (t1 - t0));
                    float y = top + (bottom - top)
                            * (1f - (float) ((pt.price - lo) / (hi - lo)));
                    canvas.drawCircle(x, y, 3.5f * density, dot);
                }
            }
            SimpleDateFormat fmt = new SimpleDateFormat("dd MMM",
                    Locale.getDefault());
            label.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(fmt.format(new Date(t0)), left,
                    getHeight() - 8 * density, label);
            if (t1 != t0) {
                label.setTextAlign(Paint.Align.RIGHT);
                canvas.drawText(fmt.format(new Date(t1)), right,
                        getHeight() - 8 * density, label);
            }
        }
    }
}
