package app.kyra.extension.shein;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Network route instead of screen tapping, following the pattern
 * used by other Morphe bundles (rewrite the request data before
 * the app signs/sends it, and send through the app's own stack):
 * a hook at the entry of SHEIN's RequestBuilder send methods
 * sees every request the app itself built, with its own session
 * and antifraud handling. Nothing about the session is read,
 * logged or stored: only the route and parameter NAMES are
 * logged, and a captured coupon template keeps its values in
 * memory only so the same request can be replayed with another
 * coupon_code through SHEIN's own stack.
 */
public final class NetworkHook {

    private NetworkHook() {
    }

    private static final Set<String> loggedRoutes = new HashSet<>();

    // Captured templates (memory only, never logged/persisted).
    private static volatile Object couponBuilder;
    private static volatile Object couponHandler;
    private static volatile Object couponParseClass;
    private static volatile Map<String, Object> couponParams;
    private static volatile Object checkoutBuilder;
    private static volatile Object checkoutHandler;
    private static volatile Object checkoutParseClass;
    private static volatile Map<String, Object> checkoutParams;
    private static volatile boolean insuranceRewrittenLogged;
    private static volatile long insuranceRewrittenAt;
    private static volatile boolean aliveLogged;
    private static volatile boolean unknownRouteLogged;
    private static volatile boolean replaying;
    private static volatile String couponPath;
    private static volatile String checkoutPath;

    private static final String[] POP_ROUTES = {
            "/ccc/pop/list", "/user/marketing/popup",
            "/user/lure_popup", "/trade/retention/popup",
            "/guidemarket/popup", "/common/pop_preview",
            "/event/bottom_popup_data", "/cart-api/banner/list-banner",
            "/user/setting/home_popup",
    };

    /** Called from RequestBuilder send entry points (h/g). */
    public static void onRequest(Object builder, Object parseType,
            Object handler) {
        try {
            if (builder == null || replaying) return;
            if (!aliveLogged) {
                aliveLogged = true;
                ErrorLog.log("red",
                        "interceptor de red activo");
            }
            String path = pathOf(builder);
            if (path == null) {
                if (!unknownRouteLogged) {
                    unknownRouteLogged = true;
                    ErrorLog.log("red",
                            "interceptor activo, ruta no "
                                    + "reconocida en "
                                    + builder.getClass()
                                            .getSimpleName());
                }
                return;
            }
            Map<String, Object> params = paramsOf(builder);
            boolean checkout = path.contains("checkout");
            boolean coupon = path.contains("coupon");
            boolean pop = isPopRoute(path);
            if (checkout || coupon || pop) {
                logRoute(path, params);
            }
            if (isCheckoutCalc(path)) {
                checkoutPath = path;
                checkoutBuilder = builder;
                checkoutHandler = handler;
                checkoutParseClass = parseType;
                checkoutParams = params == null ? null
                        : new HashMap<>(params);
                if (SheinExtension.networkInsuranceOn()
                        && params != null) {
                    boolean changed = false;
                    for (String key : new String[]{
                            "is_use_insurance",
                            "use_insurance_for_param"}) {
                        Object v = params.get(key);
                        if (v != null && !"0".equals(String.valueOf(v))
                                && !"false".equalsIgnoreCase(
                                        String.valueOf(v))) {
                            params.put(key, "0");
                            changed = true;
                        }
                    }
                    if (changed) {
                        insuranceRewrittenAt =
                                System.currentTimeMillis();
                    }
                    if (changed && !insuranceRewrittenLogged) {
                        insuranceRewrittenLogged = true;
                        ErrorLog.log("checkout",
                                "responsabilidad desactivada en la "
                                        + "peticion de calculo, sin "
                                        + "tocar la pantalla");
                    }
                }
            }
            if (isChooseCoupon(path)
                    && params != null) {
                couponPath = path;
                couponBuilder = builder;
                couponHandler = handler;
                couponParseClass = parseType;
                couponParams = new HashMap<>(params);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Checkout calculation routes, including the variants the
     * app actually uses. Never the order-creation route: the
     * protection is removed from the calculation, so the total
     * shown is the total charged.
     */
    static boolean isCheckoutCalc(String path) {
        if (path == null || path.contains("add_order")) {
            return false;
        }
        return path.contains("/checkout/checkout")
                || path.contains("/cashier_checkout/checkout")
                || path.contains("/ocb_checkout/checkout");
    }

    /** Apply-a-code routes. combine_coupon (combining promo
     *  coupons) and cart/coupon/list (the list) are not this
     *  and are never captured as an apply template. */
    static boolean isChooseCoupon(String path) {
        if (path == null) return false;
        return path.contains("/checkout/choose_coupon")
                || path.contains("/checkout_v2/choose_coupon")
                || path.contains("/pay/choose_coupon");
    }

    private static boolean isPopRoute(String path) {
        for (String p : POP_ROUTES) {
            if (path.contains(p)) return true;
        }
        return path.contains("/pop/") || path.contains("popup");
    }

    private static void logRoute(String path,
            Map<String, Object> params) {
        Set<String> names = new TreeSet<>();
        if (params != null) {
            for (Object k : params.keySet()) {
                names.add(String.valueOf(k));
            }
        }
        String line = path + " params=" + names;
        synchronized (loggedRoutes) {
            if (!loggedRoutes.add(line)) return;
            if (loggedRoutes.size() > 80) loggedRoutes.clear();
        }
        // Route and parameter names only: never values.
        ErrorLog.log("red", "peticion " + line);
    }

    static long insuranceRewrittenAt() {
        return insuranceRewrittenAt;
    }

    /** All non-static fields, walking the class hierarchy. */
    private static List<Field> allFields(Class<?> cls) {
        List<Field> out = new ArrayList<>();
        for (Class<?> c = cls; c != null
                && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(
                        f.getModifiers())) {
                    out.add(f);
                }
            }
        }
        return out;
    }

    /** Normalise a route: full URL, no leading slash, query. */
    private static String normalisePath(String s) {
        if (s == null) return null;
        String v = s.trim();
        if (v.isEmpty() || v.contains(" ")
                || v.length() > 300) {
            return null;
        }
        int scheme = v.indexOf("://");
        if (scheme >= 0) {
            int slash = v.indexOf('/', scheme + 3);
            if (slash < 0) return null;
            v = v.substring(slash);
        }
        int q = v.indexOf('?');
        if (q >= 0) v = v.substring(0, q);
        int h = v.indexOf('#');
        if (h >= 0) v = v.substring(0, h);
        if (!v.startsWith("/")) v = "/" + v;
        if (v.length() < 4 || !v.contains("/")) return null;
        // Route-shaped only: word chars, slash, dash, dot.
        if (!v.matches("/[A-Za-z0-9_\\-./]+")) return null;
        return v;
    }

    private static int pathScore(String path) {
        int score = 0;
        String[] known = {"/checkout/", "coupon", "/cart",
                "/order/", "popup", "/pop/", "/user/",
                "/trade/", "/event/", "/common/"};
        for (String k : known) {
            if (path.contains(k)) score += 10;
        }
        if (isCheckoutCalc(path)) score += 20;
        if (isChooseCoupon(path)) score += 20;
        // Prefer a real route over a long asset/file string.
        if (path.endsWith(".html") || path.endsWith(".png")
                || path.endsWith(".jpg")
                || path.endsWith(".js")) {
            score -= 20;
        }
        return score;
    }

    /** Path from whichever String field holds it (dynamic). */
    private static String pathOf(Object builder) {
        String best = null;
        int bestScore = Integer.MIN_VALUE;
        for (Field f : allFields(builder.getClass())) {
            if (f.getType() != String.class) continue;
            try {
                f.setAccessible(true);
                Object v = f.get(builder);
                if (!(v instanceof String)) continue;
                String path = normalisePath((String) v);
                if (path == null) continue;
                int score = pathScore(path);
                if (score > bestScore
                        || (score == bestScore && best != null
                                && path.length()
                                        < best.length())) {
                    best = path;
                    bestScore = score;
                }
            } catch (Throwable ignored) {
            }
        }
        return bestScore > 0 ? best : null;
    }

    /** Parameter map: scored by known parameter names. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> paramsOf(Object builder) {
        Map<String, Object> best = null;
        int bestScore = Integer.MIN_VALUE;
        for (Field f : allFields(builder.getClass())) {
            if (!Map.class.isAssignableFrom(f.getType())) {
                continue;
            }
            try {
                f.setAccessible(true);
                Object v = f.get(builder);
                if (!(v instanceof Map)) continue;
                Map<String, Object> m =
                        (Map<String, Object>) v;
                int score = m.size();
                for (Object k : m.keySet()) {
                    String key = String.valueOf(k);
                    if (key.equals("coupon_code")
                            || key.equals("is_use_insurance")
                            || key.equals(
                                    "use_insurance_for_param")) {
                        score += 100;
                    } else if (key.matches("[a-z][a-z0-9_]*")) {
                        score += 2;
                    } else {
                        // Header-shaped keys (X-..., Camel-Case)
                        // are not the parameter map.
                        score -= 5;
                    }
                }
                if (score > bestScore) {
                    best = m;
                    bestScore = score;
                }
            } catch (Throwable ignored) {
            }
        }
        return best;
    }

    static boolean hasCouponTemplate() {
        return couponBuilder != null && couponParams != null
                && couponHandler != null;
    }

    static boolean hasCheckoutTemplate() {
        return checkoutBuilder != null && checkoutParams != null
                && checkoutHandler != null;
    }

    /**
     * Try a code through SHEIN's own request stack: replay the
     * captured choose_coupon request with only coupon_code
     * changed, or build it from the captured checkout request
     * when the coupon sheet was never opened. The app adds its
     * session/antifraud handling exactly as for its own calls.
     *
     * @return true when the request was sent
     */
    static boolean tryCouponByNetwork(String code) {
        try {
            Object template = hasCouponTemplate() ? couponBuilder
                    : checkoutBuilder;
            Map<String, Object> base = hasCouponTemplate()
                    ? couponParams : checkoutParams;
            Object handler = hasCouponTemplate() ? couponHandler
                    : checkoutHandler;
            Object parse = hasCouponTemplate() ? couponParseClass
                    : checkoutParseClass;
            if (template == null || base == null
                    || handler == null) {
                return false;
            }
            Object builder = cloneBuilder(template);
            if (builder == null) return false;
            if (!hasCouponTemplate()) {
                // Build the apply route from the checkout
                // variant the app itself used.
                String cp = checkoutPath;
                String apply = cp != null
                        && cp.contains("checkout_v2")
                        ? "/checkout_v2/choose_coupon"
                        : "/checkout/choose_coupon";
                setPath(builder, apply);
            }
            Map<String, Object> params = paramsOf(builder);
            if (params == null) return false;
            params.clear();
            params.putAll(base);
            params.put("coupon_code", code);
            Method send = null;
            for (Method m : builder.getClass()
                    .getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 2 && p[0] == Class.class
                        && p[1].getSimpleName()
                                .equals("NetworkResultHandler")) {
                    send = m;
                    break;
                }
            }
            if (send == null) return false;
            send.setAccessible(true);
            Object parseClass = parse instanceof Class
                    ? parse : String.class;
            replaying = true;
            try {
                send.invoke(builder, parseClass, handler);
            } finally {
                replaying = false;
            }
            ErrorLog.log("cupones",
                    "cupon probado por red, sin abrir la hoja");
            return true;
        } catch (Throwable t) {
            replaying = false;
            ErrorLog.log("cupones",
                    "cupon por red no enviado ("
                            + t.getClass().getSimpleName() + ")");
            return false;
        }
    }

    /** Shallow copy of the builder with its own maps cloned. */
    private static Object cloneBuilder(Object template) {
        try {
            Class<?> cls = template.getClass();
            java.lang.reflect.Constructor<?> ctor = null;
            for (java.lang.reflect.Constructor<?> c
                    : cls.getDeclaredConstructors()) {
                if (c.getParameterTypes().length == 1
                        && c.getParameterTypes()[0] == int.class) {
                    ctor = c;
                    break;
                }
            }
            if (ctor == null) return null;
            ctor.setAccessible(true);
            Object copy = ctor.newInstance(0);
            for (Field f : allFields(cls)) {
                try {
                    f.setAccessible(true);
                    Object v = f.get(template);
                    if (v instanceof Map) {
                        v = new HashMap<>((Map<?, ?>) v);
                    } else if (v instanceof List) {
                        v = new ArrayList<>((List<?>) v);
                    }
                    f.set(copy, v);
                } catch (Throwable ignored) {
                }
            }
            return copy;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void setPath(Object builder, String path) {
        for (Field f : allFields(builder.getClass())) {
            if (f.getType() != String.class) continue;
            try {
                f.setAccessible(true);
                Object v = f.get(builder);
                if (v instanceof String) {
                    String current =
                            normalisePath((String) v);
                    if (current != null
                            && current.contains("checkout")) {
                        f.set(builder, path);
                        return;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
