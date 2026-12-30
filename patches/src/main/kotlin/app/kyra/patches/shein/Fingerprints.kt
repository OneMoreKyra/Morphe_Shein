package app.kyra.patches.shein

import app.morphe.patcher.Fingerprint
import com.android.tools.smali.dexlib2.AccessFlags

// Verified against SHEIN 15.0.1 (2851) base.apk, classes2.dex:
// PopPageData.showPop / internalShowPop / showPopByManual are the
// public final entry points that display promotional popups.
object ShowPopFingerprint : Fingerprint(
    definingClass = "Lcom/shein/pop/model/PopPageData;",
    name = "showPop",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters =
        listOf(
            "Landroid/app/Activity;",
            "[Lcom/shein/pop/model/PopTriggerType;",
            "Landroidx/fragment/app/Fragment;",
            "Lcom/shein/pop/core/PopProcessController;",
        ),
)

object InternalShowPopFingerprint : Fingerprint(
    definingClass = "Lcom/shein/pop/model/PopPageData;",
    name = "internalShowPop",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters =
        listOf(
            "Landroid/app/Activity;",
            "Lcom/shein/pop/model/PopContentData;",
            "Landroidx/fragment/app/Fragment;",
            "Lcom/shein/pop/core/PopProcessController;",
        ),
)

object ShowPopByManualFingerprint : Fingerprint(
    definingClass = "Lcom/shein/pop/model/PopPageData;",
    name = "showPopByManual",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters =
        listOf(
            "Landroid/app/Activity;",
            "Landroidx/fragment/app/Fragment;",
            "Lcom/shein/pop/core/PopProcessController;",
        ),
)

// Verified against SHEIN 15.0.1 (2851) base.apk, classes2.dex:
// PopupHelper.c() is the final show() of the pop engine (it calls the
// dialog's show()), so blocking here also covers callers that build a
// popup directly instead of going through PopPageData.showPop.
object PopupHelperShowFingerprint : Fingerprint(
    definingClass = "Lcom/shein/pop/core/PopupHelper;",
    name = "c",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = emptyList(),
)

// Verified against SHEIN 15.0.1 (2851) base.apk, classes3.dex:
// the app's Application subclass. The class and method names are not
// obfuscated, which keeps this working across nearby app versions.
object ApplicationOnCreateFingerprint : Fingerprint(
    definingClass = "Lcom/zzkko/app/ZzkkoApplication;",
    name = "onCreate",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = emptyList(),
)

// Verified against SHEIN 15.0.1 (2851) base.apk, classes5.dex:
// SUIShareDialog.G8 is the single product-copy site; it builds
// title + description + shareUrl and writes it to the clipboard.
object ShareCopyFingerprint : Fingerprint(
    definingClass = "Lcom/zzkko/bussiness/share/SUIShareDialog;",
    name = "G8",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters =
        listOf(
            "Lcom/zzkko/bussiness/share/domain/ShareServiceInfo;",
            "Ljava/lang/String;",
            "Ljava/lang/String;",
        ),
)

// Verified against SHEIN 15.0.1 (2851) base.apk, classes3.dex:
// the generic copy util other screens use (coupons, orders).
object CopyTxtToClipboardFingerprint : Fingerprint(
    definingClass = "Lcom/zzkko/base/util/PhoneUtil;",
    name = "copyTxtToClipboard",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Z",
    parameters =
        listOf(
            "Landroid/content/Context;",
            "Ljava/lang/String;",
        ),
)

// Verified against SHEIN 15.0.1 (2851) classes3.dex:
// RequestBuilder.h/g are the OLD stack's send entry points
// (f delegates to g). The new checkout does not go through
// here at all; this hook only logs old-stack routes and cuts
// /user/setting/home_popup through the handler's own error
// path (b(RequestError)) without sending it.
object RequestSendClassFingerprint : Fingerprint(
    definingClass = "Lcom/zzkko/base/network/base/RequestBuilder;",
    name = "h",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Lio/reactivex/internal/operators/observable/ObservableSubscribeOn;",
    parameters =
        listOf(
            "Ljava/lang/Class;",
            "Lcom/zzkko/base/network/api/NetworkResultHandler;",
        ),
)

object RequestSendTypeFingerprint : Fingerprint(
    definingClass = "Lcom/zzkko/base/network/base/RequestBuilder;",
    name = "g",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters =
        listOf(
            "Ljava/lang/reflect/Type;",
            "Lcom/zzkko/base/network/api/NetworkResultHandler;",
        ),
)

