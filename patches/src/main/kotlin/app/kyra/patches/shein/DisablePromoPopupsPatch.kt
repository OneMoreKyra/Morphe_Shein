package app.kyra.patches.shein

import app.kyra.patches.shared.Constants.COMPATIBILITY_SHEIN
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch

@Suppress("unused")
val disablePromoPopupsPatch =
    patch(
        name = "Disable promo popups",
        description =
            "Blocks promotional popups so they do not interrupt " +
                "shopping. Some popups still show up because of " +
                "how SHEIN handles them; I am actively working " +
                "on them.",
        default = true,
    ) {
        category(SECTION_POPUPS)

        compatibleWith(COMPATIBILITY_SHEIN)

        dependsOn(sheinExtensionPatch)

        execute {
            ApplicationOnCreateFingerprint.method.addInstructions(
                0,
                """
                const/16 v0, $FEATURE_PROMO_POPUPS
                invoke-static { v0 }, $EXTENSION_CLASS->enableFeature(I)V
                """.trimIndent(),
            )

            // Return early only while the feature is on, so it can be turned
            // off again from the in-app settings without re-patching.
            val check =
                """
                invoke-static {}, $EXTENSION_CLASS->shouldBlockPromoPopup()Z
                move-result v0
                if-eqz v0, :morphe_continue
                return-void
                :morphe_continue
                """.trimIndent()
            ShowPopFingerprint.method.addInstructions(0, check)
            InternalShowPopFingerprint.method.addInstructions(0, check)
            ShowPopByManualFingerprint.method.addInstructions(0, check)
            // Final show() of the pop engine: catches popups built
            // directly, bypassing the PopPageData entry points above.
            PopupHelperShowFingerprint.method.addInstructions(0, check)
        }
    }
