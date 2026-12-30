package app.kyra.patches.shein

import app.kyra.patches.shared.Constants.COMPATIBILITY_SHEIN
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch
import org.w3c.dom.Element

internal const val EXTENSION_CLASS = "Lapp/kyra/extension/shein/SheinExtension;"

// Feature bits, must match SheinExtension.FEATURE_* in the extension.
internal const val FEATURE_PROMO_POPUPS = 1
internal const val FEATURE_COUPONS = 2
internal const val FEATURE_DAILY_REWARDS = 4
internal const val FEATURE_REWARD_WIDGET_POPUPS = 8
internal const val FEATURE_CLEANER_HOME = 16
internal const val FEATURE_SETTINGS = 32
internal const val FEATURE_CUSTOMIZE = 64
internal const val FEATURE_HIDE_EMAIL_BANNER = 128
internal const val FEATURE_HIDE_PROMOTED = 256
// 512 was the dog nursery; the patch is no longer offered, so the bit
// stays reserved and unused to keep the other feature bits stable.
internal const val FEATURE_NO_TELEMETRY = 1024
internal const val FEATURE_CHECKOUT_EXIT = 2048
internal const val FEATURE_SHIPPING_INSURANCE_OFF = 4096
internal const val FEATURE_CART_PRICE_HISTORY = 8192
internal const val FEATURE_LINK_CLEANUP = 16384

// Internal patch, not shown in the patch list: merges the extension and
// starts it from the app's Application.onCreate.
internal val sheinExtensionPatch =
    patch {
        compatibleWith(COMPATIBILITY_SHEIN)

        extendWith("extensions/shein.mpe")

        execute {
            ApplicationOnCreateFingerprint.method.addInstructions(
                0,
                "invoke-static { p0 }, $EXTENSION_CLASS->init(Landroid/content/Context;)V",
            )

            // Two network stacks, verified in 15.0.1. Old stack
            // (RequestBuilder): route log plus cutting the home
            // popup through the handler's own error path, so it
            // is never requested. h only observes (it returns an
            // Observable); g can return early.
            val hook = "Lapp/kyra/extension/shein/NetworkHook;"
            RequestSendTypeFingerprint.method.addInstructions(
                0,
                """
                invoke-static { p0, p1, p2 }, $hook->onOldRequest(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Z
                move-result v0
                if-eqz v0, :morphe_continue
                return-void
                :morphe_continue
                """.trimIndent(),
            )
            RequestSendClassFingerprint.method.addInstructions(
                0,
                "invoke-static { p0, p1, p2 }, " +
                    "$hook->onOldRequestObserve(" +
                    "Ljava/lang/Object;Ljava/lang/Object;" +
                    "Ljava/lang/Object;)V",
            )

            // New stack (com.shein.http + UniversalCheckoutApi):
            // the checkout calculation is one JSON request to
            // /order/order/checkout. Capture the app's own
            // calculation function and its response so coupons
            // are tried by calling it and reading the answer,
            // log new-stack routes by name only, and rewrite
            // use_insurance in the body before it is sent.
            // Order creation (/order/add_order) never matches.
            CheckoutCalcFingerprint.method.addInstructions(
                0,
                "invoke-static { p0, p1, p2 }, " +
                    "$hook->onCheckoutCalc(Ljava/lang/Object;" +
                    "Ljava/lang/String;Ljava/lang/Object;)V",
            )
            CheckoutResponseFingerprint.method.addInstructions(
                0,
                "invoke-static { p0, p1 }, " +
                    "$hook->onCheckoutResponse(" +
                    "Ljava/lang/Object;Ljava/lang/Object;)V",
            )
            val pathHook =
                "invoke-static { p0 }, " +
                    "$hook->onNewStackPath(Ljava/lang/String;)V"
            HttpNoBodyPathFingerprint.method.addInstructions(
                0, pathHook,
            )
            HttpBodyPathFingerprint.method.addInstructions(
                0, pathHook,
            )
            HttpBodyPath2Fingerprint.method.addInstructions(
                0, pathHook,
            )
            HttpFormPathFingerprint.method.addInstructions(
                0, pathHook,
            )
            HttpJsonPathFingerprint.method.addInstructions(
                0, pathHook,
            )
            BodyParamSetFingerprint.method.addInstructions(
                0,
                """
                invoke-static { p1 }, $hook->rewriteCheckoutBody(Ljava/lang/String;)Ljava/lang/String;
                move-result-object p1
                """.trimIndent(),
            )
        }
    }