// Verified against SHEIN 15.0.1 (2851) base.apk, classes3.dex:
// the NEW checkout stack. UniversalCheckoutApi.c(trigger, params)
// is the app's own checkout-calculation function; it posts a JSON
// body to /order/order/checkout through com.shein.http. Applying
// a coupon repeats this same call ("ChooseCoupon" + coupon_list),
// and order creation is the separate UniversalAddOrderApi.d,
// which is never hooked.
object CheckoutCalcFingerprint : Fingerprint(
    definingClass =
        "Lcom/zzkko/business/new_checkout/request/UniversalCheckoutApi;",
    name = "c",
    accessFlags =
        listOf(
            AccessFlags.PUBLIC,
            AccessFlags.FINAL,
            AccessFlags.VARARGS,
        ),
    returnType = "V",
    parameters =
        listOf(
            "Ljava/lang/String;",
            "[Lcom/zzkko/business/new_checkout/arch/core/CheckoutRequestParams;",
        ),
)

// Verified against SHEIN 15.0.1 (2851) base.apk, classes3.dex:
// request/a.invoke is the response consumer of the checkout
// calculation (result bean on success, Throwable on error), so
// a tried coupon's saving is read from the response itself.
object CheckoutResponseFingerprint : Fingerprint(
    definingClass =
        "Lcom/zzkko/business/new_checkout/request/a;",
    name = "invoke",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;"),
)

// Verified against SHEIN 15.0.1 (2851) base.apk, classes2.dex:
// Http$Companion c/d/e/f/g create every new-stack request from
// its route; BodyParam.o(json, mediaType) then sets the JSON
// body before the app signs/sends it. Hooking both lets the
// checkout body be rewritten (use_insurance) and routes logged
// by name only. The route of /order/add_order never matches the
// checkout calculation, so order creation stays untouched.
object HttpNoBodyPathFingerprint : Fingerprint(
    definingClass = "Lcom/shein/http/application/Http\$Companion;",
    name = "c",
    accessFlags =
        listOf(
            AccessFlags.PUBLIC,
            AccessFlags.STATIC,
            AccessFlags.VARARGS,
        ),
    returnType =
        "Lcom/shein/http/application/wrapper/HttpNoBodyParam;",
    parameters = listOf("Ljava/lang/String;", "[Ljava/lang/Object;"),
)

object HttpBodyPathFingerprint : Fingerprint(
    definingClass = "Lcom/shein/http/application/Http\$Companion;",
    name = "d",
    accessFlags =
        listOf(
            AccessFlags.PUBLIC,
            AccessFlags.STATIC,
            AccessFlags.VARARGS,
        ),
    returnType =
        "Lcom/shein/http/application/wrapper/HttpBodyParam;",
    parameters = listOf("Ljava/lang/String;", "[Ljava/lang/Object;"),
)

object HttpBodyPath2Fingerprint : Fingerprint(
    definingClass = "Lcom/shein/http/application/Http\$Companion;",
    name = "e",
    accessFlags =
        listOf(
            AccessFlags.PUBLIC,
            AccessFlags.STATIC,
            AccessFlags.VARARGS,
        ),
    returnType =
        "Lcom/shein/http/application/wrapper/HttpBodyParam;",
    parameters = listOf("Ljava/lang/String;", "[Ljava/lang/Object;"),
)

object HttpFormPathFingerprint : Fingerprint(
    definingClass = "Lcom/shein/http/application/Http\$Companion;",
    name = "f",
    accessFlags =
        listOf(
            AccessFlags.PUBLIC,
            AccessFlags.STATIC,
            AccessFlags.VARARGS,
        ),
    returnType =
        "Lcom/shein/http/application/wrapper/HttpFormParam;",
    parameters = listOf("Ljava/lang/String;", "[Ljava/lang/Object;"),
)

object HttpJsonPathFingerprint : Fingerprint(
    definingClass = "Lcom/shein/http/application/Http\$Companion;",
    name = "g",
    accessFlags =
        listOf(
            AccessFlags.PUBLIC,
            AccessFlags.STATIC,
            AccessFlags.VARARGS,
        ),
    returnType =
        "Lcom/shein/http/application/wrapper/HttpJsonParam;",
    parameters = listOf("Ljava/lang/String;", "[Ljava/lang/Object;"),
)

object BodyParamSetFingerprint : Fingerprint(
    definingClass =
        "Lcom/shein/http/application/wrapper/param/protocol/BodyParam;",
    name = "o",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters =
        listOf("Ljava/lang/String;", "Lokhttp3/MediaType;"),
)
