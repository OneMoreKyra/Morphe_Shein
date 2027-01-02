package app.kyra.extension.shein;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The two network stacks SHEIN 15.0.1 actually uses, verified
 * against the exact APK:
 *
 * Old stack (RequestBuilder): home popup and most older screens.
 * Its send entry is g(Type, NetworkResultHandler); the handler's
 * b(RequestError) is the error path the app itself handles, so
 * the home popup can be cut there without sending the request.
 *
 * New stack (com.shein.http Http + UniversalCheckoutApi): the
 * checkout calculation is one JSON-body request,
 * /order/order/checkout. Creating the order (/order/add_order)
 * is a different request and is never touched. Applying a coupon
 * has no endpoint of its own in this checkout: the app repeats
 * the calculation through UniversalCheckoutApi.c("ChooseCoupon",
 * params) with coupon_list/add_coupon/last_add_coupon inside, so
 * codes are tried by calling that same function and reading its
 * response. Shipping protection rides nested in the body as
 * shipping_methods[].use_insurance ("0"/"1"); it is set to "0"
 * in the body before the app signs/sends it, so the screen is
 * never tapped.
 *
 * Nothing about the session is read, logged or stored: route
 * logging is route + parameter NAMES only, never values, tokens,
 * cookies or headers. The current coupon list is kept in memory
 * only so the recommended coupon can be restored after a batch.
 */
public final class NetworkHook {

    private NetworkHook() {
    }

    static final String CHECKOUT_PATH = "/order/order/checkout";
    private static final String HOME_POPUP_PATH =
            "/user/setting/home_popup";

    private static final Set<String> loggedRoutes = new HashSet<>();
    private static volatile boolean aliveLogged;
    private static volatile boolean insuranceRewrittenLogged;
    private static volatile long insuranceRewrittenAt;
    // One rewrite per checkout entry: after it, a later
    // use_insurance=1 is the user ticking it back on by hand,
    // and that choice is respected.
    private static volatile boolean insuranceRewriteArmed = true;
    private static volatile boolean homePopupCutLogged;
    private static volatile long lastCartRequestAt;
    private static volatile boolean cartOriginLogged;
    private static volatile String capturedCartKind;
    private static volatile WeakReference<Object> capturedCartBuilder;
    private static volatile WeakReference<Object> capturedCartType;
    private static volatile WeakReference<Object> capturedCartHandler;

    static long lastCartRequestAt() {
        return lastCartRequestAt;
    }

    static boolean hasCapturedCartRequest() {
        return capturedCartBuilder != null
                && capturedCartBuilder.get() != null
                && capturedCartType != null
                && capturedCartType.get() != null
                && capturedCartHandler != null
                && capturedCartHandler.get() != null;
    }

    private static void noteCartRoute(String path) {
        if (path != null && (path.contains("/cart")
                || path.contains("/shoppingbag"))) {
            lastCartRequestAt = System.currentTimeMillis();
        }
    }

    private static boolean isCartIndexPath(String path) {
        return path != null && path.contains("/mall/cart/index");
    }

    private static void logCartOriginOnce(String kind) {
        if (cartOriginLogged) return;
        cartOriginLogged = true;
        try {
            StringBuilder sb = new StringBuilder();
            int kept = 0;
            for (StackTraceElement el
                    : Thread.currentThread().getStackTrace()) {
                String cls = el.getClassName();
                if (cls.startsWith("app.kyra.")
                        || cls.startsWith("java.")
                        || cls.startsWith("android.")
                        || cls.startsWith("dalvik.")
                        || cls.startsWith("io.reactivex.")) {
                    continue;
                }
                if (cls.contains("cart") || cls.contains("Cart")
                        || cls.contains("RequestBuilder")
                        || cls.contains("Http")
                        || kept < 2) {
                    if (sb.length() > 0) sb.append(" <- ");
                    int dot = cls.lastIndexOf('.');
                    sb.append(dot >= 0 ? cls.substring(dot + 1) : cls)
                            .append('.').append(el.getMethodName());
                    if (++kept >= 5) break;
                }
            }
            ErrorLog.log("carrito", "origen carrito: " + kind
                    + (sb.length() > 0 ? " <- " + sb : ""));
        } catch (Throwable ignored) {
        }
    }