// Patcher sections. Every patch belongs to exactly one section,
// and new features go in the section that matches what they do:
// settings, popups, coupons/rewards, Customization (how the
// screens look), cart/checkout, or Privacy (tracking).
internal const val SECTION_SETTINGS = "00 \u00b7 Settings"
internal const val SECTION_POPUPS = "01 \u00b7 Popups and cleanup"
internal const val SECTION_COUPONS = "02 \u00b7 Coupons and rewards"
internal const val SECTION_CUSTOMIZATION = "03 \u00b7 Customization"
internal const val SECTION_CART = "04 \u00b7 Cart and checkout"
internal const val SECTION_PRIVACY = "05 \u00b7 Privacy"

/** A user-visible feature patch that only switches its feature on. */
internal fun featurePatch(
    name: String,
    description: String,
    feature: Int,
    category: String,
    default: Boolean = true,
) = patch(
    name = name,
    description = description,
    default = default,
) {
    category(category)

    compatibleWith(COMPATIBILITY_SHEIN)

    dependsOn(sheinExtensionPatch)

    execute {
        ApplicationOnCreateFingerprint.method.addInstructions(
            0,
            """
            const/16 v0, $feature
            invoke-static { v0 }, $EXTENSION_CLASS->enableFeature(I)V
            """.trimIndent(),
        )
    }
}

@Suppress("unused")
val automaticCouponsPatch =
    featurePatch(
        name = "Automatic coupons",
        description =
            "When you open checkout, the available codes are tried " +
                "for you right there in the checkout, each one " +
                "shown live with its result, and the one that " +
                "saves you the most is kept. You can also add " +
                "your own codes.",
        feature = FEATURE_COUPONS,
        category = SECTION_COUPONS,
    )

@Suppress("unused")
val dailyRewardsPatch =
    featurePatch(
        name = "Daily rewards",
        description = "Claims the daily check-in, points and game rewards while you are on the rewards screen.",
        feature = FEATURE_DAILY_REWARDS,
        category = SECTION_COUPONS,
    )

@Suppress("unused")
val hideRewardWidgetPopupsPatch =
    featurePatch(
        name = "Hide reward and widget popups",
        description =
            "Skips the \"you earned points\" and \"add our widget\" " +
                "popups and the floating offers. Same as the " +
                "previous one: SHEIN actively adds new popups and " +
                "I have not found a way to block only the " +
                "advertising globally yet.",
        feature = FEATURE_REWARD_WIDGET_POPUPS,
        category = SECTION_POPUPS,
    )

@Suppress("unused")
val cleanerHomePatch =
    featurePatch(
        name = "Cleaner home screen",
        description = "Hides promotional banners and floating offers on the home screen.",
        feature = FEATURE_CLEANER_HOME,
        category = SECTION_CUSTOMIZATION,
    )

@Suppress("unused")
val customizeHomeProfilePatch =
    featurePatch(
        name = "Customize home and profile",
        description =
            "Hide and reorder the sections of your home and profile screens, or single buttons " +
                "inside them, editing on a real capture of your own app.",
        feature = FEATURE_CUSTOMIZE,
        category = SECTION_CUSTOMIZATION,
        default = false,
    )

@Suppress("unused")
val hideEmailBannerPatch =
    featurePatch(
        name = "Hide link-your-email banner",
        description = "Hides the banner at the top that asks you to link or verify your email or phone for points and promotions.",
        feature = FEATURE_HIDE_EMAIL_BANNER,
        category = SECTION_CUSTOMIZATION,
    )

@Suppress("unused")
val hidePromotedProductsPatch =
    featurePatch(
        name = "Hide promoted products",
        description =
            "Hides the promoted products under your profile shortcuts and sponsored rows on the " +
                "home screen. Your searches are not touched.",
        feature = FEATURE_HIDE_PROMOTED,
        category = SECTION_CUSTOMIZATION,
    )

@Suppress("unused")
val noTelemetryPatch =
    featurePatch(
        name = "No telemetry",
        description =
            "Stops third-party tracking inside the app (Google, Meta and " +
                "AppsFlyer statistics and advertising). Your account, " +
                "orders and payment are not touched.",
        feature = FEATURE_NO_TELEMETRY,
        category = SECTION_PRIVACY,
    )

