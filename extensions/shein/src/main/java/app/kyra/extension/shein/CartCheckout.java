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
    private static final String BUTTON_PREFIX = "kyraHist:";
    private static final String HISTORY_KEY = "cartPriceHistoryData";
    private static final Pattern MONEY = Pattern.compile(
            "\\$\\s?(?:MXN\\s?)?([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]{1,2})?|[0-9]+(?:\\.[0-9]{1,2})?)",
            Pattern.CASE_INSENSITIVE);

    private static boolean insuranceDoneThisCheckout;
    private static boolean insuranceSeenThisCheckout;
    private static int checkoutMissingScans;
    private static long lastRetentionClickAt;
    private static boolean pageOpen;
    private static boolean historyCleaned;
    private static String lastCartDiag = "";
    private static long lastCartDiagAt;
    private static volatile boolean priceRunActive;
    private static volatile boolean priceRunDone;
    private static long priceRunStartedAt;
    private static long priceRunLastTapAt;
    private static int priceRunTaps;

    static void beginPriceTrackRun() {
        priceRunActive = true;
        priceRunDone = false;
        priceRunStartedAt = System.currentTimeMillis();
        priceRunLastTapAt = 0;
        priceRunTaps = 0;
    }

    static boolean priceTrackRunDone() {
        return priceRunDone;
    }

    private CartCheckout() {
    }

    static void handle(Activity a, View decor, String decorText) {
        try {
            if (priceRunActive) {
                handlePriceTrackRun(a, decor, decorText);
            }
            if (SheinExtension.featureOn(
                    SheinExtension.FEATURE_CHECKOUT_EXIT, "checkoutExitNoPopup")) {
                handleRetentionPopup(decor, decorText);
            }
            boolean checkout = isCheckout(decorText);
            if (checkout) {
                checkoutMissingScans = 0;
                if (SheinExtension.featureOn(
                        SheinExtension.FEATURE_SHIPPING_INSURANCE_OFF,
                        "shippingInsuranceOff")) {
                    handleShippingInsurance(a, decor);
                }
            } else if (++checkoutMissingScans >= 4) {
                insuranceDoneThisCheckout = false;
                insuranceSeenThisCheckout = false;
            }
            boolean historyOn = SheinExtension.featureOn(
                    SheinExtension.FEATURE_CART_PRICE_HISTORY, "cartPriceHistory");
            if (pageOpen) {
                // The product page covers the cart; leave it alone
                // until its back button or delete closes it.
                if (decor.findViewWithTag(PAGE_TAG) == null) pageOpen = false;
            } else if (historyOn && isCart(decorText) && !checkout) {
                java.util.List<CartItem> items = scanCartItems(decor);
                recordCartItems(items, false, false);
                int buttons = ensureHistoryButtons(a, decor, items);
                String diag = "filas producto: " + items.size()
                        + ", botones historial: " + buttons
                        + (items.isEmpty()
                        ? ", motivo: ninguna fila con titulo y precio"
                        : buttons < items.size()
                        ? ", motivo: faltan " + (items.size() - buttons)
                        + " botones por inyectar en su fila" : "");
                long now = System.currentTimeMillis();
                if (!diag.equals(lastCartDiag)
                        || now - lastCartDiagAt > 60000) {
                    lastCartDiag = diag;
                    lastCartDiagAt = now;
                    ErrorLog.log("carrito", diag);
                }
            } else {
                removeHistoryButtons(decor);
                removeHistoryPanel(decor);
            }
        } catch (Throwable t) {
            ErrorLog.log("carrito", "fallo: " + t.getClass().getSimpleName());
        }
    }

    // ---------- 1) leave checkout without retention popup ----------

    private static boolean isCheckout(String t) {
        return (t.contains("forma de pago") || t.contains("payment method")
                || t.contains("realizar el pedido") || t.contains("place order"))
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

    private static void handleShippingInsurance(Activity a, final View decor) {
        if (insuranceDoneThisCheckout) return;
        View row = findInsuranceRow(decor);
        if (row == null) return;
        insuranceSeenThisCheckout = true;
        View toggle = findRowToggle(row);
        if (toggle == null) {
            ErrorLog.log("checkout",
                    "responsabilidad de envio vista sin interruptor usable");
            insuranceDoneThisCheckout = true;
            return;
        }
        Boolean checked = checkedState(toggle, row);
        if (checked != null && !checked) {
            // Already off (or the user turned it off): respect it.
            insuranceDoneThisCheckout = true;
            return;
        }
        // Checked, or state not exposed but the row is the paid
        // add-on SHEIN pre-selects: uncheck once for this checkout.
        // If the user turns it back on, done-flag keeps us out.
        final double totalBefore = totalAmount(decor);
        try {
            if (!toggle.performClick()) {
                insuranceDoneThisCheckout = true;
                return;
            }
        } catch (Throwable ignored) {
            insuranceDoneThisCheckout = true;
            return;
        }
        insuranceDoneThisCheckout = true;
        ErrorLog.log("checkout",
                "responsabilidad de envio desactivada por defecto");
        decor.postDelayed(new Runnable() {
            public void run() {
                try {
                    double after = totalAmount(decor);
                    if (totalBefore > 0 && after > 0 && after < totalBefore) {
                        ErrorLog.log("checkout",
                                "total bajo tras desactivar la responsabilidad");
                    } else {
                        ErrorLog.log("checkout",
                                "responsabilidad desactivada, total no verificado");
                    }
                } catch (Throwable ignored) {
                }
            }
        }, 1400);
    }

    private static View findInsuranceRow(View decor) {
        List<View> all = new ArrayList<>();
        SheinExtension.collectViews(decor, all, 0);
        View best = null;
        for (View x : all) {
            if (!x.isShown() || !(x instanceof TextView)) continue;
            String own = SheinExtension.norm(
                    String.valueOf(((TextView) x).getText()));
            if (!own.contains("responsabilidad de envio")
                    && !own.contains("shipping guarantee")
                    && !own.contains("shipping protection")
                    && !own.contains("proteccion de envio")) continue;
            View cur = x;
            for (int i = 0; i < 6 && cur != null; i++) {
                if (cur.getWidth() >= decor.getWidth() * 0.7f
                        && cur.getHeight() > 0
                        && cur.getHeight() <= decor.getHeight() * 0.25f) {
                    best = cur;
                    break;
                }
                cur = cur.getParent() instanceof View
                        ? (View) cur.getParent() : null;
            }
            if (best != null) return best;
        }
        return null;
    }

    private static View findRowToggle(View row) {
        List<View> all = new ArrayList<>();
        SheinExtension.collectViews(row, all, 0);
        int[] rowLoc = new int[2];
        row.getLocationOnScreen(rowLoc);
        View best = null;
        int bestX = -1;
        for (View x : all) {
            if (x == row || !x.isShown() || !x.isEnabled()) continue;
            if (!x.isClickable() && !(x instanceof Checkable)) continue;
            int[] loc = new int[2];
            x.getLocationOnScreen(loc);
            int cx = loc[0] + x.getWidth() / 2;
            // The check circle sits at the right edge; the label
            // itself opens the explanation, so never tap the left.
            if (cx < rowLoc[0] + row.getWidth() * 0.72f) continue;
            if (x.getWidth() > row.getWidth() * 0.45f) continue;
            if (cx > bestX) {
                bestX = cx;
                best = x;
            }
        }
        if (best != null) return best;
        return row.isClickable() ? row : null;
    }

    private static Boolean checkedState(View toggle, View row) {
        if (toggle instanceof Checkable) {
            return ((Checkable) toggle).isChecked();
        }
        List<View> all = new ArrayList<>();
        SheinExtension.collectViews(row, all, 0);
        for (View x : all) {
            if (x instanceof Checkable) return ((Checkable) x).isChecked();
        }
        String cd = SheinExtension.norm(
                String.valueOf(toggle.getContentDescription()));
        if (cd.contains("seleccionado") || cd.contains("selected")
                || cd.contains("checked") || cd.contains("activado")) {
            if (cd.contains("no seleccionado") || cd.contains("not selected")
                    || cd.contains("unchecked") || cd.contains("desactivado")) {
                return false;
            }
            return true;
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
     * One scheduled run: tap the cart tab, record every real
     * product price, notify per the user's mode, go back. Never
     * taps buy/checkout controls.
     */
    private static void handlePriceTrackRun(Activity a, View decor,
                                            String decorText) {
        long now = System.currentTimeMillis();
        if (now - priceRunStartedAt > 75000) {
            priceRunActive = false;
            priceRunDone = true;
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "no se llego al carrito, sesion terminada");
            return;
        }
        if (a instanceof PriceTrackActivity
                || a instanceof SettingsActivity) return;
        if (isCart(decorText) && !isCheckout(decorText)) {
            java.util.List<CartItem> items = scanCartItems(decor);
            if (!items.isEmpty()) {
                recordCartItems(items, true, true);
                ErrorLog.log("carrito", "rastreo en segundo plano: "
                        + "precios revisados, productos: " + items.size());
                priceRunActive = false;
                priceRunDone = true;
                try {
                    a.moveTaskToBack(true);
                } catch (Throwable ignored) {
                }
                return;
            }
        }
        // Not on the cart yet: tap the bottom-nav cart tab.
        if (now - priceRunStartedAt < 2500) return;
        if (now - priceRunLastTapAt < 5000 || priceRunTaps >= 3) return;
        List<View> all = new ArrayList<>();
        SheinExtension.collectViews(decor, all, 0);
        for (View x : all) {
            if (!x.isShown() || !(x instanceof TextView)) continue;
            String own = SheinExtension.norm(
                    String.valueOf(((TextView) x).getText()));
            if (!own.equals("cesta") && !own.equals("carrito")
                    && !own.equals("cart") && !own.equals("bag")) continue;
            int[] loc = new int[2];
            x.getLocationOnScreen(loc);
            if (loc[1] < decor.getHeight() * 0.82f) continue;
            View target = x;
            for (int i = 0; i < 4 && target != null
                    && !target.isClickable(); i++) {
                target = target.getParent() instanceof View
                        ? (View) target.getParent() : null;
            }
            if (target != null && target.performClick()) {
                priceRunLastTapAt = now;
                priceRunTaps++;
                ErrorLog.log("carrito", "rastreo en segundo plano: "
                        + "abriendo la Cesta");
                return;
            }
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
            if (!isStoredProductTitle(f[1])) {
                historyCleaned = true;
                continue;
            }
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
        if (historyCleaned) {
            historyCleaned = false;
            saveHistory(out);
            ErrorLog.log("carrito",
                    "historial antiguo limpiado, productos: " + out.size());
        }
        return out;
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

    private static void saveHistory(Map<String, Product> map) {
        SharedPreferences p = SheinExtension.prefs();
        if (p == null) return;
        StringBuilder sb = new StringBuilder();
        int products = 0;
        for (Product pr : map.values()) {
            if (++products > 60) break;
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
            String id = Integer.toHexString(
                    SheinExtension.norm(item.key()).hashCode());
            Product pr = history.get(id);
            if (pr == null) {
                pr = new Product();
                pr.id = id;
                pr.title = item.key();
                history.put(id, pr);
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
        String title;
        String variant;
        double price;
        int titleCount;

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
        if (t.length() < 3 || t.length() > 90) return false;
        String n = SheinExtension.norm(t);
        if (isPromoText(n) || MONEY.matcher(t).find()) return false;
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
     * Strict product rows only: one row holding a product image, a
     * real title, a variant and the main price together. Promo
     * labels, banners and totals never become products.
     */
    private static List<CartItem> scanCartItems(View decor) {
        List<CartItem> candidates = new ArrayList<>();
        List<View> all = new ArrayList<>();
        SheinExtension.collectViews(decor, all, 0);
        float density = decor.getResources().getDisplayMetrics().density;
        for (View row : all) {
            if (!row.isShown() || !(row instanceof ViewGroup)) continue;
            if (row.getWidth() < decor.getWidth() * 0.72f) continue;
            int h = row.getHeight();
            if (h < 80 * density || h > 340 * density) continue;
            Object tag = row.getTag();
            if (tag instanceof Integer && (Integer) tag == PANEL_TAG) continue;
            List<View> inner = new ArrayList<>();
            SheinExtension.collectViews(row, inner, 0);
            boolean image = false;
            boolean soldOut = false;
            String title = null;
            String variant = null;
            double price = 0;
            float priceSize = -1;
            java.util.Set<String> titles = new java.util.HashSet<>();
            for (View x : inner) {
                if (!x.isShown()) continue;
                String cls = x.getClass().getName();
                if ((x instanceof ImageView || cls.contains("ImageView")
                        || cls.contains("Fresco") || cls.contains("Drawee")
                        || cls.contains("GoodsCover"))
                        && x.getWidth() >= 40 * density
                        && x.getHeight() >= 40 * density) {
                    image = true;
                    continue;
                }
                if (!(x instanceof TextView)) continue;
                TextView tv = (TextView) x;
                String raw = String.valueOf(tv.getText()).trim();
                if (raw.isEmpty()) continue;
                String normRaw = SheinExtension.norm(raw);
                if (normRaw.equals("agotado") || normRaw.equals("sold out")
                        || normRaw.contains("algo parecido")
                        || normRaw.contains("similar item")
                        || normRaw.contains("articulos agotados")
                        || normRaw.contains("invalid items")) {
                    soldOut = true;
                    continue;
                }
                Matcher m = MONEY.matcher(raw);
                if (m.find()) {
                    boolean struck = (tv.getPaintFlags()
                            & android.graphics.Paint.STRIKE_THRU_TEXT_FLAG) != 0;
                    if (struck) continue;
                    double v = parseMoney(m.group(1));
                    float size = tv.getTextSize();
                    // Main price is the big orange one; the crossed
                    // out comparison price is smaller and struck.
                    if (v > 0 && size > priceSize) {
                        price = v;
                        priceSize = size;
                    }
                    continue;
                }
                if (raw.matches("[0-9]{1,3}(,[0-9]{3})*(\\.[0-9]{1,2})?")
                        && tv.getTextSize() >= 16 * density
                        && isOrangePrice(tv.getCurrentTextColor())) {
                    double v = parseMoney(raw);
                    float size = tv.getTextSize();
                    if (v > 0 && size > priceSize) {
                        price = v;
                        priceSize = size;
                    }
                    continue;
                }
                if (isVariantText(raw)) {
                    if (variant == null) variant = raw;
                    continue;
                }
                if (isRealTitle(raw)) {
                    titles.add(SheinExtension.norm(raw));
                    if (title == null || raw.length() > title.length()) {
                        title = raw;
                    }
                }
            }
            if (soldOut || title == null || price <= 0
                    || (!image && variant == null)) {
                continue;
            }
            CartItem item = new CartItem();
            item.row = row;
            item.title = title;
            item.variant = variant == null ? "" : variant;
            item.price = price;
            item.titleCount = titles.size();
            candidates.add(item);
        }
        // The full product row wins (largest container that still
        // holds a single product title), so the History link can be
        // anchored inside the real row. Ancestors holding several
        // products are sections, never a single item.
        java.util.Collections.sort(candidates,
                new java.util.Comparator<CartItem>() {
                    public int compare(CartItem a, CartItem b) {
                        long aa = (long) a.row.getWidth() * a.row.getHeight();
                        long bb = (long) b.row.getWidth() * b.row.getHeight();
                        return Long.compare(bb, aa);
                    }
                });
        List<CartItem> out = new ArrayList<>();
        for (CartItem c : candidates) {
            if (c.titleCount > 1) continue;
            boolean dup = false;
            for (CartItem kept : out) {
                if (SheinExtension.norm(kept.key())
                        .equals(SheinExtension.norm(c.key()))
                        || isAncestor(c.row, kept.row)
                        || isAncestor(kept.row, c.row)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) out.add(c);
        }
        return out;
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

    /**
     * One small "Historial >" link per product row, bottom right
     * under the quantity selector, in SHEIN's own link style. No
     * bottom bar covering the cart.
     */
    private static int ensureHistoryButtons(final Activity a,
                                             final View decor,
                                             List<CartItem> items) {
        removeHistoryPanel(decor);
        List<View> all = new ArrayList<>();
        SheinExtension.collectViews(decor, all, 0);
        List<View> existing = new ArrayList<>();
        for (View x : all) {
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
            if (button == null) {
                for (View x : existing) {
                    Object tag = x.getTag();
                    if (!used.contains(x)
                            && (BUTTON_PREFIX + id).equals(tag)) {
                        button = (TextView) x;
                        break;
                    }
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
                if (!injectButton(button, item.row, decor, density)) {
                    continue;
                }
            }
            button.setTag(BUTTON_PREFIX + id);
            button.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    openProductPage(a, decor, item);
                }
            });
            // Anchor inside the row itself so it scrolls with the
            // list with zero lag; an old decor overlay is moved in.
            if (button.getParent() != item.row) {
                if (button.getParent() instanceof ViewGroup) {
                    ((ViewGroup) button.getParent()).removeView(button);
                }
                if (!injectButton(button, item.row, decor, density)) {
                    continue;
                }
            }
            positionInRow(button, item.row, density);
            button.setVisibility(View.VISIBLE);
            button.bringToFront();
            used.add(button);
        }
        for (View x : existing) {
            if (!used.contains(x) && x.getParent() instanceof ViewGroup) {
                ((ViewGroup) x.getParent()).removeView(x);
            }
        }
        return used.size();
    }

    /**
     * Clava el enlace dentro de la propia fila (hijo real del
     * holder), abajo a la derecha bajo la cantidad. Al ser hijo de
     * la fila se desplaza con la lista sin retraso, a diferencia
     * del overlay sobre la ventana que perseguia la fila.
     */
    private static boolean injectButton(final TextView button,
                                        final View row,
                                        View decor,
                                        final float density) {
        if (!(row instanceof ViewGroup)) return false;
        try {
            ViewGroup parent = (ViewGroup) row;
            parent.setClipChildren(false);
            parent.setClipToPadding(false);
            ViewGroup.LayoutParams lp;
            if (parent instanceof FrameLayout) {
                FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                flp.gravity = Gravity.BOTTOM | Gravity.END;
                flp.rightMargin = (int) (12 * density);
                flp.bottomMargin = (int) (6 * density);
                lp = flp;
            } else if (parent instanceof RelativeLayout) {
                RelativeLayout.LayoutParams rlp =
                        new RelativeLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
                rlp.addRule(RelativeLayout.ALIGN_PARENT_END);
                rlp.rightMargin = (int) (12 * density);
                rlp.bottomMargin = (int) (6 * density);
                lp = rlp;
            } else if (parent instanceof LinearLayout) {
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                llp.gravity = Gravity.END;
                llp.rightMargin = (int) (12 * density);
                llp.bottomMargin = (int) (6 * density);
                lp = llp;
            } else {
                // ConstraintLayout and friends: generic params plus
                // explicit in-row positioning on every layout pass.
                lp = new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            parent.addView(button, lp);
            button.bringToFront();
            row.addOnLayoutChangeListener(
                    new View.OnLayoutChangeListener() {
                        public void onLayoutChange(View v, int l, int t,
                                                   int r, int b,
                                                   int ol, int ot,
                                                   int orr, int ob) {
                            positionInRow(button, row, density);
                        }
                    });
            button.post(new Runnable() {
                public void run() {
                    positionInRow(button, row, density);
                }
            });
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void positionInRow(View button, View row,
                                      float density) {
        if (button.getParent() != row) return;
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
        }
        if (row.getWidth() == 0 || row.getHeight() == 0) return;
        float x = row.getWidth() - bw - 12 * density;
        float y = row.getHeight() - bh - 6 * density;
        // Only translate when the layout did not already place the
        // link bottom-right (Frame/Relative gravity): translation
        // is relative to the laid-out position.
        if (Math.abs(button.getX() - x) > 2
                || Math.abs(button.getY() - y) > 2) {
            button.setX(x);
            button.setY(y);
        }
    }

    private static void removeHistoryButtons(View decor) {
        List<View> all = new ArrayList<>();
        SheinExtension.collectViews(decor, all, 0);
        for (View x : all) {
            Object tag = x.getTag();
            if (tag instanceof String
                    && ((String) tag).startsWith(BUTTON_PREFIX)
                    && x.getParent() instanceof ViewGroup) {
                ((ViewGroup) x.getParent()).removeView(x);
            }
        }
    }

    /** Each product gets its own page, styled like SHEIN itself. */
    private static void openProductPage(final Activity a,
                                        final View decor,
                                        final CartItem item) {
        if (!(decor instanceof FrameLayout)) return;
        closeProductPage(decor);
        final String id = productId(item);
        Map<String, Product> history = loadHistory();
        Product pr = history.get(id);
        if (pr == null) {
            pr = new Product();
            pr.id = id;
            pr.title = item.key();
            Point pt = new Point();
            pt.ts = System.currentTimeMillis();
            pt.price = item.price;
            pr.points.add(pt);
            history.put(id, pr);
            saveHistory(history);
        }
        float density = a.getResources().getDisplayMetrics().density;
        int pad = (int) (16 * density);

        LinearLayout page = new LinearLayout(a);
        page.setTag(PAGE_TAG);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Color.WHITE);
        page.setClickable(true);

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
        header.addView(headerTitle);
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
        delete.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Map<String, Product> h = loadHistory();
                h.remove(id);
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

    private static void closeProductPage(View decor) {
        pageOpen = false;
        if (!(decor instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) decor;
        for (int i = g.getChildCount() - 1; i >= 0; i--) {
            View c = g.getChildAt(i);
            Object tag = c.getTag();
            if (tag instanceof Integer && (Integer) tag == PAGE_TAG) {
                g.removeView(c);
            }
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