    private static void captureCartRequest(String kind, Object builder,
            Object parseType, Object handler) {
        if (builder == null || parseType == null || handler == null) return;
        // Prefer old-g (void send) over old-h if already captured.
        if ("old-h".equals(kind) && "old-g".equals(capturedCartKind)
                && hasCapturedCartRequest()) {
            return;
        }
        capturedCartKind = kind;
        capturedCartBuilder = new WeakReference<>(builder);
        capturedCartType = new WeakReference<>(parseType);
        capturedCartHandler = new WeakReference<>(handler);
    }

    /**
     * Replays SHEIN's own last /order/mall/cart/index RequestBuilder
     * call from memory (must be invoked on main thread). Zero tokens,
     * cookies, or headers are read, stored, or logged.
     */
    static boolean replayCapturedCartRequest() {
        try {
            Object builder = capturedCartBuilder != null
                    ? capturedCartBuilder.get() : null;
            Object parseType = capturedCartType != null
                    ? capturedCartType.get() : null;
            Object handler = capturedCartHandler != null
                    ? capturedCartHandler.get() : null;
            String kind = capturedCartKind;
            if (builder == null || parseType == null || handler == null
                    || kind == null) {
                return false;
            }
            Class<?> cls = builder.getClass();
            String methodName = "old-g".equals(kind) ? "g" : "h";
            Method target = null;
            for (Method m : cls.getDeclaredMethods()) {
                if (!m.getName().equals(methodName)) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 2
                        && p[0].isAssignableFrom(parseType.getClass())
                        && p[1].isAssignableFrom(handler.getClass())) {
                    target = m;
                    break;
                }
            }
            if (target == null) return false;
            target.setAccessible(true);
            Object ret = target.invoke(builder, parseType, handler);
            if (ret != null) {
                CartCheckout.subscribeIfReactive(ret);
            }
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "carrito reenviado (" + kind + ")");
            return true;
        } catch (Throwable t) {
            ErrorLog.log("carrito", "rastreo en segundo plano: "
                    + "reenvio fallo (" + t.getClass().getSimpleName()
                    + ")");
            return false;
        }
    }

    // New-stack path of the request being built on this thread:
    // Http$Companion.x(path, ...) creates it and BodyParam.o(json)
    // sets its body right after, on the same thread.
    private static final ThreadLocal<String> pendingPath =
            new ThreadLocal<>();
    private static final ThreadLocal<Long> pendingPathAt =
            new ThreadLocal<>();

    // Captured checkout calculation (memory only).
    private static volatile WeakReference<Object> checkoutApi;
    private static volatile Class<?> paramsArrayClass;
    private static volatile Class<?> addAfterSuccessClass;
    private static volatile List<String> lastCouponList;
    private static volatile double lastCheckoutSaving = -1;
    private static volatile long lastCheckoutSavingAt;

    // One coupon test in flight, completed by the response hook.
    private static volatile CountDownLatch couponLatch;
    private static volatile Double couponSaving;
    private static volatile boolean couponError;

    // ---------- old stack: home popup cut, route log ----------

    /**
     * Called at the entry of RequestBuilder.g. Returns true when
     * the request must not be sent (home popup cut through the
     * app's own error path).
     */
    public static boolean onOldRequest(Object builder,
            Object parseType, Object handler) {
        try {
            if (builder == null) return false;
            noteAlive();
            String path = pathOf(builder);
            if (path == null) return false;
            noteCartRoute(path);
            if (isCartIndexPath(path)) {
                logCartOriginOnce("old-g");
                captureCartRequest("old-g", builder, parseType, handler);
            }
            if (isInteresting(path)) {
                logRoute(path, paramNamesOf(builder));
            }
            if (path.endsWith(HOME_POPUP_PATH)
                    && SheinExtension.promoPopupsOn()
                    && handler != null) {
                if (deliverError(handler, path)) {
                    if (!homePopupCutLogged) {
                        homePopupCutLogged = true;
                        ErrorLog.log("popup",
                                "popup de inicio cortado antes "
                                        + "de pedirse, sin llegar "
                                        + "a cargarse");
                    }
                    return true;
                }
                // Error delivery failed: let the request go and
                // the popup engine still blocks the show.
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** RequestBuilder.h: observe only, never block (it returns
     *  an Observable the caller subscribes to). */
    public static void onOldRequestObserve(Object builder,
            Object parseType, Object handler) {
        try {
            if (builder == null) return;
            noteAlive();
            String path = pathOf(builder);
            noteCartRoute(path);
            if (isCartIndexPath(path)) {
                logCartOriginOnce("old-h");
                captureCartRequest("old-h", builder, parseType, handler);
            }
            if (path != null && isInteresting(path)) {
                logRoute(path, paramNamesOf(builder));
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * The app's own error path: NetworkResultHandler.b(RequestError),
     * built the same way RequestBuilder.f builds it on failure
     * (code "-1", path in field a). For the home popup the handler
     * only signals "done", so no popup is ever loaded or shown.
     */
    private static boolean deliverError(Object handler,
            String path) {
        try {
            Method onError = null;
            for (Method m : handler.getClass().getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 1 && p[0].getSimpleName()
                        .equals("RequestError")) {
                    onError = m;
                    break;
                }
            }
            if (onError == null) return false;
            Class<?> errorClass =
                    onError.getParameterTypes()[0];
            Object error = errorClass
                    .getDeclaredConstructor().newInstance();
            setFieldIfPresent(error, "c", "-1");
            setFieldIfPresent(error, "a", path);
            onError.setAccessible(true);
            onError.invoke(handler, error);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void setFieldIfPresent(Object target,
            String name, Object value) {
        try {
            Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Throwable ignored) {
        }
    }

    // ---------- new stack: route log + body rewrite ----------

    /** Called at the entry of Http$Companion c/d/e/f/g. */
    public static void onNewStackPath(String path) {
        try {
            if (path == null) return;
            noteAlive();
            String clean = normalisePath(path);
            if (clean == null) return;
            noteCartRoute(clean);
            if (isCartIndexPath(clean)) {
                logCartOriginOnce("new");
            }
            pendingPath.set(clean);
            pendingPathAt.set(System.currentTimeMillis());
            if (isInteresting(clean)) {
                logRoute(clean, null);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Called at the entry of BodyParam.o(json, mediaType); the
     * returned string is what the app sends. Only the checkout
     * calculation body is rewritten, and only the nested
     * use_insurance values. Order creation is never touched:
     * its path is different and returns unchanged.
     */
    public static String rewriteCheckoutBody(String json) {
        try {
            if (json == null) return json;
            String path = pendingPath.get();
            Long at = pendingPathAt.get();
            pendingPath.remove();
            pendingPathAt.remove();
            if (!CHECKOUT_PATH.equals(path) || at == null
                    || System.currentTimeMillis() - at > 5000) {
                return json;
            }
            JSONObject body = new JSONObject(json);
            logRoute(path, bodyParamNames(body));
            captureCouponList(body);
            if (!SheinExtension.networkInsuranceOn()
                    || !insuranceRewriteArmed) {
                return json;
            }
            int[] changed = {0};
            rewriteInsurance(body, changed);
            if (changed[0] == 0) return json;
            insuranceRewriteArmed = false;
            insuranceRewrittenAt = System.currentTimeMillis();
            if (!insuranceRewrittenLogged) {
                insuranceRewrittenLogged = true;
                ErrorLog.log("checkout",
                        "responsabilidad desactivada en la "
                                + "peticion de calculo, sin "
                                + "tocar la pantalla");
            }
            return body.toString();
        } catch (Throwable ignored) {
            return json;
        }
    }

    /** use_insurance = "0" at any depth (it lives inside each
     *  shipping_methods entry). selected_insurance_types is left
     *  as the app itself leaves it when unchecking. */
    private static void rewriteInsurance(Object node,
            int[] changed) throws Exception {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            if (obj.has("use_insurance")
                    && !"0".equals(String.valueOf(
                            obj.opt("use_insurance")))) {
                obj.put("use_insurance", "0");
                changed[0]++;
            }
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                rewriteInsurance(obj.opt(keys.next()), changed);
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                rewriteInsurance(arr.opt(i), changed);
            }
        }
    }

    /** Parameter names only: top level plus the nested maps the
     *  checkout body is known to carry. Never values. */
    private static Set<String> bodyParamNames(JSONObject body) {
        Set<String> names = new TreeSet<>();
        Iterator<String> keys = body.keys();
        while (keys.hasNext()) names.add(keys.next());
        JSONArray shipping = body.optJSONArray("shipping_methods");
        if (shipping != null && shipping.length() > 0
                && shipping.optJSONObject(0) != null) {
            Iterator<String> sub =
                    shipping.optJSONObject(0).keys();
            while (sub.hasNext()) {
                names.add("shipping_methods." + sub.next());
            }
        }
        JSONObject couponInfo = body.optJSONObject("coupon_info");
        if (couponInfo != null) {
            Iterator<String> sub = couponInfo.keys();
            while (sub.hasNext()) {
                names.add("coupon_info." + sub.next());
            }
        }
        return names;
    }

    /** Current applied codes, memory only, for restoring the
     *  recommended coupon after a batch. Never logged. */
    private static void captureCouponList(JSONObject body) {
        try {
            JSONArray list = body.optJSONArray("coupon_list");
            if (list == null) {
                JSONObject info =
                        body.optJSONObject("coupon_info");
                if (info != null) {
                    list = info.optJSONArray("coupon_list");
                }
            }
            if (list == null) return;
            List<String> codes = new ArrayList<>();
            for (int i = 0; i < list.length(); i++) {
                Object v = list.opt(i);
                if (v instanceof String
                        && !((String) v).isEmpty()) {
                    codes.add((String) v);
                }
            }
            lastCouponList = codes;
        } catch (Throwable ignored) {
        }
    }

    // ---------- new stack: checkout calc capture/response ----

    /**
     * Called at the entry of UniversalCheckoutApi.c(trigger,
     * params): the app's own checkout-calculation function.
     * Captures the instance so coupons can be tried by calling
     * it, exactly as the coupon sheet does.
     */
    public static void onCheckoutCalc(Object api, String trigger,
            Object paramsArray) {
        try {
            if (api == null) return;
            noteAlive();
            if (!hasStringField(api, CHECKOUT_PATH)) return;
            checkoutApi = new WeakReference<>(api);
            if (paramsArray != null
                    && paramsArray.getClass().isArray()) {
                paramsArrayClass = paramsArray.getClass();
                int n = Array.getLength(paramsArray);
                Set<String> names = new TreeSet<>();
                for (int i = 0; i < n; i++) {
                    Object param = Array.get(paramsArray, i);
                    if (param == null) continue;
                    if (param.getClass().getSimpleName()
                            .equals("AddAfterSuccess")) {
                        addAfterSuccessClass = param.getClass();
                    }
                    Map<?, ?> map = mapFieldOf(param);
                    if (map != null) {
                        for (Object k : map.keySet()) {
                            names.add(String.valueOf(k));
                        }
                    }
                }
                if (!names.isEmpty()) {
                    logRoute(CHECKOUT_PATH, names);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Called at the entry of the checkout response consumer
     * (request/a.invoke): result bean on success, Throwable on
     * error. Reads only the coupon saving amounts.
     */
    public static void onCheckoutResponse(Object consumer,
            Object result) {
        try {
            // The consumer's only String field is the trigger
            // ("onCreate", "ChooseCoupon", ...). Only a
            // ChooseCoupon answer completes a coupon test, so
            // another calculation in between cannot be mistaken
            // for the code's result.
            boolean couponAnswer = consumer != null
                    && hasStringField(consumer, "ChooseCoupon");
            if (result instanceof Throwable) {
                if (couponAnswer) completeCoupon(null, true);
                return;
            }
            if (result == null) return;
            double saving = savingOf(result);
            if (saving >= 0) {
                lastCheckoutSaving = saving;
                lastCheckoutSavingAt =
                        System.currentTimeMillis();
                if (couponAnswer) {
                    completeCoupon(saving, false);
                }
            } else if (couponAnswer) {
                completeCoupon(null, true);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void completeCoupon(Double saving,
            boolean error) {
        CountDownLatch latch = couponLatch;
        if (latch == null || latch.getCount() == 0) return;
        couponSaving = saving;
        couponError = error;
        latch.countDown();
    }

    /** Coupon saving from the result bean, by field name, so a
     *  renamed bean still reads. -1 when nothing readable. */
    private static double savingOf(Object result) {
        for (String field : new String[]{"coupon_total_price",
                "coupon_price", "couponDiscount",
                "saved_total_price"}) {
            Object price = fieldValue(result, field);
            if (price == null) continue;
            Object amount = fieldValue(price, "amount");
            double value = parseAmount(amount);
            if (value >= 0) return value;
        }
        return -1;
    }

    private static double parseAmount(Object amount) {
        if (amount instanceof Number) {
            return Math.abs(((Number) amount).doubleValue());
        }
        if (!(amount instanceof String)) return -1;
        String s = ((String) amount).replaceAll("[^0-9.\\-]", "");
        if (s.isEmpty() || s.equals("-") || s.equals(".")) {
            return -1;
        }
        try {
            return Math.abs(Double.parseDouble(s));
        } catch (Throwable ignored) {
            return -1;
        }
    }

    static boolean hasCheckoutApi() {
        WeakReference<Object> ref = checkoutApi;
        return ref != null && ref.get() != null;
    }

    static double lastCheckoutSaving() {
        if (System.currentTimeMillis() - lastCheckoutSavingAt
                > 10 * 60 * 1000L) {
            return -1;
        }
        return lastCheckoutSaving;
    }

    static List<String> lastCouponList() {
        List<String> list = lastCouponList;
        return list == null ? null : new ArrayList<>(list);
    }

    static long insuranceRewrittenAt() {
        return insuranceRewrittenAt;
    }

    /** New checkout entry: allow removing the pre-selected
     *  protection once again. */
    static void resetInsuranceRewrite() {
        insuranceRewriteArmed = true;
    }

    // ---------- coupons through the app's own function -------

    /**
     * Try one code by repeating the checkout calculation with
     * the code inside, the same call the coupon sheet makes
     * ("ChooseCoupon" + coupon_list/add_coupon/last_add_coupon/
     * is_manual_used_coupon). No sheet, no screen. The result
     * arrives through onCheckoutResponse; await it with
     * awaitCouponSaving.
     *
     * @return true when the call was sent
     */
    static boolean tryCouponByNetwork(String code) {
        List<String> codes = new ArrayList<>();
        codes.add(code);
        return tryCouponListByNetwork(codes, code, true);
    }

    /** Re-apply a list (best code, or restoring the recommended
     *  one) through the same function. */
    static boolean tryCouponListByNetwork(List<String> codes,
            String lastAdd, boolean manual) {
        try {
            WeakReference<Object> ref = checkoutApi;
            final Object api = ref == null ? null : ref.get();
            if (api == null || codes == null) return false;
            Map<String, Object> map = new HashMap<>();
            map.put("coupon_list", new ArrayList<>(codes));
            if (lastAdd != null && !lastAdd.isEmpty()) {
                map.put("add_coupon", lastAdd);
                map.put("last_add_coupon", lastAdd);
            }
            if (manual) map.put("is_manual_used_coupon", "1");
            final Object params = buildParamsArray(api, map);
            if (params == null) return false;
            final Method calc = calcMethod(api, params);
            if (calc == null) return false;
            couponSaving = null;
            couponError = false;
            couponLatch = new CountDownLatch(1);
            final boolean[] sent = {false};
            final CountDownLatch sentLatch =
                    new CountDownLatch(1);
            new Handler(Looper.getMainLooper()).post(
                    new Runnable() {
                        public void run() {
                            try {
                                calc.setAccessible(true);
                                calc.invoke(api, "ChooseCoupon",
                                        params);
                                sent[0] = true;
                            } catch (Throwable ignored) {
                            } finally {
                                sentLatch.countDown();
                            }
                        }
                    });
            sentLatch.await(3, TimeUnit.SECONDS);
            if (sent[0]) {
                ErrorLog.log("cupones",
                        "cupon probado en el calculo del "
                                + "checkout, sin abrir la hoja");
            } else {
                couponLatch = null;
            }
            return sent[0];
        } catch (Throwable t) {
            couponLatch = null;
            ErrorLog.log("cupones",
                    "cupon por red no enviado ("
                            + t.getClass().getSimpleName() + ")");
            return false;
        }
    }

    /**
     * Saving read from the calculation response, or null when
     * it errored or did not answer in time (the code is then
     * credited with nothing).
     */
    static Double awaitCouponSaving(long timeoutMs) {
        try {
            CountDownLatch latch = couponLatch;
            if (latch == null) return null;
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                return null;
            }
            return couponError ? null : couponSaving;
        } catch (Throwable ignored) {
            return null;
        } finally {
            couponLatch = null;
        }
    }

    private static Method calcMethod(Object api, Object params) {
        for (Class<?> c = api.getClass(); c != null
                && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (m.getName().equals("c") && p.length == 2
                        && p[0] == String.class
                        && p[1].isArray()
                        && p[1].isAssignableFrom(
                                params.getClass())) {
                    return m;
                }
            }
        }
        return null;
    }

    /**
     * One AddAfterSuccess param carrying the map. Its only
     * constructor in 15.0.1 is a synthetic stub, so the instance
     * is allocated and its map field set, the same shape the
     * app's own call sites build.
     */
    private static Object buildParamsArray(Object api,
            Map<String, Object> map) {
        try {
            Class<?> arrayClass = paramsArrayClass;
            Class<?> paramClass = addAfterSuccessClass;
            ClassLoader loader = api.getClass().getClassLoader();
            if (paramClass == null && loader != null) {
                paramClass = Class.forName(
                        "com.zzkko.business.new_checkout.arch"
                                + ".core.CheckoutRequestParams"
                                + "$AddAfterSuccess",
                        false, loader);
            }
            if (arrayClass == null && loader != null) {
                arrayClass = Class.forName(
                        "[Lcom.zzkko.business.new_checkout.arch"
                                + ".core.CheckoutRequestParams;",
                        false, loader);
            }
            if (paramClass == null || arrayClass == null) {
                return null;
            }
            Object param = allocate(paramClass);
            if (param == null || !setMapField(param, map)) {
                return null;
            }
            Object array = Array.newInstance(
                    arrayClass.getComponentType(), 1);
            Array.set(array, 0, param);
            return array;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object allocate(Class<?> cls) {
        try {
            Class<?> unsafeClass =
                    Class.forName("sun.misc.Unsafe");
            Field theUnsafe =
                    unsafeClass.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            Object unsafe = theUnsafe.get(null);
            Method allocate = unsafeClass.getMethod(
                    "allocateInstance", Class.class);
            return allocate.invoke(unsafe, cls);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean setMapField(Object target,
            Map<String, Object> map) {
        for (Class<?> c = target.getClass(); c != null
                && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Map.class.isAssignableFrom(f.getType())
                        && !java.lang.reflect.Modifier.isStatic(
                                f.getModifiers())) {
                    try {
                        f.setAccessible(true);
                        f.set(target, map);
                        return true;
                    } catch (Throwable ignored) {
                        return false;
                    }
                }
            }
        }
        return false;
    }

    // ---------- shared helpers ----------

    private static void noteAlive() {
        if (!aliveLogged) {
            aliveLogged = true;
            ErrorLog.log("red", "interceptor de red activo");
        }
    }

    private static boolean isInteresting(String path) {
        return path.contains("checkout")
                || path.contains("coupon")
                || path.contains("/order/")
                || path.contains("popup")
                || path.contains("/pop/");
    }

    private static void logRoute(String path,
            Set<String> paramNames) {
        String line = paramNames == null || paramNames.isEmpty()
                ? path
                : path + " params=" + paramNames;
        synchronized (loggedRoutes) {
            if (!loggedRoutes.add(line)) return;
            if (loggedRoutes.size() > 80) loggedRoutes.clear();
        }
        // Route and parameter names only: never values.
        ErrorLog.log("red", "peticion " + line);
    }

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

    private static boolean hasStringField(Object target,
            String value) {
        for (Field f : allFields(target.getClass())) {
            if (f.getType() != String.class) continue;
            try {
                f.setAccessible(true);
                if (value.equals(f.get(target))) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static Object fieldValue(Object target, String name) {
        for (Class<?> c = target.getClass(); c != null
                && c != Object.class; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<?, ?> mapFieldOf(Object target) {
        for (Field f : allFields(target.getClass())) {
            if (!Map.class.isAssignableFrom(f.getType())) {
                continue;
            }
            try {
                f.setAccessible(true);
                Object v = f.get(target);
                if (v instanceof Map) return (Map<?, ?>) v;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** Parameter NAMES from the old-stack builder's maps.
     *  Header-shaped keys are skipped, values never read. */
    private static Set<String> paramNamesOf(Object builder) {
        Set<String> names = new TreeSet<>();
        for (Field f : allFields(builder.getClass())) {
            if (!Map.class.isAssignableFrom(f.getType())) {
                continue;
            }
            try {
                f.setAccessible(true);
                Object v = f.get(builder);
                if (!(v instanceof Map)) continue;
                for (Object k : ((Map<?, ?>) v).keySet()) {
                    String key = String.valueOf(k);
                    if (key.matches("[a-z][a-z0-9_]*")) {
                        names.add(key);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return names;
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
                int score = 0;
                for (String k : new String[]{"/checkout/",
                        "coupon", "/cart", "/order/", "popup",
                        "/pop/", "/user/", "/trade/", "/event/",
                        "/common/"}) {
                    if (path.contains(k)) score += 10;
                }
                if (path.endsWith(".html")
                        || path.endsWith(".png")
                        || path.endsWith(".jpg")
                        || path.endsWith(".js")) {
                    score -= 20;
                }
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
        if (!v.matches("/[A-Za-z0-9_\\-./]+")) return null;
        return v;
    }
}
