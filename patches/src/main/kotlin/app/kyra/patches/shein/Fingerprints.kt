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
    parameters = listOf(
        "Landroid/app/Activity;",
        "[Lcom/shein/pop/model/PopTriggerType;",
        "Landroidx/fragment/app/Fragment;",
        "Lcom/shein/pop/core/PopProcessController;"
    )
)

object InternalShowPopFingerprint : Fingerprint(
    definingClass = "Lcom/shein/pop/model/PopPageData;",
    name = "internalShowPop",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "Landroid/app/Activity;",
        "Lcom/shein/pop/model/PopContentData;",
        "Landroidx/fragment/app/Fragment;",
        "Lcom/shein/pop/core/PopProcessController;"
    )
)

object ShowPopByManualFingerprint : Fingerprint(
    definingClass = "Lcom/shein/pop/model/PopPageData;",
    name = "showPopByManual",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "Landroid/app/Activity;",
        "Landroidx/fragment/app/Fragment;",
        "Lcom/shein/pop/core/PopProcessController;"
    )
)
