package app.kyra.extension.shein;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.Checkable;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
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
    private static final String HISTORY_KEY = "cartPriceHistoryData";
    private static final Pattern MONEY = Pattern.compile(
            "\\$\\s?(?:MXN\\s?)?([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]{1,2})?|[0-9]+(?:\\.[0-9]{1,2})?)",
            Pattern.CASE_INSENSITIVE);

    private static boolean insuranceDoneThisCheckout;
    private static boolean insuranceSeenThisCheckout;
    private static int checkoutMissingScans;
    private static long lastRetentionClickAt;
    private static boolean panelExpanded;
    private static String panelSignature = "";

    private CartCheckout() {
    }

    static void handle(Activity a, View decor, String decorText) {
        try {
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
            if (historyOn && isCart(decorText) && !checkout) {
                recordCartPrices(decor);
                showHistoryPanel(a, decor);
            } else {
                removeHistoryPanel(decor);
                panelSignature = "";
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

    private static boolean isCart(String t) {
        boolean cart = t.contains("cesta") || t.contains("carrito")
                || t.contains("shopping bag") || t.contains("my cart");
        boolean action = t.contains("pagar") || t.contains("checkout")
                || t.contains("total") || t.contains("comprar");
        return cart && action;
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
        return out;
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

    private static void recordCartPrices(View decor) {
        Map<String, Double> seen = scanCartProducts(decor);
        if (seen.isEmpty()) return;
        Map<String, Product> history = loadHistory();
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (Map.Entry<String, Double> e : seen.entrySet()) {
            String title = e.getKey();
            double price = e.getValue();
            if (price <= 0) continue;
            String id = Integer.toHexString(
                    SheinExtension.norm(title).hashCode());
            Product pr = history.get(id);
            if (pr == null) {
                pr = new Product();
                pr.id = id;
                pr.title = title;
                history.put(id, pr);
            }
            Point last = pr.points.isEmpty() ? null
                    : pr.points.get(pr.points.size() - 1);
            if (last == null || Math.abs(last.price - price) > 0.005
                    || now - last.ts > 6L * 60 * 60 * 1000) {
                Point pt = new Point();
                pt.ts = now;
                pt.price = price;
                pr.points.add(pt);
                changed = true;
            }
        }
        if (changed) {
            saveHistory(history);
            ErrorLog.log("carrito", "historial de precios actualizado, "
                    + "productos: " + history.size());
        }
    }

    /**
     * Product rows by shape: a wide row holding a title-like text and
     * a money amount. Identity is title + variant text, so the same
     * product keeps its history across visits.
     */
    private static Map<String, Double> scanCartProducts(View decor) {
        Map<String, Double> out = new LinkedHashMap<>();
        List<View> all = new ArrayList<>();
        SheinExtension.collectViews(decor, all, 0);
        float density = decor.getResources().getDisplayMetrics().density;
        for (View row : all) {
            if (!row.isShown() || !(row instanceof ViewGroup)) continue;
            if (row.getWidth() < decor.getWidth() * 0.72f) continue;
            int h = row.getHeight();
            if (h < 64 * density || h > 300 * density) continue;
            Object tag = row.getTag();
            if (tag instanceof Integer && (Integer) tag == PANEL_TAG) continue;
            List<View> inner = new ArrayList<>();
            SheinExtension.collectViews(row, inner, 0);
            String title = null;
            String variant = "";
            double price = 0;
            for (View x : inner) {
                if (!x.isShown() || !(x instanceof TextView)) continue;
                String raw = String.valueOf(((TextView) x).getText()).trim();
                if (raw.isEmpty()) continue;
                String n = SheinExtension.norm(raw);
                Matcher m = MONEY.matcher(raw);
                if (m.find()) {
                    double v = parseMoney(m.group(1));
                    if (v > 0 && (price == 0 || v < price)) price = v;
                    continue;
                }
                if (n.contains("envio") || n.contains("total")
                        || n.contains("descuento") || n.contains("cupon")
                        || n.contains("puntos") || n.contains("gratis")) {
                    continue;
                }
                if (title == null && raw.length() >= 10
                        && raw.length() <= 120
                        && !n.equals("cesta") && !n.contains("carrito")) {
                    title = raw;
                } else if (variant.isEmpty() && raw.length() >= 2
                        && raw.length() <= 40
                        && (n.contains("talla") || n.contains("size")
                        || n.contains("color") || n.contains("/"))) {
                    variant = raw;
                }
            }
            if (title != null && price > 0) {
                String key = variant.isEmpty() ? title
                        : title + " · " + variant;
                if (!out.containsKey(key)) out.put(key, price);
            }
        }
        // Nested rows repeat the same product; keep the first title
        // per price+prefix so one item is not recorded many times.
        Map<String, Double> dedup = new LinkedHashMap<>();
        for (Map.Entry<String, Double> e : out.entrySet()) {
            String prefix = SheinExtension.norm(e.getKey());
            prefix = prefix.substring(0, Math.min(28, prefix.length()));
            boolean dup = false;
            for (String k : dedup.keySet()) {
                String kp = SheinExtension.norm(k);
                kp = kp.substring(0, Math.min(28, kp.length()));
                if (kp.equals(prefix)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) dedup.put(e.getKey(), e.getValue());
        }
        return dedup;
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

    private static void showHistoryPanel(final Activity a, final View decor) {
        if (!(decor instanceof FrameLayout)) return;
        Map<String, Product> history = loadHistory();
        StringBuilder sig = new StringBuilder();
        sig.append(panelExpanded).append(':').append(history.size());
        for (Product pr : history.values()) {
            sig.append(':').append(pr.id).append('=').append(pr.points.size());
            if (!pr.points.isEmpty()) {
                sig.append('/').append(pr.points.get(pr.points.size() - 1).price);
            }
        }
        if (sig.toString().equals(panelSignature)
                && decor.findViewWithTag(PANEL_TAG) != null) return;
        panelSignature = sig.toString();
        removeHistoryPanel(decor);

        boolean night = (a.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        int bg = night ? 0xFF1E1E1E : Color.WHITE;
        int fg = night ? Color.WHITE : 0xFF222222;
        int muted = night ? 0xFFBBBBBB : 0xFF666666;
        float density = a.getResources().getDisplayMetrics().density;
        int pad = (int) (14 * density);

        LinearLayout panel = new LinearLayout(a);
        panel.setTag(PANEL_TAG);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(pad, pad, pad, pad);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(bg);
        shape.setCornerRadius(16 * density);
        shape.setStroke((int) density, night ? 0xFF444444 : 0xFFE0E0E0);
        panel.setBackground(shape);
        panel.setElevation(8 * density);

        TextView header = new TextView(a);
        header.setText(SheinExtension.t("Historial de precios",
                "Price history")
                + (panelExpanded ? "  ▾" : "  ▸")
                + "  (" + history.size() + ")");
        header.setTextColor(fg);
        header.setTextSize(16);
        header.setTypeface(null, android.graphics.Typeface.BOLD);
        panel.addView(header);
        header.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                panelExpanded = !panelExpanded;
                panelSignature = "";
                showHistoryPanel(a, decor);
            }
        });

        if (panelExpanded) {
            TextView note = new TextView(a);
            note.setText(SheinExtension.t(
                    "Solo en tu teléfono. Empieza a registrar desde que "
                            + "instalas esta versión, cada vez que ves tu carrito.",
                    "Only on your phone. Recording starts when you install "
                            + "this version, each time you view your cart."));
            note.setTextColor(muted);
            note.setTextSize(12);
            panel.addView(note);

            ScrollView scroll = new ScrollView(a);
            LinearLayout list = new LinearLayout(a);
            list.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(list);
            panel.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (int) (decor.getHeight() * 0.38f)));

            if (history.isEmpty()) {
                TextView empty = new TextView(a);
                empty.setText(SheinExtension.t(
                        "Aún no hay precios registrados. Deja productos en "
                                + "el carrito y vuelve a entrar.",
                        "No prices recorded yet. Leave items in your cart "
                                + "and come back."));
                empty.setTextColor(muted);
                list.addView(empty);
            }
            for (Product pr : history.values()) {
                list.addView(productBlock(a, pr, fg, muted, density));
            }

            Button clear = new Button(a);
            clear.setText(SheinExtension.t("Borrar historial",
                    "Delete history"));
            clear.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    SharedPreferences p = SheinExtension.prefs();
                    if (p != null) p.edit().remove(HISTORY_KEY).apply();
                    panelSignature = "";
                    ErrorLog.log("carrito", "historial de precios borrado");
                    showHistoryPanel(a, decor);
                }
            });
            panel.addView(clear);
        }

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM;
        lp.leftMargin = pad;
        lp.rightMargin = pad;
        lp.bottomMargin = (int) (84 * density);
        ((FrameLayout) decor).addView(panel, lp);
    }

    private static View productBlock(Activity a, Product pr, int fg,
                                     int muted, float density) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, (int) (10 * density), 0, (int) (6 * density));
        TextView title = new TextView(a);
        title.setText(pr.title);
        title.setTextColor(fg);
        title.setTextSize(14);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        box.addView(title);
        if (pr.points.isEmpty()) return box;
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
        String stats;
        if (pr.points.size() == 1) {
            stats = SheinExtension.t(
                    "Un solo registro por ahora: ", "Only one record so far: ")
                    + money(last) + " · "
                    + fmt.format(new Date(pr.points.get(0).ts));
        } else {
            stats = SheinExtension.t("Inicio ", "Start ") + money(first)
                    + " → " + SheinExtension.t("ahora ", "now ") + money(last)
                    + " · " + SheinExtension.t("mín ", "min ") + money(min)
                    + " · " + SheinExtension.t("máx ", "max ") + money(max)
                    + "\n" + SheinExtension.t("Cambio ", "Change ")
                    + (change >= 0 ? "+" : "") + money(change)
                    + " (" + String.format(Locale.US, "%+.1f%%", pct) + ")"
                    + " · " + pr.points.size() + " "
                    + SheinExtension.t("registros", "records")
                    + " · " + fmt.format(new Date(pr.points.get(0).ts))
                    + " – " + fmt.format(new Date(
                    pr.points.get(pr.points.size() - 1).ts));
        }
        TextView statsView = new TextView(a);
        statsView.setText(stats);
        statsView.setTextColor(muted);
        statsView.setTextSize(12);
        box.addView(statsView);
        ChartView chart = new ChartView(a, pr.points);
        box.addView(chart, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (72 * density)));
        return box;
    }

    private static String money(double v) {
        return String.format(Locale.US, "$%.2f", v);
    }

    private static final class ChartView extends View {
        private final List<Point> points;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint axis = new Paint(Paint.ANTI_ALIAS_FLAG);

        ChartView(Activity a, List<Point> points) {
            super(a);
            this.points = points;
            line.setColor(0xFF0E9F6E);
            line.setStrokeWidth(3f);
            line.setStyle(Paint.Style.STROKE);
            dot.setColor(0xFF0E9F6E);
            dot.setStyle(Paint.Style.FILL);
            axis.setColor(0xFF999999);
            axis.setStrokeWidth(1f);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (points.isEmpty()) return;
            float w = getWidth();
            float h = getHeight();
            float padX = 10f;
            float padY = 10f;
            canvas.drawLine(padX, h - padY, w - padX, h - padY, axis);
            double min = Double.MAX_VALUE;
            double max = -Double.MAX_VALUE;
            long t0 = points.get(0).ts;
            long t1 = points.get(points.size() - 1).ts;
            for (Point p : points) {
                min = Math.min(min, p.price);
                max = Math.max(max, p.price);
            }
            if (max - min < 0.01) {
                max += 0.5;
                min -= 0.5;
            }
            Path path = new Path();
            for (int i = 0; i < points.size(); i++) {
                Point p = points.get(i);
                float x = points.size() == 1 ? w / 2f
                        : padX + (w - 2 * padX)
                        * (t1 == t0 ? (float) i / (points.size() - 1)
                        : (float) (p.ts - t0) / (float) (t1 - t0));
                float y = padY + (h - 2 * padY)
                        * (1f - (float) ((p.price - min) / (max - min)));
                if (i == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
                canvas.drawCircle(x, y, 4f, dot);
            }
            if (points.size() > 1) canvas.drawPath(path, line);
        }
    }
}