@Suppress("unused")
val linkCleanupPatch =
    patch(
        name = "Link cleanup",
        description =
            "Copies only the product link, without all the extra " +
                "information, and the link is the general product " +
                "link, not the shortened link SHEIN generates to " +
                "track you.",
        default = true,
    ) {
        category(SECTION_PRIVACY)

        compatibleWith(COMPATIBILITY_SHEIN)

        dependsOn(sheinExtensionPatch)

        execute {
            ApplicationOnCreateFingerprint.method.addInstructions(
                0,
                """
                const/16 v0, $FEATURE_LINK_CLEANUP
                invoke-static { v0 }, $EXTENSION_CLASS->enableFeature(I)V
                """.trimIndent(),
            )

            // The patch owns the product copy from the start:
            // when link cleanup is on, the extension writes the
            // clean link once and SHEIN's own copy never runs, so
            // the clipboard history never gets the promo text.
            // Off, SHEIN copies exactly as before.
            ShareCopyFingerprint.method.addInstructions(
                0,
                """
                invoke-static { p1, p2, p3 }, $EXTENSION_CLASS->handleShareCopy(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;)Z
                move-result v0
                if-eqz v0, :morphe_continue
                return-void
                :morphe_continue
                """.trimIndent(),
            )

            // Safety net for the generic copy util: only a
            // product share text is taken over, everything else
            // (coupons, orders) passes untouched.
            CopyTxtToClipboardFingerprint.method.addInstructions(
                0,
                """
                invoke-static { p0, p1 }, $EXTENSION_CLASS->handleClipboardCopy(Landroid/content/Context;Ljava/lang/String;)Z
                move-result v0
                if-eqz v0, :morphe_continue
                const/4 v0, 0x1
                return v0
                :morphe_continue
                """.trimIndent(),
            )
        }
    }

@Suppress("unused")
val checkoutExitPatch =
    featurePatch(
        name = "Leave checkout without the popup",
        description =
            "Leaving the checkout screen no longer pops up the " +
                "free-shipping message asking you to confirm again: " +
                "one back press and you are out, cart untouched.",
        feature = FEATURE_CHECKOUT_EXIT,
        category = SECTION_CART,
    )

@Suppress("unused")
val shippingInsuranceOffPatch =
    featurePatch(
        name = "Shipping protection off by default",
        description =
            "The paid shipping-protection extra starts unchecked " +
                "at checkout instead of pre-selected. Ticking it " +
                "yourself is respected.",
        feature = FEATURE_SHIPPING_INSURANCE_OFF,
        category = SECTION_CART,
    )

