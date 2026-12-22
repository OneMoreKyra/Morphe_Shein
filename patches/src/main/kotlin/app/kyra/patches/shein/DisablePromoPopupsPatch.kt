package app.kyra.patches.shein

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.kyra.patches.shared.Constants.COMPATIBILITY_SHEIN

@Suppress("unused")
val disablePromoPopupsPatch = patch(
    name = "Disable promo popups",
    description = "Blocks promotional popups so they do not interrupt shopping.",
    default = true
) {
    compatibleWith(COMPATIBILITY_SHEIN)

    execute {
        ShowPopFingerprint.method.addInstructions(0, "return-void")
        InternalShowPopFingerprint.method.addInstructions(0, "return-void")
        ShowPopByManualFingerprint.method.addInstructions(0, "return-void")
    }
}
