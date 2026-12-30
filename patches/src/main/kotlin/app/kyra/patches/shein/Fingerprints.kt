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
// RequestBuilder.h/g are the send entry points every request
// built by the app goes through (f delegates to g). Hooking
// here sees the route and parameters before the app sends,
// like rewriting request data at the setter in other bundles.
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
