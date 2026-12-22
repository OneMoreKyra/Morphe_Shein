package app.kyra.patches.shein

import app.morphe.patcher.patch.patch
import app.kyra.patches.shared.Constants.COMPATIBILITY_SHEIN

@Suppress("unused")
val disablePromoPopupsPatch = patch(
    name = "Disable promo popups",
    description = "Blocks SHEIN promo/lure popups and widget promotion.",
    default = true
) {
    compatibleWith(COMPATIBILITY_SHEIN)
    extendWith("extensions/shein.mpe")
    execute {
        // TODO: inject extension hook at popup show entry once method
        // fingerprint is pinned from 15.0.1 method dump.
    }
}