// Internal patch, not shown in the patch list: declares the mod
// components in the app manifest (settings screen, scheduled price
// tracking job/receiver). It is a dependency of every patch that
// needs those components, so unchecking in-app settings alone can
// no longer leave price tracking with no manifest entries.
internal val manifestPatch =
    patch {
        compatibleWith(COMPATIBILITY_SHEIN)

        execute {
            document("AndroidManifest.xml").use { document ->
                val application =
                    document
                        .getElementsByTagName("application")
                        .item(0) as Element
                val activity = document.createElement("activity")
                activity.setAttribute(
                    "android:name",
                    "app.kyra.extension.shein.SettingsActivity",
                )
                activity.setAttribute("android:exported", "false")
                activity.setAttribute(
                    "android:theme",
                    "@android:style/Theme.Material.Light.NoActionBar",
                )
                activity.setAttribute("android:configChanges", "orientation|screenSize")
                application.appendChild(activity)

                // Scheduled dog nursery: its own small activity,
                // an alarm/boot receiver and the permissions they
                // need (overlay + notifications are still granted
                // by the user in system settings).
                val dogActivity = document.createElement("activity")
                dogActivity.setAttribute(
                    "android:name",
                    "app.kyra.extension.shein.DogBackgroundActivity",
                )
                dogActivity.setAttribute("android:exported", "false")
                dogActivity.setAttribute(
                    "android:theme",
                    "@android:style/Theme.Material.Light.NoActionBar",
                )
                dogActivity.setAttribute("android:excludeFromRecents", "true")
                dogActivity.setAttribute(
                    "android:configChanges", "orientation|screenSize",
                )
                application.appendChild(dogActivity)

                val receiver = document.createElement("receiver")
                receiver.setAttribute(
                    "android:name",
                    "app.kyra.extension.shein.DogAlarmReceiver",
                )
                receiver.setAttribute("android:exported", "false")
                val filter = document.createElement("intent-filter")
                val boot = document.createElement("action")
                boot.setAttribute(
                    "android:name",
                    "android.intent.action.BOOT_COMPLETED",
                )
                filter.appendChild(boot)
                val alarm = document.createElement("action")
                alarm.setAttribute(
                    "android:name", "app.kyra.shein.DOG_ALARM",
                )
                filter.appendChild(alarm)
                receiver.appendChild(filter)
                application.appendChild(receiver)

                // Scheduled cart price tracking: background job
                // service and alarm/boot receiver. The check runs
                // with no UI; the activity below only remains so
                // notifications from older versions close quietly.
                val priceActivity = document.createElement("activity")
                priceActivity.setAttribute(
                    "android:name",
                    "app.kyra.extension.shein.PriceTrackActivity",
                )
                priceActivity.setAttribute("android:exported", "false")
                priceActivity.setAttribute(
                    "android:theme",
                    "@android:style/Theme.Material.Light.NoActionBar",
                )
                priceActivity.setAttribute(
                    "android:excludeFromRecents", "true",
                )
                priceActivity.setAttribute(
                    "android:configChanges", "orientation|screenSize",
                )
                application.appendChild(priceActivity)

                val priceReceiver = document.createElement("receiver")
                priceReceiver.setAttribute(
                    "android:name",
                    "app.kyra.extension.shein.PriceTrackReceiver",
                )
                priceReceiver.setAttribute("android:exported", "false")
                val priceFilter = document.createElement("intent-filter")
                val priceBoot = document.createElement("action")
                priceBoot.setAttribute(
                    "android:name",
                    "android.intent.action.BOOT_COMPLETED",
                )
                priceFilter.appendChild(priceBoot)
                val priceReplaced = document.createElement("action")
                priceReplaced.setAttribute(
                    "android:name",
                    "android.intent.action.MY_PACKAGE_REPLACED",
                )
                priceFilter.appendChild(priceReplaced)
                val priceAlarm = document.createElement("action")
                priceAlarm.setAttribute(
                    "android:name", "app.kyra.shein.PRICE_ALARM",
                )
                priceFilter.appendChild(priceAlarm)
                priceReceiver.appendChild(priceFilter)
                application.appendChild(priceReceiver)

                val priceJob = document.createElement("service")
                priceJob.setAttribute(
                    "android:name",
                    "app.kyra.extension.shein.PriceTrackJobService",
                )
                priceJob.setAttribute("android:exported", "true")
                priceJob.setAttribute(
                    "android:permission",
                    "android.permission.BIND_JOB_SERVICE",
                )
                application.appendChild(priceJob)

                val manifest = document.documentElement
                for (permission in listOf(
                    "android.permission.RECEIVE_BOOT_COMPLETED",
                    "android.permission.POST_NOTIFICATIONS",
                    "android.permission.SYSTEM_ALERT_WINDOW",
                )) {
                    val element =
                        document.createElement("uses-permission")
                    element.setAttribute("android:name", permission)
                    manifest.appendChild(element)
                }
            }
        }
    }

@Suppress("unused")
val cartPriceHistoryPatch =
    patch(
        name = "Cart price history",
        description =
            "Adds a price-history section to your cart: a chart " +
                "and statistics for each item, stored only on " +
                "your phone from the day you install it.",
        default = true,
    ) {
        category(SECTION_CART)

        compatibleWith(COMPATIBILITY_SHEIN)

        // The scheduled background check needs its job service
        // and receiver declared, even if in-app settings is
        // unchecked.
        dependsOn(sheinExtensionPatch, manifestPatch)

        execute {
            ApplicationOnCreateFingerprint.method.addInstructions(
                0,
                """
                const/16 v0, $FEATURE_CART_PRICE_HISTORY
                invoke-static { v0 }, $EXTENSION_CLASS->enableFeature(I)V
                """.trimIndent(),
            )
        }
    }

@Suppress("unused")
val inAppSettingsPatch =
    patch(
        name = "In-app settings",
        description =
            "Adds a Morphe SHEIN entry on the settings screen that opens the mod settings " +
                "to turn each feature on or off without re-patching.",
        default = true,
    ) {
        category(SECTION_SETTINGS)

        compatibleWith(COMPATIBILITY_SHEIN)

        dependsOn(sheinExtensionPatch, manifestPatch)

        execute {
            ApplicationOnCreateFingerprint.method.addInstructions(
                0,
                """
                const/16 v0, $FEATURE_SETTINGS
                invoke-static { v0 }, $EXTENSION_CLASS->enableFeature(I)V
                """.trimIndent(),
            )
        }
    }
