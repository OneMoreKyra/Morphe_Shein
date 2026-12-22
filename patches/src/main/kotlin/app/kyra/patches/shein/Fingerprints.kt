package app.kyra.patches.shein

import app.morphe.patcher.Fingerprint

// Classes verified present in SHEIN 15.0.1 (2851) base.apk dex:
// com/shein/pop/*, com/shein/cart/manager/CartLureBubbleHandler,
// com/zzkko/bussiness/checkout/dialog/ApplyCouponCodeDialog.
// Method-level fingerprints still need jadx/dexdump method dump to pin
// exact show/prepare signatures before first build; do not guess them.
object CartLureBubbleFingerprint : Fingerprint(
    definingClass = "Lcom/shein/cart/manager/CartLureBubbleHandler;"
)

object ApplyCouponDialogFingerprint : Fingerprint(
    definingClass = "Lcom/zzkko/bussiness/checkout/dialog/ApplyCouponCodeDialog;"
)
