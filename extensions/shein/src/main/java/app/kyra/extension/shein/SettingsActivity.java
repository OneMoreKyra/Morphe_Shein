package app.kyra.extension.shein;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Full-screen mod settings, styled like SHEIN's own settings: white header
 * with a back arrow, light grey background, white rounded cards and the
 * SHEIN pink accent on the switches and the save button. Organized in
 * sections (the same six sections as the patcher) with a
 * tab bar instead of one
 * long scroll; the Toasts section has a switch per kind of status
 * message, under the master "show toast as status" switch (toasts are
 * off by default). Each feature row carries a small sub-line with a
 * real image from SHEIN itself and a short note on which part of the
 * app that feature affects.
 *
 * Declared in the patched app's manifest by the In-app settings patch and
 * opened from the "Morphe SHEIN" entry on SHEIN's settings screen.
 * Changes are saved in the app preferences and apply right away.
 */
@SuppressWarnings("unused")
public final class SettingsActivity extends Activity {

    private static final int PINK = 0xFFE91E63;
    private static final int BACKGROUND = 0xFFF7F7F7;
    private static final int TEXT = 0xFF222222;
    private static final int TEXT_MUTED = 0xFF888888;
    private static final int DIVIDER = 0xFFF0F0F0;

    private float density;
    private Switch lastToggleSwitch;
    private final java.util.List<TextView> tabLabels = new java.util.ArrayList<>();
    private final java.util.List<View> tabChips = new java.util.ArrayList<>();
    private final java.util.List<LinearLayout> sections = new java.util.ArrayList<>();
    private TextView errorLogText;

    private int dp(float value) {
        return (int) (value * density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        density = getResources().getDisplayMetrics().density;

        // Same activity, editor mode: customize home/profile on a real
        // capture of the user's own app. Reusing this activity avoids
        // declaring a new one in the patched manifest.
        String customizeScreen = getIntent() != null
                ? getIntent().getStringExtra("customizeScreen") : null;
        if (customizeScreen != null) {
            buildEditor(customizeScreen);
            return;
        }
        if (getIntent() != null && getIntent().getBooleanExtra(
                "priceTrackSettings", false)) {
            buildPriceTrackSettings();
            return;
        }

        Window window = getWindow();
        window.setStatusBarColor(Color.WHITE);
        window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BACKGROUND);
        root.addView(header());

        int features = SheinExtension.featuresMask();
        boolean hasCoupons = (features & SheinExtension.FEATURE_COUPONS) != 0;

        // Section tab bar, same sections and order as the patcher:
        // 00 Settings, 01 Popups and cleanup, 02 Coupons and rewards,
        // 03 Customization, 04 Cart and checkout, 05 Privacy. Labels
        // follow the phone language; horizontally scrollable.
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.setBackgroundColor(Color.WHITE);
        tabScroll.setElevation(dp(1));
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackgroundColor(Color.WHITE);
        tabBar.setPadding(dp(12), dp(10), dp(12), dp(10));
        tabScroll.addView(tabBar, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(tabScroll);
        addTab(tabBar, SheinExtension.t("Ajustes", "Settings"));
        addTab(tabBar, SheinExtension.t("Popups y limpieza",
                "Popups and cleanup"));
        addTab(tabBar, SheinExtension.t("Cupones y recompensas",
                "Coupons and rewards"));
        addTab(tabBar, SheinExtension.t("Personalizaci\u00f3n",
                "Customization"));
        addTab(tabBar, SheinExtension.t("Carrito y pago",
                "Cart and checkout"));
        addTab(tabBar, SheinExtension.t("Privacidad",
                "Privacy"));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(16), dp(16), dp(24));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout settingsSection = section(content);
        LinearLayout popupsSection = section(content);
        LinearLayout couponsRewardsSection = section(content);
        LinearLayout customizationSection = section(content);
        LinearLayout cartSection = section(content);
        LinearLayout privacySection = section(content);

        // One card per patcher section; every switch lives in the
        // section its patch belongs to. Saved keys are unchanged.
        LinearLayout popupsCard = card(popupsSection,
                SheinExtension.t("Popups y limpieza",
                        "Popups and cleanup"));
        LinearLayout customizationCard = card(customizationSection,
                SheinExtension.t("Personalizaci\u00f3n",
                        "Customization"));
        LinearLayout cartCard = card(cartSection,
                SheinExtension.t("Carrito y pago",
                        "Cart and checkout"));
        LinearLayout privacyCard = card(privacySection,
                SheinExtension.t("Privacidad",
                        "Privacy"));
        LinearLayout featuresCard = popupsCard;
        boolean first = true;
        if ((features & SheinExtension.FEATURE_PROMO_POPUPS) != 0) {
            first = featureToggleRow(featuresCard, first,
                    SheinExtension.t("Sin popups promocionales", "Disable promo popups"),
                    "promoPopups",
                    SheinExtension.t(
                            "Afecta a los anuncios y ofertas que saltan en pantalla al abrir la app o al comprar.",
                            "Affects the ads and offers that pop up when you open the app or while shopping."),
                    "sui_icon_activity", "sui_icon_flashsale",
                    "sui_img_exclusiveoffer_16px");
        }
        boolean hasCustomize =
                (features & SheinExtension.FEATURE_CUSTOMIZE) != 0;
        featuresCard = customizationCard;
        first = true;
        if ((features & SheinExtension.FEATURE_CLEANER_HOME) != 0
                || hasCustomize) {
            first = featureToggleRowWithCustomize(featuresCard, first,
                    SheinExtension.t("Inicio más limpio", "Cleaner home screen"),
                    "cleanerHome",
                    SheinExtension.t(
                            "Afecta a la pantalla de inicio: oculta los banners promocionales y las ofertas flotantes. Con Personalizar eliges qué secciones se ven y en qué orden.",
                            "Affects the home screen: hides promotional banners and floating offers. With Customize you choose which sections show and in what order."),
                    hasCustomize ? LayoutCustomizer.SCREEN_HOME : null,
                    "sui_icon_home_s", "ic_widget_flash_super_deal");
        }
        if (hasCustomize) {
            first = featureToggleRowWithCustomize(featuresCard, first,
                    SheinExtension.t("Perfil a tu gusto", "Profile your way"),
                    "profileCustom",
                    SheinExtension.t(
                            "Afecta a tu pantalla de perfil (Yo): oculta y reordena sus secciones a tu gusto, sobre una captura real de tu app.",
                            "Affects your profile screen (Me): hide and reorder its sections your way, on a real capture of your app."),
                    LayoutCustomizer.SCREEN_PROFILE,
                    "sui_icon_me_2xs_fill", "ico_default_avatar",
                    "ic_kids_profile");
        }
        if (hasCustomize) {
            LinearLayout warnRow = new LinearLayout(this);
            warnRow.setOrientation(LinearLayout.VERTICAL);
            warnRow.setPadding(dp(16), 0, dp(16), dp(12));
            warnRow.addView(warning(SheinExtension.t(
                    "Inestable: «Perfil a tu gusto», el aviso de correo y los productos promocionados todav\u00eda est\u00e1n en pruebas. Tu perfil puede verse raro, con huecos o secciones que vuelven seg\u00fan tu cuenta. Si pasa, apaga estas opciones y vuelve a entrar a Yo.",
                    "Unstable: \u201cProfile your way\u201d, the email banner and promoted products are still being tested. Your profile may look odd, with gaps or sections coming back, depending on your account. If that happens, turn these options off and reopen Me.")));
            featuresCard.addView(warnRow);
        }
        featuresCard = privacyCard;
        first = true;
        if ((features & SheinExtension.FEATURE_NO_TELEMETRY) != 0) {
            first = featureToggleRow(featuresCard, first,
                    SheinExtension.t("Sin telemetr\u00eda", "No telemetry"),
                    "noTelemetry",
                    SheinExtension.t(
                            "Detiene el rastreo de terceros dentro de la app (estad\u00edsticas y publicidad de Google, Meta y AppsFlyer). No toca tu cuenta, tus pedidos ni el pago. SHEIN a\u00fan puede ver tu actividad en sus servidores cuando usas tu cuenta. Viene activado.",
                            "Stops third-party tracking inside the app (Google, Meta and AppsFlyer statistics and advertising). It does not touch your account, orders or payment. SHEIN can still see your activity on its servers when you use your account. It is on by default."),
                    true,
                    "sui_icon_activity", "sui_icon_flashsale");
        }
        if ((features & SheinExtension.FEATURE_LINK_CLEANUP) != 0) {
            first = featureToggleRow(featuresCard, first,
                    SheinExtension.t("Limpieza de links", "Link cleanup"),
                    "linkCleanup",
                    SheinExtension.t(
                            "Al copiar un producto se copia \u00fanicamente el enlace general del producto, sin el t\u00edtulo, sin el texto promocional y sin el enlace acortado de rastreo. Viene activado.",
                            "Copying a product copies only the general product link, without the title, the promotional text or the shortened tracking link. It is on by default."),
                    true,
                    "sui_icon_activity", "sui_icon_flashsale");
        }
        featuresCard = cartCard;
        first = true;
        if ((features & SheinExtension.FEATURE_CHECKOUT_EXIT) != 0) {
            first = featureToggleRow(featuresCard, first,
                    SheinExtension.t("Salir del pago sin popup",
                            "Leave checkout without the popup"),
                    "checkoutExitNoPopup",
                    SheinExtension.t(
                            "Al salir de la pantalla de pago ya no salta el aviso de env\u00edo gratis que te pide confirmar otra vez: sales con un solo atr\u00e1s. Tu carrito se queda como est\u00e1. Viene activado.",
                            "When you leave the checkout screen, the free-shipping message asking you to confirm again no longer pops up: one back press and you are out. Your cart stays as it is. It is on by default."),
                    true,
                    "sui_icon_activity", "sui_icon_flashsale");
        }
        if ((features & SheinExtension.FEATURE_SHIPPING_INSURANCE_OFF) != 0) {
            first = featureToggleRow(featuresCard, first,
                    SheinExtension.t("Responsabilidad de env\u00edo desactivada",
                            "Shipping protection off by default"),
                    "shippingInsuranceOff",
                    SheinExtension.t(
                            "Ese extra pagado de \u00abreembolso si tu paquete se pierde o da\u00f1a\u00bb viene desmarcado al pagar, en vez de venir marcado. Si t\u00fa lo marcas, se respeta. Viene activado.",
                            "That paid \u201crefund if your parcel is lost or damaged\u201d extra starts unchecked at checkout instead of pre-selected. If you tick it yourself, that is respected. It is on by default."),
                    true,
                    "sui_icon_activity", "sui_icon_flashsale");
        }
        if ((features & SheinExtension.FEATURE_CART_PRICE_HISTORY) != 0) {
            first = featureToggleRow(featuresCard, first,
                    SheinExtension.t("Historial de precios del carrito",
                            "Cart price history"),
                    "cartPriceHistory",
                    SheinExtension.t(
                            "Arriba en tu carrito aparece un bot\u00f3n \u00abHistorial\u00bb que abre la lista de tus productos, con los seleccionados arriba. Cada uno abre su propia p\u00e1gina con la gr\u00e1fica y las estad\u00edsticas de su precio: inicio, ahora, m\u00ednimo, m\u00e1ximo y porcentaje. Se guarda solo en tu tel\u00e9fono y empieza a registrar desde que instalas esta versi\u00f3n. Viene activado.",
                            "A \"History\" button at the top of your cart opens the list of your items, with the selected ones first. Each one opens its own page with a chart and statistics for its price: start, now, lowest, highest and percentage. It is stored only on your phone and starts recording when you install this version. It is on by default."),
                    true,
                    "sui_icon_flashsale", "sui_icon_activity");
        }
        featuresCard = customizationCard;
        first = false;
        if (hasCustomize
                || (features & SheinExtension.FEATURE_HIDE_EMAIL_BANNER) != 0) {
            first = featureToggleRow(featuresCard, first,
                    SheinExtension.t("Sin aviso de vincular correo",
                            "Hide link-your-email banner"),
                    "hideEmailBanner",
                    SheinExtension.t(
                            "Oculta el aviso de arriba que pide vincular o verificar tu correo o teléfono para darte puntos o promociones. Viene activado.",
                            "Hides the banner at the top that asks you to link or verify your email or phone for points and promotions. It is on by default."),
                    true,
                    "sui_icon_email", "sui_icon_me_email", "ic_email",
                    "ico_email");
        }
        if (hasCustomize
                || (features & SheinExtension.FEATURE_HIDE_PROMOTED) != 0) {
            first = featureToggleRow(featuresCard, first,
                    SheinExtension.t("Ocultar productos promocionados",
                            "Hide promoted products"),
                    "hidePromotedProducts",
                    SheinExtension.t(
                            "Oculta los productos promocionados de abajo en tu perfil y las filas patrocinadas del inicio. No toca tus búsquedas ni categorías. Viene desactivado.",
                            "Hides the promoted products under your profile shortcuts and sponsored rows on home. Your searches and categories are not touched. It is off by default."),
                    false,
                    "sui_icon_flashsale", "ic_widget_flash_super_deal",
                    "sui_icon_activity");
        }


        // --- 02 Coupons and rewards ---
        // Automatic coupons, daily rewards and the (locked) dog
        // nursery, plus coupon codes and cooldown below. Same saved
        // keys and defaults as before.
        LinearLayout automationCard = card(couponsRewardsSection,
                SheinExtension.t("Cupones y recompensas",
                        "Coupons and rewards"));
        boolean autoFirst = true;
        if (hasCoupons) {
            autoFirst = featureToggleRow(automationCard, autoFirst,
                    SheinExtension.t("Cupones automáticos", "Automatic coupons"),
                    "coupons",
                    SheinExtension.t(
                            "Al entrar al checkout se prueban los códigos por ti, sin que tengas que abrir la página de cupones, y se queda el que más te ahorre.",
                            "When you open checkout, codes are tried for you, without you having to open the coupon page, and the one that saves you the most is kept."),
                    "sui_icon_coupon_discount", "sui_icon_coupon_orange",
                    "sui_icon_me_coupon");
        }
        if ((features & SheinExtension.FEATURE_DAILY_REWARDS) != 0) {
            autoFirst = featureToggleRow(automationCard, autoFirst,
                    SheinExtension.t("Recompensas diarias y juegos",
                            "Daily rewards and games"),
                    "dailyRewards",
                    SheinExtension.t(
                            "Afecta a la pantalla de puntos: la racha diaria, el registro diario y los juegos.",
                            "Affects the points screen: the daily streak, the daily check-in and the games."),
                    "sui_icon_home_check_in_gold", "ic_two_gold_coin",
                    "sui_icon_points_orange");
        }
        if ((features & SheinExtension.FEATURE_REWARD_WIDGET_POPUPS) != 0) {
            // This patch sits in 01 Popups and cleanup in the patcher.
            LinearLayout rewardsCard = automationCard;
            boolean rewardsFirst = autoFirst;
            automationCard = popupsCard;
            autoFirst = false;
            autoFirst = featureToggleRow(automationCard, autoFirst,
                    SheinExtension.t("Sin popups de recompensas ni widget",
                            "No reward or widget popups"),
                    "rewardWidgetPopups",
                    SheinExtension.t(
                            "La caja de regalo de la racha se reclama sola y el aviso para agregar el widget se cierra sin interrumpirte.",
                            "The streak gift box is claimed for you and the add-the-widget prompt is dismissed without interrupting you."),
                    "ic_gift_box", "sui_icon_me_free_gift",
                    "checkout_img_club_gift");
            automationCard = rewardsCard;
            autoFirst = rewardsFirst;
        }
        if ((features & SheinExtension.FEATURE_DOG_NURSERY) != 0) {
            // Dog nursery is fully disabled: switches stay off and
            // locked, with a visible message saying so.
            SheinExtension.setPref("dogNursery", false);
            SheinExtension.setPref("dogBackground", false);
            autoFirst = featureToggleRow(automationCard, autoFirst,
                    SheinExtension.t("Guarder\u00eda Canina autom\u00e1tica",
                            "Automatic dog nursery care"),
                    "dogNursery",
                    SheinExtension.t(
                            "Desactivada por completo: no cuida a tu perrito ni en primer plano ni en segundo plano, y no se puede activar.",
                            "Fully disabled: it does not look after your puppy in the foreground or the background, and it cannot be turned on."),
                    false,
                    "dog_heart_bubble", "feed_dog_cat_doudi",
                    "sui_icon_home_check_in_gold");
            lockLastToggle();
            autoFirst = featureToggleRow(automationCard, autoFirst,
                    SheinExtension.t(
                            "Guarder\u00eda en segundo plano",
                            "Dog nursery in the background"),
                    "dogBackground",
                    SheinExtension.t(
                            "Desactivada por completo: no hay sesiones programadas y cualquier alarma anterior se cancela.",
                            "Fully disabled: there are no scheduled runs and any earlier alarm is cancelled."),
                    false);
            lockLastToggle();
            LinearLayout dogWarn = new LinearLayout(this);
            dogWarn.setOrientation(LinearLayout.VERTICAL);
            dogWarn.setPadding(dp(16), 0, dp(16), dp(12));
            dogWarn.addView(warning(SheinExtension.t(
                    "Guarder\u00eda Canina desactivada: esta funci\u00f3n est\u00e1 apagada y bloqueada. No se ejecutar\u00e1 aunque abras la Guarder\u00eda.",
                    "Dog nursery disabled: this feature is off and locked. It will not run even if you open the nursery.")));
            automationCard.addView(dogWarn);
        }
        if ((features & SheinExtension.FEATURE_CART_PRICE_HISTORY) != 0) {
            // Price tracking sits in 04 Cart and checkout.
            LinearLayout rewardsCard2 = automationCard;
            boolean rewardsFirst2 = autoFirst;
            automationCard = cartCard;
            autoFirst = false;
            autoFirst = featureToggleRow(automationCard, autoFirst,
                    SheinExtension.t(
                            "Rastreo de precios en segundo plano",
                            "Background price tracking"),
                    "priceTrackBg",
                    SheinExtension.t(
                            "Revisa los precios de tu carrito solo, cada cierto tiempo, en segundo plano y sin abrir la app, y te avisa seg\u00fan elijas. No necesitas conceder ning\u00fan permiso especial. Tu tel\u00e9fono puede retrasarlo si SHEIN est\u00e1 restringida en bater\u00eda; revisa los ajustes de bater\u00eda de tu tel\u00e9fono si pasa.",
                            "Checks your cart prices by itself, every so often, in the background without opening the app, and notifies you as you choose. You do not need to grant any special permission. Your phone may delay it if SHEIN is restricted in your battery settings; check your phone battery settings if that happens."),
                    false);
            LinearLayout priceBtnRow = new LinearLayout(this);
            priceBtnRow.setOrientation(LinearLayout.HORIZONTAL);
            priceBtnRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            priceBtnRow.setPadding(dp(16), 0, dp(16), dp(12));
            TextView priceBtn = new TextView(this);
            priceBtn.setText(SheinExtension.t(
                    "Personalizar rastreo  \u203a",
                    "Customize tracking  \u203a"));
            priceBtn.setTextSize(14);
            priceBtn.setTypeface(Typeface.DEFAULT_BOLD);
            priceBtn.setTextColor(PINK);
            priceBtn.setGravity(Gravity.CENTER);
            priceBtn.setPadding(dp(16), dp(8), dp(16), dp(8));
            GradientDrawable priceBtnBg = new GradientDrawable();
            priceBtnBg.setColor(0xFFFFF0F5);
            priceBtnBg.setCornerRadius(dp(20));
            priceBtnBg.setStroke(dp(1), PINK);
            priceBtn.setBackground(priceBtnBg);
            priceBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Intent intent = new Intent(
                            SettingsActivity.this, SettingsActivity.class);
                    intent.putExtra("priceTrackSettings", true);
                    startActivity(intent);
                }
            });
            priceBtnRow.addView(priceBtn);
            automationCard.addView(priceBtnRow);
            automationCard = rewardsCard2;
            autoFirst = rewardsFirst2;
        }
        LinearLayout soonCard = card(couponsRewardsSection,
                SheinExtension.t("Próximas automatizaciones",
                        "More automation coming"));
        soonCard.addView(note(SheinExtension.t(
                "Aquí irán apareciendo las próximas funciones que actúan por ti, cada una con su interruptor.",
                "Upcoming features that act for you will appear here, each with its own switch.")));

        // --- 00 Settings: status toasts and the error log ---
        LinearLayout masterCard = card(settingsSection,
                SheinExtension.t("Estado", "Status"));
        toggleRow(masterCard, true,
                SheinExtension.t("Mostrar toast como status", "Show toast as status"),
                "showToastStatus", false);
        masterCard.addView(note(SheinExtension.t(
                "Interruptor general: desactivado, el mod trabaja en silencio y no se muestra ningún aviso. Viene desactivado por defecto.",
                "Master switch: off, the mod works silently and no message is shown. It is off by default.")));

        LinearLayout toastCard = card(settingsSection,
                SheinExtension.t("Avisos individuales", "Individual messages"));
        boolean toastFirst = true;
        if ((features & SheinExtension.FEATURE_PROMO_POPUPS) != 0) {
            toastFirst = toggleRow(toastCard, toastFirst,
                    SheinExtension.t("Popup promocional omitido", "Promo popup skipped"),
                    SheinExtension.TOAST_PROMO_POPUP, false);
        }
        if (hasCoupons) {
            toastFirst = toggleRow(toastCard, toastFirst,
                    SheinExtension.t("Cupón probado", "Coupon being tried"),
                    SheinExtension.TOAST_COUPON_TRYING, false);
            toastFirst = toggleRow(toastCard, toastFirst,
                    SheinExtension.t("Mejor cupón aplicado", "Best coupon applied"),
                    SheinExtension.TOAST_COUPON_BEST, false);
        }
        if ((features & (SheinExtension.FEATURE_DAILY_REWARDS
                | SheinExtension.FEATURE_REWARD_WIDGET_POPUPS)) != 0) {
            toastFirst = toggleRow(toastCard, toastFirst,
                    SheinExtension.t("Recompensa o juego reclamado",
                            "Reward or game claimed"),
                    SheinExtension.TOAST_REWARD_CLAIMED, false);
        }
        if ((features & SheinExtension.FEATURE_DAILY_REWARDS) != 0) {
            toastFirst = toggleRow(toastCard, toastFirst,
                    SheinExtension.t("Buscando recompensas al abrir",
                            "Looking for rewards on open"),
                    SheinExtension.TOAST_GAMES_SEARCHING, false);
        }
        if ((features & SheinExtension.FEATURE_REWARD_WIDGET_POPUPS) != 0) {
            toastFirst = toggleRow(toastCard, toastFirst,
                    SheinExtension.t("Popup de recompensa o widget oculto",
                            "Reward or widget popup hidden"),
                    SheinExtension.TOAST_REWARD_WIDGET_POPUP, false);
        }
        if ((features & SheinExtension.FEATURE_DOG_NURSERY) != 0) {
            toggleRow(toastCard, toastFirst,
                    SheinExtension.t("Guarder\u00eda Canina (desactivada)",
                            "Dog nursery (disabled)"),
                    SheinExtension.TOAST_DOG_NURSERY, false);
            lockLastToggle();
        }
        toastCard.addView(note(SheinExtension.t(
                "Cada aviso se puede activar o desactivar por separado. Vienen desactivados por defecto.",
                "Each message can be turned on or off on its own. They are off by default.")));

        if (hasCoupons) {
            LinearLayout codesCard = card(couponsRewardsSection,
                    SheinExtension.t("Tus códigos de cupón", "Your coupon codes"));
            final EditText codes = new EditText(this);
            codes.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
            codes.setHint(SheinExtension.t(
                    "Opcional, separados por espacios",
                    "Optional, space separated"));
            codes.setText(SheinExtension.userCodes());
            codes.setTextSize(15);
            codes.setTextColor(TEXT);
            codes.setHintTextColor(TEXT_MUTED);
            codes.setPadding(dp(14), dp(12), dp(14), dp(12));
            GradientDrawable fieldBg = new GradientDrawable();
            fieldBg.setColor(BACKGROUND);
            fieldBg.setCornerRadius(dp(10));
            fieldBg.setStroke(dp(1), 0xFFE5E5E5);
            codes.setBackground(fieldBg);
            LinearLayout.LayoutParams codesLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            codesLp.setMargins(dp(16), dp(4), dp(16), dp(12));
            codes.setLayoutParams(codesLp);
            codesCard.addView(codes);

            TextView save = new TextView(this);
            save.setText(SheinExtension.t("Guardar códigos", "Save codes"));
            save.setTextColor(Color.WHITE);
            save.setTextSize(15);
            save.setTypeface(Typeface.DEFAULT_BOLD);
            save.setGravity(Gravity.CENTER);
            save.setPadding(dp(16), dp(12), dp(16), dp(12));
            GradientDrawable saveBg = new GradientDrawable();
            saveBg.setColor(PINK);
            saveBg.setCornerRadius(dp(24));
            save.setBackground(saveBg);
            LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            saveLp.setMargins(dp(16), 0, dp(16), dp(16));
            save.setLayoutParams(saveLp);
            save.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    SheinExtension.saveUserCodes(codes.getText().toString().trim());
                    SheinExtension.toast(SheinExtension.t(
                            "Códigos guardados", "Codes saved"), false);
                }
            });
            codesCard.addView(save);
            codesCard.addView(note(SheinExtension.t(
                    "Se prueban junto con los demás al entrar al checkout.",
                    "They are tried together with the rest when you open checkout.")));

            // Cooldown between automatic coupon runs, with its warning
            // shown before the controls, not hidden behind them.
            LinearLayout cooldownCard = card(couponsRewardsSection,
                    SheinExtension.t("Enfriamiento entre pruebas",
                            "Cooldown between tries"));
            cooldownCard.addView(warning(SheinExtension.t(
                    "⚠ Advertencia: probar cupones muy seguido puede hacer que SHEIN limite o marque tu cuenta. Desactivar el enfriamiento o bajarlo es bajo tu responsabilidad.",
                    "⚠ Warning: trying coupons too often can make SHEIN limit or flag your account. Turning the cooldown off or lowering it is at your own risk.")));
            toggleRow(cooldownCard, true,
                    SheinExtension.t("Usar enfriamiento", "Use cooldown"),
                    "couponCooldownEnabled");
            final Switch cooldownSwitch = lastToggleSwitch;

            TextView minutesLabel = new TextView(this);
            minutesLabel.setText(SheinExtension.t(
                    "Minutos de enfriamiento (0 = sin enfriamiento)",
                    "Cooldown minutes (0 = no cooldown)"));
            minutesLabel.setTextSize(15);
            minutesLabel.setTextColor(TEXT);
            minutesLabel.setPadding(dp(16), dp(12), dp(16), dp(4));
            cooldownCard.addView(minutesLabel);

            final EditText minutes = new EditText(this);
            minutes.setInputType(InputType.TYPE_CLASS_NUMBER);
            minutes.setText(String.valueOf(
                    SheinExtension.savedCouponCooldownMinutes()));
            minutes.setTextSize(15);
            minutes.setTextColor(TEXT);
            minutes.setPadding(dp(14), dp(12), dp(14), dp(12));
            GradientDrawable minutesBg = new GradientDrawable();
            minutesBg.setColor(BACKGROUND);
            minutesBg.setCornerRadius(dp(10));
            minutesBg.setStroke(dp(1), 0xFFE5E5E5);
            minutes.setBackground(minutesBg);
            LinearLayout.LayoutParams minutesLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            minutesLp.setMargins(dp(16), dp(4), dp(16), dp(12));
            minutes.setLayoutParams(minutesLp);
            cooldownCard.addView(minutes);

            TextView saveCooldown = new TextView(this);
            saveCooldown.setText(SheinExtension.t(
                    "Guardar enfriamiento", "Save cooldown"));
            saveCooldown.setTextColor(Color.WHITE);
            saveCooldown.setTextSize(15);
            saveCooldown.setTypeface(Typeface.DEFAULT_BOLD);
            saveCooldown.setGravity(Gravity.CENTER);
            saveCooldown.setPadding(dp(16), dp(12), dp(16), dp(12));
            GradientDrawable saveCooldownBg = new GradientDrawable();
            saveCooldownBg.setColor(PINK);
            saveCooldownBg.setCornerRadius(dp(24));
            saveCooldown.setBackground(saveCooldownBg);
            LinearLayout.LayoutParams saveCooldownLp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            saveCooldownLp.setMargins(dp(16), 0, dp(16), dp(16));
            saveCooldown.setLayoutParams(saveCooldownLp);
            saveCooldown.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    int mins;
                    try {
                        mins = Integer.parseInt(
                                minutes.getText().toString().trim());
                    } catch (Throwable e) {
                        mins = 10;
                    }
                    mins = Math.max(0, Math.min(1440, mins));
                    minutes.setText(String.valueOf(mins));
                    boolean enabled = mins > 0 && cooldownSwitch != null
                            && cooldownSwitch.isChecked();
                    if (mins == 0 && cooldownSwitch != null) {
                        cooldownSwitch.setChecked(false);
                    }
                    SheinExtension.saveCouponCooldown(enabled, mins);
                    SheinExtension.toast(enabled
                            ? SheinExtension.t(
                                    "Enfriamiento guardado: " + mins + " min",
                                    "Cooldown saved: " + mins + " min")
                            : SheinExtension.t(
                                    "Enfriamiento desactivado",
                                    "Cooldown turned off"), false);
                }
            });
            cooldownCard.addView(saveCooldown);
            cooldownCard.addView(note(SheinExtension.t(
                    "Por defecto son 10 minutos. El cambio se aplica al momento.",
                    "Default is 10 minutes. The change applies right away.")));
        }

        buildErrorsSection(settingsSection);

        TextView footer = note(SheinExtension.t(
                "Los cambios se aplican al momento, sin reparchear.",
                "Changes apply right away, no re-patching needed."));
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(dp(16), dp(4), dp(16), 0);
        content.addView(footer);

        int initialTab = getIntent() != null
                ? getIntent().getIntExtra("initialTab", 0) : 0;
        selectTab(Math.max(0,
                Math.min(sections.size() - 1, initialTab)));
        setContentView(root);
    }


    /**
     * Errors tab: the local diagnostic log (last events, newest
     * first), a button to report on GitHub Issues, and copy/clear.
     * The log stays on the phone until the user pastes it somewhere.
     */
    private void buildErrorsSection(LinearLayout settingsSection) {
        LinearLayout card = card(settingsSection,
                SheinExtension.t("Errores", "Errors"));
        card.addView(note(SheinExtension.t(
                "Aquí se guarda un registro corto de lo que hace el mod (popups cerrados, cupones, recompensas, Guardería) para poder diagnosticar fallos. Se guarda solo en tu teléfono, sin datos de tu cuenta ni de tus pedidos, y tú decides si lo pegas en un reporte.",
                "A short log of what the mod does (popups closed, coupons, rewards, dog nursery) is kept here to help diagnose problems. It stays only on your phone, with no account or order data, and you decide whether to paste it into a report.")));

        TextView report = new TextView(this);
        report.setText(SheinExtension.t("Reportar un error",
                "Report an error"));
        report.setTextColor(Color.WHITE);
        report.setTextSize(15);
        report.setTypeface(Typeface.DEFAULT_BOLD);
        report.setGravity(Gravity.CENTER);
        report.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable reportBg = new GradientDrawable();
        reportBg.setColor(PINK);
        reportBg.setCornerRadius(dp(24));
        report.setBackground(reportBg);
        LinearLayout.LayoutParams reportLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        reportLp.setMargins(dp(16), dp(8), dp(16), dp(12));
        report.setLayoutParams(reportLp);
        report.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://github.com/OneMoreKyra/"
                                    + "Morphe_Shein/issues")));
                } catch (Throwable ignored) {
                }
            }
        });
        card.addView(report);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(dp(16), 0, dp(16), dp(12));
        TextView copy = outlineButton(SheinExtension.t(
                "Copiar registro", "Copy log"));
        copy.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    ClipboardManager clipboard = (ClipboardManager)
                            getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(ClipData.newPlainText(
                                "Morphe SHEIN", ErrorLog.reportText()));
                    }
                    SheinExtension.toast(SheinExtension.t(
                            "Registro copiado", "Log copied"), false);
                } catch (Throwable ignored) {
                }
            }
        });
        buttons.addView(copy, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView clear = outlineButton(SheinExtension.t(
                "Borrar registro", "Clear log"));
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clearLp.setMargins(dp(12), 0, 0, 0);
        clear.setLayoutParams(clearLp);
        clear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                ErrorLog.clear();
                refreshErrorLog();
            }
        });
        buttons.addView(clear);
        card.addView(buttons);

        errorLogText = new TextView(this);
        errorLogText.setTextSize(12);
        errorLogText.setTextColor(TEXT);
        errorLogText.setTypeface(Typeface.MONOSPACE);
        errorLogText.setTextIsSelectable(true);
        errorLogText.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable logBg = new GradientDrawable();
        logBg.setColor(BACKGROUND);
        logBg.setCornerRadius(dp(12));
        errorLogText.setBackground(logBg);
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        logLp.setMargins(dp(16), 0, dp(16), dp(16));
        errorLogText.setLayoutParams(logLp);
        card.addView(errorLogText);
        refreshErrorLog();
    }

    private TextView outlineButton(String label) {
        TextView button = new TextView(this);
        button.setText(label);
        button.setTextColor(PINK);
        button.setTextSize(14);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFF0F5);
        bg.setCornerRadius(dp(20));
        bg.setStroke(dp(1), PINK);
        button.setBackground(bg);
        return button;
    }

    /** Newest events first, capped so the tab stays readable. */
    private void refreshErrorLog() {
        if (errorLogText == null) return;
        java.util.List<String> entries = ErrorLog.entries();
        if (entries.isEmpty()) {
            errorLogText.setText(SheinExtension.t(
                    "Todavía no hay eventos. Usa la app un rato y vuelve aquí.",
                    "No events yet. Use the app for a while and come back."));
            return;
        }
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (int i = entries.size() - 1; i >= 0 && shown < 60; i--, shown++) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(entries.get(i));
        }
        errorLogText.setText(sb.toString());
    }

    /** One section container inside the scroll content. */
    private LinearLayout section(LinearLayout content) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        content.addView(section);
        sections.add(section);
        return section;
    }

    /** Each section is its own pill, clearly separated from the
     *  next one instead of one plain line of text; names only. */
    private void addTab(LinearLayout tabBar, String label) {
        final int index = tabLabels.size();
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(14);
        text.setGravity(Gravity.CENTER);
        text.setSingleLine(true);
        text.setPadding(dp(16), dp(9), dp(16), dp(9));
        text.setClickable(true);
        text.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                selectTab(index);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        if (index > 0) lp.leftMargin = dp(8);
        tabBar.addView(text, lp);
        tabLabels.add(text);
        tabChips.add(text);
    }

    private GradientDrawable tabChipBackground(boolean selected) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        bg.setColor(selected ? PINK : 0xFFF2F2F2);
        if (!selected) bg.setStroke(Math.max(1, dp(1)), 0xFFE8E8E8);
        return bg;
    }

    private void selectTab(int index) {
        if (errorLogText != null) refreshErrorLog();
        for (int i = 0; i < sections.size(); i++) {
            sections.get(i).setVisibility(i == index ? View.VISIBLE : View.GONE);
        }
        for (int i = 0; i < tabLabels.size(); i++) {
            boolean selected = i == index;
            tabLabels.get(i).setTextColor(selected ? Color.WHITE : TEXT);
            tabLabels.get(i).setTypeface(selected
                    ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tabChips.get(i).setBackground(tabChipBackground(selected));
        }
    }

    private LinearLayout header() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.WHITE);
        header.setPadding(dp(8), dp(10), dp(16), dp(10));
        header.setElevation(dp(2));

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(TEXT);
        back.setGravity(Gravity.CENTER);
        back.setPadding(dp(10), 0, dp(10), dp(4));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                finish();
            }
        });
        header.addView(back);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("Morphe SHEIN");
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TEXT);
        titles.addView(title);
        TextView subtitle = new TextView(this);
        subtitle.setText(SheinExtension.t("Ajustes del mod", "Mod settings"));
        subtitle.setTextSize(13);
        subtitle.setTextColor(TEXT_MUTED);
        titles.addView(subtitle);
        header.addView(titles);
        return header;
    }

    /** White rounded card with a small pink-accented section title. */
    private LinearLayout card(LinearLayout parent, String title) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(16));
        card.setBackground(bg);
        card.setElevation(dp(1));
        card.setPadding(0, dp(8), 0, dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(16));
        card.setLayoutParams(lp);

        TextView heading = new TextView(this);
        heading.setText(title.toUpperCase());
        heading.setTextSize(12);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setTextColor(PINK);
        heading.setPadding(dp(16), dp(8), dp(16), dp(4));
        card.addView(heading);

        parent.addView(card);
        return card;
    }

    /** Label on the left, pink switch on the right; on by default. */
    private boolean toggleRow(LinearLayout card, boolean first,
                              String label, final String key) {
        return toggleRow(card, first, label, key, true);
    }

    /**
     * Label on the left, pink switch on the right; returns false for
     * chaining. The default only applies until the user touches the
     * switch: a saved choice always wins.
     */
    private boolean toggleRow(LinearLayout card, boolean first,
                              String label, final String key, boolean def) {
        if (!first) {
            View divider = new View(this);
            divider.setBackgroundColor(DIVIDER);
            LinearLayout.LayoutParams dividerLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
            dividerLp.setMargins(dp(16), 0, dp(16), 0);
            divider.setLayoutParams(dividerLp);
            card.addView(divider);
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));

        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(16);
        text.setTextColor(TEXT);
        row.addView(text, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch sw = new Switch(this);
        sw.setShowText(false);
        sw.setChecked(SheinExtension.pref(key, def));
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{-android.R.attr.state_checked}};
        sw.setThumbTintList(new ColorStateList(states,
                new int[]{Color.WHITE, Color.WHITE}));
        sw.setTrackTintList(new ColorStateList(states,
                new int[]{PINK, 0xFFD9D9D9}));
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton button, boolean checked) {
                SheinExtension.setPref(key, checked);
            }
        });
        row.addView(sw);
        lastToggleSwitch = sw;
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sw.toggle();
            }
        });
        card.addView(row);
        return false;
    }

    /** Forces the last switch off and locks it (disabled feature). */
    private void lockLastToggle() {
        if (lastToggleSwitch == null) return;
        lastToggleSwitch.setChecked(false);
        lastToggleSwitch.setEnabled(false);
        lastToggleSwitch.setAlpha(0.45f);
    }

    /**
     * A feature switch plus a small sub-line under it: a real image from
     * SHEIN itself and a short note on which part of the app the feature
     * affects, so it is clear what turning it off changes.
     */
    private boolean featureToggleRow(LinearLayout card, boolean first,
                                     String label, String key,
                                     String description,
                                     String... imageNames) {
        return featureToggleRowWithCustomize(card, first, label, key,
                description, null, true, imageNames);
    }

    private boolean featureToggleRow(LinearLayout card, boolean first,
                                     String label, String key,
                                     String description, boolean def,
                                     String... imageNames) {
        return featureToggleRowWithCustomize(card, first, label, key,
                description, null, def, imageNames);
    }

    /**
     * Same, plus a "Customize" button at the bottom right of the row
     * that opens the section editor for that screen. The button works
     * even when the switch is off; the switch only governs whether
     * the saved layout is applied.
     */
    private boolean featureToggleRowWithCustomize(
            LinearLayout card, boolean first,
            String label, String key,
            String description,
            final String customizeScreen,
            String... imageNames) {
        return featureToggleRowWithCustomize(card, first, label, key,
                description, customizeScreen, true, imageNames);
    }

    private boolean featureToggleRowWithCustomize(
            LinearLayout card, boolean first,
            String label, String key,
            String description,
            final String customizeScreen,
            boolean def,
            String... imageNames) {
        toggleRow(card, first, label, key, def);

        LinearLayout sub = new LinearLayout(this);
        sub.setOrientation(LinearLayout.HORIZONTAL);
        sub.setGravity(Gravity.CENTER_VERTICAL);
        sub.setPadding(dp(16), 0, dp(16), dp(12));

        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription(label);
        image.setPadding(dp(6), dp(6), dp(6), dp(6));
        GradientDrawable imageBg = new GradientDrawable();
        imageBg.setColor(BACKGROUND);
        imageBg.setCornerRadius(dp(12));
        image.setBackground(imageBg);
        if (!loadSheinImage(image, imageNames)) {
            // Another SHEIN version without that image: text only,
            // never break the settings screen over a thumbnail.
            image.setVisibility(View.GONE);
        }
        sub.addView(image, new LinearLayout.LayoutParams(dp(56), dp(56)));

        TextView text = new TextView(this);
        text.setText(description);
        text.setTextSize(13);
        text.setTextColor(TEXT_MUTED);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.setMargins(dp(12), 0, 0, 0);
        sub.addView(text, textLp);

        card.addView(sub);

        if (customizeScreen != null) {
            LinearLayout buttonRow = new LinearLayout(this);
            buttonRow.setOrientation(LinearLayout.HORIZONTAL);
            buttonRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            buttonRow.setPadding(dp(16), 0, dp(16), dp(12));
            TextView customize = new TextView(this);
            customize.setText(SheinExtension.t(
                    "Personalizar  ›", "Customize  ›"));
            customize.setTextSize(14);
            customize.setTypeface(Typeface.DEFAULT_BOLD);
            customize.setTextColor(PINK);
            customize.setGravity(Gravity.CENTER);
            customize.setPadding(dp(16), dp(8), dp(16), dp(8));
            GradientDrawable buttonBg = new GradientDrawable();
            buttonBg.setColor(0xFFFFF0F5);
            buttonBg.setCornerRadius(dp(20));
            buttonBg.setStroke(dp(1), PINK);
            customize.setBackground(buttonBg);
            customize.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Intent intent = new Intent(
                            SettingsActivity.this, SettingsActivity.class);
                    intent.putExtra("customizeScreen", customizeScreen);
                    startActivity(intent);
                }
            });
            buttonRow.addView(customize);
            card.addView(buttonRow);
        }
        return false;
    }

    // ---------- customize editor (real capture, One UI style) ----------

    private String editorScreen;
    private Bitmap editorBitmap;
    private final java.util.List<LayoutCustomizer.Section> editorSections =
            new java.util.ArrayList<>();
    private final java.util.Set<String> editorHidden =
            new java.util.HashSet<>();
    private final java.util.Set<String> editorHiddenItems =
            new java.util.HashSet<>();
    private final java.util.Set<String> editorExpanded =
            new java.util.HashSet<>();
    private final java.util.List<LayoutCustomizer.Section> editorCaptured =
            new java.util.ArrayList<>();
    private LinearLayout editorSlices;
    private int dragIndex = -1;
    private int dragTarget = -1;
    private float dragStartY;
    private View dragView;


    /**
     * Customize background price tracking: how often it checks and
     * which price changes notify. SHEIN-styled, like the rest.
     */
    private void buildPriceTrackSettings() {
        Window window = getWindow();
        window.setStatusBarColor(Color.WHITE);
        window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BACKGROUND);
        root.addView(header());
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(16), dp(16), dp(24));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout mainSection = section(content);
        LinearLayout mainCard = card(mainSection, SheinExtension.t(
                "Rastreo de precios", "Price tracking"));
        toggleRow(mainCard, true, SheinExtension.t(
                "Rastrear en segundo plano", "Track in the background"),
                "priceTrackBg", false);
        mainCard.addView(note(SheinExtension.t(
                "Revisa los precios de tu carrito solo y guarda el historial en tu tel\u00e9fono. Nada sale de tu tel\u00e9fono.",
                "Checks your cart prices by itself and keeps the history on your phone. Nothing leaves your phone.")));

        LinearLayout intervalCard = card(mainSection, SheinExtension.t(
                "Cada cu\u00e1nto se revisa", "How often it checks"));
        final int[] hours = {1, 3, 6, 12, 24};
        final TextView[] chips = new TextView[hours.length];
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setPadding(dp(16), dp(8), dp(16), dp(16));
        for (int i = 0; i < hours.length; i++) {
            final int h = hours[i];
            final TextView chip = new TextView(this);
            chips[i] = chip;
            chip.setText(h + " h");
            chip.setTextSize(14);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) chipLp.setMargins(dp(8), 0, 0, 0);
            chip.setLayoutParams(chipLp);
            chip.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    SheinExtension.savePriceTrackSettings(h,
                            SheinExtension.priceNotifyMode());
                    paintChips(chips, hours);
                }
            });
            chipRow.addView(chip);
        }
        intervalCard.addView(chipRow);
        paintChips(chips, hours);

        LinearLayout notifyCard = card(mainSection, SheinExtension.t(
                "Notificaciones", "Notifications"));
        String[][] modes = {
                {"down", SheinExtension.t("Solo bajadas de precio",
                        "Price drops only")},
                {"up", SheinExtension.t("Solo subidas de precio",
                        "Price rises only")},
                {"both", SheinExtension.t("Subidas y bajadas",
                        "Rises and drops")},
                {"historic", SheinExtension.t(
                        "Solo cuando alcance un precio hist\u00f3rico "
                                + "(el m\u00e1s bajo registrado)",
                        "Only at a historic low (lowest recorded)")},
                {"none", SheinExtension.t("Sin notificaciones",
                        "No notifications")},
        };
        final TextView[] modeMarks = new TextView[modes.length];
        boolean firstMode = true;
        for (int i = 0; i < modes.length; i++) {
            final String mode = modes[i][0];
            if (!firstMode) {
                View divider = new View(this);
                divider.setBackgroundColor(DIVIDER);
                LinearLayout.LayoutParams dividerLp =
                        new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
                dividerLp.setMargins(dp(16), 0, dp(16), 0);
                divider.setLayoutParams(dividerLp);
                notifyCard.addView(divider);
            }
            firstMode = false;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(14), dp(16), dp(14));
            TextView label = new TextView(this);
            label.setText(modes[i][1]);
            label.setTextSize(15);
            label.setTextColor(TEXT);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final TextView mark = new TextView(this);
            modeMarks[i] = mark;
            mark.setTextSize(16);
            mark.setTextColor(PINK);
            row.addView(mark);
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    SheinExtension.savePriceTrackSettings(
                            SheinExtension.priceTrackHours(), mode);
                    paintModes(modeMarks, modes);
                }
            });
            notifyCard.addView(row);
        }
        paintModes(modeMarks, modes);
        notifyCard.addView(note(SheinExtension.t(
                "La notificaci\u00f3n dice el producto y el precio anterior \u2192 nuevo con su porcentaje.",
                "The notification names the product and the old \u2192 new price with its percentage.")));

        LinearLayout statusCard = card(mainSection, SheinExtension.t(
                "Estado", "Status"));
        final TextView statusView = note(priceTrackStatusText());
        statusCard.addView(statusView);

        final TextView testBtn = new TextView(this);
        testBtn.setText(SheinExtension.t(
                "Probar revisi\u00f3n ahora", "Test check now"));
        testBtn.setTextColor(PINK);
        testBtn.setTextSize(14);
        testBtn.setTypeface(Typeface.DEFAULT_BOLD);
        testBtn.setGravity(Gravity.CENTER);
        testBtn.setPadding(dp(16), dp(10), dp(16), dp(10));
        GradientDrawable testBg = new GradientDrawable();
        testBg.setColor(0xFFFFF0F5);
        testBg.setCornerRadius(dp(20));
        testBg.setStroke(dp(1), PINK);
        testBtn.setBackground(testBg);
        LinearLayout.LayoutParams testLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        testLp.setMargins(dp(16), 0, dp(16), dp(12));
        testBtn.setLayoutParams(testLp);
        testBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (CartCheckout.isBgCheckRunning()) return;
                testBtn.setEnabled(false);
                testBtn.setText(SheinExtension.t(
                        "Revisando\u2026", "Checking\u2026"));
                final android.content.Context appCtx =
                        getApplicationContext();
                new Thread(new Runnable() {
                    public void run() {
                        final boolean fresh =
                                CartCheckout.runBackgroundPriceCheck(
                                        appCtx, 25000L);
                        SheinExtension.onPriceCheckFinished(fresh);
                        runOnUiThread(new Runnable() {
                            public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                testBtn.setEnabled(true);
                                testBtn.setText(SheinExtension.t(
                                        "Probar revisi\u00f3n ahora",
                                        "Test check now"));
                                statusView.setText(priceTrackStatusText());
                            }
                        });
                    }
                }, "morphe-price-test").start();
            }
        });
        statusCard.addView(testBtn);

        LinearLayout permCard = card(mainSection, SheinExtension.t(
                "Permisos", "Permissions"));
        TextView perm = note(SheinExtension.t(
                "La revisi\u00f3n se hace en segundo plano sin abrir la app ni el carrito, y solo te avisa si un precio cambia, seg\u00fan lo que elegiste arriba. Toca aqu\u00ed para conceder las notificaciones de cambio de precio.",
                "Checks run in the background without opening the app or your cart, and you are only notified when a price changes, as chosen above. Tap here to allow price-change notifications."));
        perm.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    if (android.os.Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission(
                                    "android.permission.POST_NOTIFICATIONS")
                                    != android.content.pm
                                            .PackageManager
                                            .PERMISSION_GRANTED) {
                        requestPermissions(new String[]{
                                "android.permission.POST_NOTIFICATIONS"},
                                7712413);
                    }
                } catch (Throwable ignored) {
                }
            }
        });
        permCard.addView(perm);

        boolean ignoringBattery = true;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                android.os.PowerManager pm = (android.os.PowerManager)
                        getSystemService(POWER_SERVICE);
                if (pm != null) {
                    ignoringBattery = pm.isIgnoringBatteryOptimizations(
                            getPackageName());
                }
            }
        } catch (Throwable ignored) {
        }
        if (!ignoringBattery) {
            permCard.addView(warning(SheinExtension.t(
                    "\u26a0 Android tiene SHEIN con ahorro de bater\u00eda. "
                            + "Eso retrasa las revisiones hasta que abres la "
                            + "app. Pon Bater\u00eda en \u00abSin restricciones\u00bb "
                            + "en los ajustes de SHEIN.",
                    "\u26a0 Android has battery optimization enabled for "
                            + "SHEIN. That delays checks until you open the "
                            + "app. Set Battery to \"Unrestricted\" in "
                            + "SHEIN's app settings.")));
            TextView batteryBtn = new TextView(this);
            batteryBtn.setText(SheinExtension.t(
                    "Abrir ajustes de bater\u00eda de SHEIN",
                    "Open SHEIN battery settings"));
            batteryBtn.setTextColor(Color.WHITE);
            batteryBtn.setTextSize(14);
            batteryBtn.setTypeface(Typeface.DEFAULT_BOLD);
            batteryBtn.setGravity(Gravity.CENTER);
            batteryBtn.setPadding(dp(16), dp(10), dp(16), dp(10));
            GradientDrawable batteryBg = new GradientDrawable();
            batteryBg.setColor(PINK);
            batteryBg.setCornerRadius(dp(20));
            batteryBtn.setBackground(batteryBg);
            LinearLayout.LayoutParams batLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            batLp.setMargins(dp(16), dp(4), dp(16), dp(12));
            batteryBtn.setLayoutParams(batLp);
            batteryBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    try {
                        Intent i = new Intent(android.provider.Settings
                                .ACTION_APPLICATION_DETAILS_SETTINGS);
                        i.setData(android.net.Uri.fromParts(
                                "package", getPackageName(), null));
                        startActivity(i);
                    } catch (Throwable ignored) {
                    }
                }
            });
            permCard.addView(batteryBtn);
        }
        setContentView(root);
    }

    private String priceTrackStatusText() {
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                "d MMM HH:mm", java.util.Locale.getDefault());
        long lastAt = SheinExtension.priceTrackLastAt();
        long nextAt = SheinExtension.priceTrackNextAt();
        String status = SheinExtension.priceTrackLastStatus();
        String lastStr = lastAt > 0
                ? fmt.format(new java.util.Date(lastAt))
                : SheinExtension.t("nunca", "never");
        String nextStr = nextAt > 0
                ? fmt.format(new java.util.Date(nextAt))
                : SheinExtension.t("no programada", "not scheduled");
        StringBuilder sb = new StringBuilder();
        sb.append(SheinExtension.t("\u00daltima revisi\u00f3n: ",
                "Last check: ")).append(lastStr);
        if (!status.isEmpty()) {
            String label;
            if ("ok".equals(status)) {
                label = SheinExtension.t("precios actualizados", "prices updated");
            } else if ("ok_no_change".equals(status)) {
                label = SheinExtension.t("sin cambios", "no changes");
            } else if ("no_fresh_data".equals(status)) {
                label = SheinExtension.t("sin respuesta fresca", "no fresh response");
            } else if ("no_cart_request".equals(status)) {
                label = SheinExtension.t("no sali\u00f3 la petici\u00f3n", "request did not go out");
            } else if ("method_missing".equals(status)) {
                label = SheinExtension.t("m\u00e9todo del carrito no encontrado", "cart method not found");
            } else {
                label = status;
            }
            sb.append(" (").append(label).append(')');
        }
        sb.append('\n');
        sb.append(SheinExtension.t("Pr\u00f3xima revisi\u00f3n: ",
                "Next check: ")).append(nextStr);
        return sb.toString();
    }

    private void paintChips(TextView[] chips, int[] hours) {
        int current = SheinExtension.priceTrackHours();
        for (int i = 0; i < chips.length; i++) {
            boolean selected = hours[i] == current;
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(selected ? 0xFF222222 : Color.WHITE);
            bg.setCornerRadius(dp(18));
            bg.setStroke(dp(1), selected ? 0xFF222222 : 0xFFE5E5E5);
            chips[i].setBackground(bg);
            chips[i].setTextColor(selected ? Color.WHITE : TEXT);
            chips[i].setTypeface(selected
                    ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    private void paintModes(TextView[] marks, String[][] modes) {
        String current = SheinExtension.priceNotifyMode();
        for (int i = 0; i < marks.length; i++) {
            marks[i].setText(modes[i][0].equals(current) ? "\u2713" : "");
        }
    }

    /**
     * Editor over a real capture of the user's own home/profile
     * screen, cut into section cards stacked in the chosen order.
     * Each card has its own title bar with a small drag handle and
     * an eye to hide it; a hidden section collapses to a thin grey
     * row that brings it back when tapped, like One UI's quick
     * panel editor. No preset picture: without a capture yet, it
     * asks the user to open that tab once first.
     */
    private void buildEditor(final String screen) {
        editorScreen = screen;
        Window window = getWindow();
        window.setStatusBarColor(Color.WHITE);
        window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BACKGROUND);
        java.io.File capture = LayoutCustomizer.captureFile(this, screen);
        java.util.List<LayoutCustomizer.Section> captured =
                LayoutCustomizer.capturedSections(screen);
        boolean hasCapture = capture.exists() && capture.length() > 0
                && !captured.isEmpty();
        if (hasCapture) {
            editorBitmap = BitmapFactory.decodeFile(capture.getAbsolutePath());
            if (editorBitmap == null) {
                LayoutCustomizer.clearCapture(this, screen);
                hasCapture = false;
            }
        }
        root.addView(editorHeader(screen, hasCapture));
        if (LayoutCustomizer.SCREEN_PROFILE.equals(screen)) {
            LinearLayout warnRow = new LinearLayout(this);
            warnRow.setOrientation(LinearLayout.VERTICAL);
            warnRow.setPadding(dp(16), dp(12), dp(16), 0);
            warnRow.addView(warning(SheinExtension.t(
                    "Inestable: personalizar el perfil todav\u00eda est\u00e1 en pruebas y puede verse raro seg\u00fan tu cuenta o la versi\u00f3n de SHEIN. Si algo se ve mal, apaga «Perfil a tu gusto» en Funciones.",
                    "Unstable: customizing your profile is still being tested and may look odd depending on your account or SHEIN version. If something looks wrong, turn off \u201cProfile your way\u201d under Features.")));
            root.addView(warnRow);
        }
        if (!hasCapture) {
            buildMissingCaptureUi(root, screen);
            setContentView(root);
            return;
        }
        // Start from the saved layout, then any new captured sections.
        java.util.Map<String, LayoutCustomizer.Section> byKey =
                new java.util.LinkedHashMap<>();
        for (LayoutCustomizer.Section s : captured) byKey.put(s.key, s);
        editorSections.clear();
        for (String key : LayoutCustomizer.savedOrder(screen)) {
            LayoutCustomizer.Section s = byKey.remove(key);
            if (s != null) editorSections.add(s);
        }
        editorSections.addAll(byKey.values());
        editorCaptured.clear();
        editorCaptured.addAll(captured);
        editorHidden.clear();
        editorHidden.addAll(LayoutCustomizer.savedHidden(screen));
        editorHiddenItems.clear();
        editorHiddenItems.addAll(LayoutCustomizer.savedHiddenItems(screen));
        editorExpanded.clear();

        TextView hint = note(SheinExtension.t(
                "Toca el ojo para ocultar una sección y arrastra ≡ para reordenar. Abre «Elementos» para ocultar botones sueltos dentro de una sección.",
                "Tap the eye to hide a section and drag ≡ to reorder. Open \u201cItems\u201d to hide single buttons inside a section."));
        hint.setPadding(dp(16), dp(12), dp(16), dp(8));
        root.addView(hint);
        boolean anyItems = false;
        for (LayoutCustomizer.Section s : captured) {
            if (s.items.size() >= 2) anyItems = true;
        }
        if (!anyItems) {
            TextView refreshHint = note(SheinExtension.t(
                    "Tu captura es de antes de poder ocultar elementos sueltos: toca ↻ arriba para actualizarla y verlos.",
                    "Your capture predates hiding single items: tap ↻ above to refresh it and see them."));
            refreshHint.setPadding(dp(16), 0, dp(16), dp(8));
            root.addView(refreshHint);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        editorSlices = new LinearLayout(this);
        editorSlices.setOrientation(LinearLayout.VERTICAL);
        editorSlices.setPadding(dp(16), dp(4), dp(16), dp(16));
        scroll.addView(editorSlices);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        rebuildSlices();

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setBackgroundColor(Color.WHITE);
        actions.setPadding(dp(16), dp(12), dp(16), dp(16));
        actions.setElevation(dp(4));

        TextView reset = new TextView(this);
        reset.setText(SheinExtension.t("Restablecer", "Reset"));
        reset.setTextSize(15);
        reset.setTypeface(Typeface.DEFAULT_BOLD);
        reset.setTextColor(PINK);
        reset.setGravity(Gravity.CENTER);
        reset.setPadding(dp(18), dp(12), dp(18), dp(12));
        GradientDrawable resetBg = new GradientDrawable();
        resetBg.setColor(Color.WHITE);
        resetBg.setCornerRadius(dp(24));
        resetBg.setStroke(dp(1), PINK);
        reset.setBackground(resetBg);
        reset.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                LayoutCustomizer.resetLayout(screen);
                editorHidden.clear();
                editorHiddenItems.clear();
                editorSections.clear();
                editorSections.addAll(
                        LayoutCustomizer.capturedSections(screen));
                rebuildSlices();
            }
        });
        actions.addView(reset);

        View spacer = new View(this);
        actions.addView(spacer, new LinearLayout.LayoutParams(
                0, dp(1), 1f));

        TextView save = new TextView(this);
        save.setText(SheinExtension.t("Guardar", "Save"));
        save.setTextSize(15);
        save.setTypeface(Typeface.DEFAULT_BOLD);
        save.setTextColor(Color.WHITE);
        save.setGravity(Gravity.CENTER);
        save.setPadding(dp(28), dp(12), dp(28), dp(12));
        GradientDrawable saveBg = new GradientDrawable();
        saveBg.setColor(PINK);
        saveBg.setCornerRadius(dp(24));
        save.setBackground(saveBg);
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                java.util.List<String> order = new java.util.ArrayList<>();
                for (LayoutCustomizer.Section s : editorSections) {
                    order.add(s.key);
                }
                LayoutCustomizer.saveLayout(screen, order, editorHidden,
                        editorHiddenItems);
                finish();
            }
        });
        actions.addView(save);
        root.addView(actions);
        setContentView(root);
    }

    private void buildMissingCaptureUi(LinearLayout root, final String screen) {
        boolean profile = LayoutCustomizer.SCREEN_PROFILE.equals(screen);
        boolean autoDone = getIntent() != null
                && getIntent().getBooleanExtra("autoCaptureDone", false);
        String autoError = getIntent() != null
                ? getIntent().getStringExtra("autoCaptureError") : null;

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(16), dp(16), dp(24));

        if (!autoDone) {
            LinearLayout card = card(content, SheinExtension.t(
                    "Obteniendo tu captura", "Getting your capture"));
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(8), dp(16), dp(12));

            ProgressBar spinner = new ProgressBar(this);
            spinner.setIndeterminate(true);
            spinner.setIndeterminateTintList(ColorStateList.valueOf(PINK));
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                    dp(28), dp(28));
            row.addView(spinner, spLp);

            TextView msg = new TextView(this);
            msg.setText(SheinExtension.t(
                    profile
                            ? "Abriendo tu perfil (Yo) un momento para capturar tus secciones reales. La captura se guarda solo en tu teléfono."
                            : "Abriendo tu inicio (Comprar) un momento para capturar tus secciones reales. La captura se guarda solo en tu teléfono.",
                    profile
                            ? "Opening your profile (Me) for a moment to capture your real sections. The capture is stored only on your phone."
                            : "Opening your home (Shop) for a moment to capture your real sections. The capture is stored only on your phone."));
            msg.setTextSize(13);
            msg.setTextColor(TEXT_MUTED);
            LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            msgLp.setMargins(dp(14), 0, 0, 0);
            row.addView(msg, msgLp);
            card.addView(row);

            root.addView(content);
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    LayoutCustomizer.startAutoCapture(
                            SettingsActivity.this, screen);
                }
            }, 350L);
            return;
        }

        LinearLayout card = card(content, SheinExtension.t(
                "Falta tu captura", "Your capture is missing"));
        String reasonText;
        if ("login".equals(autoError)) {
            reasonText = SheinExtension.t(
                    "Parece que no has iniciado sesión en SHEIN. Inicia sesión primero y vuelve a intentarlo.",
                    "It looks like you are not signed in to SHEIN. Sign in first and try again.");
        } else if ("wrong_tab".equals(autoError)) {
            reasonText = SheinExtension.t(
                    profile
                            ? "No pudimos cambiar automáticamente a la pestaña de perfil (Yo). Ábrela una vez y vuelve a intentarlo."
                            : "No pudimos cambiar automáticamente a la pestaña de inicio (Comprar). Ábrela una vez y vuelve a intentarlo.",
                    profile
                            ? "We could not switch to the profile tab (Me) automatically. Open it once and try again."
                            : "We could not switch to the home tab (Shop) automatically. Open it once and try again.");
        } else if ("no_sections".equals(autoError)) {
            reasonText = SheinExtension.t(
                    profile
                            ? "Se abrió tu perfil (Yo), pero todavía no cargaban las secciones. Espera a que termine de cargar e inténtalo de nuevo."
                            : "Se abrió tu inicio (Comprar), pero todavía no cargaban las secciones. Espera a que termine de cargar e inténtalo de nuevo.",
                    profile
                            ? "Your profile (Me) opened, but its sections had not loaded yet. Wait for it to finish loading and try again."
                            : "Your home (Shop) opened, but its sections had not loaded yet. Wait for it to finish loading and try again.");
        } else {
            reasonText = SheinExtension.t(
                    profile
                            ? "No se pudo obtener la captura automáticamente. Puedes reintentar o abrir una vez tu pantalla de perfil (Yo) y volver aquí."
                            : "No se pudo obtener la captura automáticamente. Puedes reintentar o abrir una vez tu pantalla de inicio (Comprar) y volver aquí.",
                    profile
                            ? "Could not capture the screen automatically. You can retry or open your profile screen (Me) once and come back here."
                            : "Could not capture the screen automatically. You can retry or open the home screen (Shop) once and come back here.");
        }
        card.addView(note(reasonText));

        TextView retry = new TextView(this);
        retry.setText(SheinExtension.t(
                "Reintentar captura automática", "Retry automatic capture"));
        retry.setTextColor(Color.WHITE);
        retry.setTextSize(15);
        retry.setTypeface(Typeface.DEFAULT_BOLD);
        retry.setGravity(Gravity.CENTER);
        retry.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable retryBg = new GradientDrawable();
        retryBg.setColor(PINK);
        retryBg.setCornerRadius(dp(24));
        retry.setBackground(retryBg);
        LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        retryLp.setMargins(dp(16), dp(4), dp(16), dp(12));
        retry.setLayoutParams(retryLp);
        retry.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                LayoutCustomizer.startAutoCapture(
                        SettingsActivity.this, screen);
            }
        });
        card.addView(retry);

        card.addView(note(SheinExtension.t(
                "La captura se guarda solo en tu teléfono y nunca sale del dispositivo.",
                "The capture is stored only on your phone and never leaves your device.")));
        root.addView(content);
    }

    private LinearLayout editorHeader(final String screen,
                                      boolean showRefresh) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.WHITE);
        header.setPadding(dp(8), dp(10), dp(12), dp(10));
        header.setElevation(dp(2));

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(TEXT);
        back.setGravity(Gravity.CENTER);
        back.setPadding(dp(10), 0, dp(10), dp(4));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                finish();
            }
        });
        header.addView(back);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        boolean profile = LayoutCustomizer.SCREEN_PROFILE.equals(screen);
        title.setText(profile
                ? SheinExtension.t("Personalizar perfil", "Customize profile")
                : SheinExtension.t("Personalizar inicio", "Customize home"));
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TEXT);
        titles.addView(title);
        TextView subtitle = new TextView(this);
        subtitle.setText(SheinExtension.t(
                "Oculta y reordena las secciones a tu gusto",
                "Hide and reorder sections your way"));
        subtitle.setTextSize(13);
        subtitle.setTextColor(TEXT_MUTED);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (showRefresh) {
            TextView refresh = new TextView(this);
            refresh.setText("↻");
            refresh.setTextSize(22);
            refresh.setTypeface(Typeface.DEFAULT_BOLD);
            refresh.setTextColor(PINK);
            refresh.setGravity(Gravity.CENTER);
            refresh.setContentDescription(SheinExtension.t(
                    "Actualizar captura", "Refresh capture"));
            refresh.setPadding(dp(10), dp(4), dp(10), dp(4));
            refresh.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    LayoutCustomizer.startAutoCapture(
                            SettingsActivity.this, screen);
                }
            });
            header.addView(refresh);
        }
        return header;
    }

    /** Rebuilds the section slices in the current editor order. */
    private void rebuildSlices() {
        if (editorSlices == null || editorBitmap == null) return;
        editorSlices.removeAllViews();
        int width = getResources().getDisplayMetrics().widthPixels - dp(32);
        for (int i = 0; i < editorSections.size(); i++) {
            editorSlices.addView(sliceView(i, width));
        }
    }

    private View sliceView(final int index, int width) {
        final LayoutCustomizer.Section section = editorSections.get(index);
        final boolean hidden = editorHidden.contains(section.key);
        String name = section.label != null && !section.label.isEmpty()
                ? section.label
                : SheinExtension.t("Sección", "Section");

        if (hidden) {
            // Collapsed grey row: name on its own line so long names
            // are never truncated, tap to show the section again.
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable rowBg = new GradientDrawable();
            rowBg.setColor(0xFFEEEEEE);
            rowBg.setCornerRadius(dp(12));
            rowBg.setStroke(dp(1), index == dragIndex ? PINK : DIVIDER);
            row.setBackground(rowBg);
            row.setPadding(dp(6), dp(10), dp(14), dp(10));
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.setMargins(0, 0, 0, dp(10));
            row.setLayoutParams(rowLp);
            row.addView(dragHandle(index, row));
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView text = new TextView(this);
            text.setText(name);
            text.setTextSize(13);
            text.setTextColor(TEXT_MUTED);
            text.setMaxLines(2);
            text.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(text);
            TextView sub = new TextView(this);
            sub.setText(SheinExtension.t(
                    "Oculta · toca para mostrar",
                    "Hidden · tap to show"));
            sub.setTextSize(11);
            sub.setTextColor(TEXT_MUTED);
            texts.addView(sub);
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(eyeView(true, new View.OnClickListener() {
                public void onClick(View v) {
                    editorHidden.remove(section.key);
                    rebuildSlices();
                }
            }));
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    editorHidden.remove(section.key);
                    rebuildSlices();
                }
            });
            return row;
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.WHITE);
        cardBg.setCornerRadius(dp(12));
        cardBg.setStroke(dp(1), index == dragIndex ? PINK : DIVIDER);
        card.setBackground(cardBg);
        card.setClipToOutline(true);
        card.setElevation(dp(1));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.setMargins(0, 0, 0, dp(10));
        card.setLayoutParams(cardLp);

        // Title bar: drag handle, section name and eye, nothing
        // floating over the capture itself.
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(4), dp(8), dp(4));
        bar.addView(dragHandle(index, card));
        TextView title = new TextView(this);
        title.setText(name);
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TEXT);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(eyeView(false, new View.OnClickListener() {
            public void onClick(View v) {
                editorHidden.add(section.key);
                rebuildSlices();
            }
        }));
        card.addView(bar);

        // Exact section crop: clamped so it can never include the
        // next section (the "Mis pedidos" header showing cut off at
        // the bottom of the Cupones card), and shown at its real
        // proportions instead of a fixed height with CENTER_CROP,
        // which zoomed short sections and cut their sides.
        int left = Math.max(0, Math.min(section.left,
                editorBitmap.getWidth() - 1));
        int top = Math.max(0, Math.min(section.top,
                editorBitmap.getHeight() - 1));
        int bottom = Math.min(section.bottom, editorBitmap.getHeight());
        for (LayoutCustomizer.Section other : editorCaptured) {
            if (other == section) continue;
            if (other.top > top + 4 && other.top < bottom) {
                bottom = Math.min(bottom, other.top - 2);
            }
            if (other.bottom > top && other.bottom < bottom - 10
                    && other.top < top) {
                top = Math.max(top, other.bottom + 2);
            }
        }
        int cropWidth = Math.max(1, Math.min(section.right - left,
                editorBitmap.getWidth() - left));
        int cropHeight = Math.max(1, bottom - top);
        int naturalHeight = Math.round(width * (cropHeight / (float) cropWidth));
        int thumbHeight = Math.max(dp(36),
                Math.min(dp(190), naturalHeight));
        int shownHeight = Math.min(cropHeight, Math.max(1,
                Math.round(cropWidth * (thumbHeight / (float) width))));
        Bitmap crop = Bitmap.createBitmap(
                editorBitmap, left, top, cropWidth, shownHeight);
        ImageView image = new ImageView(this);
        image.setImageBitmap(crop);
        image.setScaleType(ImageView.ScaleType.FIT_XY);
        card.addView(image, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, thumbHeight));

        if (section.items.size() >= 2) {
            card.addView(itemsToggleRow(section));
            if (editorExpanded.contains(section.key)) {
                for (LayoutCustomizer.Item item : section.items) {
                    card.addView(itemRow(section, item));
                }
            }
        }
        return card;
    }

    /** "Items (n)" row that expands the single buttons of a section. */
    private View itemsToggleRow(final LayoutCustomizer.Section section) {
        int hiddenCount = 0;
        for (LayoutCustomizer.Item item : section.items) {
            if (editorHiddenItems.contains(section.key + "/" + item.key)) {
                hiddenCount++;
            }
        }
        boolean expanded = editorExpanded.contains(section.key);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(16), dp(10));
        TextView text = new TextView(this);
        String label = SheinExtension.t("Elementos", "Items")
                + " (" + section.items.size() + ")";
        if (hiddenCount > 0) {
            label += SheinExtension.t(
                    " · " + hiddenCount + " oculto"
                            + (hiddenCount == 1 ? "" : "s"),
                    " · " + hiddenCount + " hidden");
        }
        text.setText(label);
        text.setTextSize(13);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setTextColor(PINK);
        row.addView(text, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView chevron = new TextView(this);
        chevron.setText(expanded ? "⌄" : "›");
        chevron.setTextSize(18);
        chevron.setTextColor(PINK);
        chevron.setGravity(Gravity.CENTER);
        row.addView(chevron);
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (editorExpanded.contains(section.key)) {
                    editorExpanded.remove(section.key);
                } else {
                    editorExpanded.add(section.key);
                }
                rebuildSlices();
            }
        });
        return row;
    }

    /** One single button inside a section, with its own eye. */
    private View itemRow(final LayoutCustomizer.Section section,
                         final LayoutCustomizer.Item item) {
        final String itemKey = section.key + "/" + item.key;
        final boolean hidden = editorHiddenItems.contains(itemKey);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(6), dp(8), dp(6));
        if (hidden) row.setBackgroundColor(0xFFEEEEEE);

        int left = Math.max(0, Math.min(item.left,
                editorBitmap.getWidth() - 1));
        int top = Math.max(0, Math.min(item.top,
                editorBitmap.getHeight() - 1));
        int cropWidth = Math.max(1, Math.min(item.right - left,
                editorBitmap.getWidth() - left));
        int cropHeight = Math.max(1, Math.min(item.bottom - top,
                editorBitmap.getHeight() - top));
        int thumbWidth = dp(76);
        int thumbHeight = Math.max(dp(36), Math.min(dp(64),
                Math.round(thumbWidth * (cropHeight / (float) cropWidth))));
        int shownHeight = Math.min(cropHeight, Math.max(1,
                Math.round(cropWidth * (thumbHeight / (float) thumbWidth))));
        ImageView image = new ImageView(this);
        image.setImageBitmap(Bitmap.createBitmap(
                editorBitmap, left, top, cropWidth, shownHeight));
        image.setScaleType(ImageView.ScaleType.FIT_XY);
        GradientDrawable imageBg = new GradientDrawable();
        imageBg.setColor(BACKGROUND);
        imageBg.setCornerRadius(dp(8));
        image.setBackground(imageBg);
        image.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        image.setClipToOutline(true);
        if (hidden) image.setAlpha(0.35f);
        row.addView(image, new LinearLayout.LayoutParams(
                thumbWidth, thumbHeight));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textsLp.setMargins(dp(12), 0, 0, 0);
        TextView label = new TextView(this);
        label.setText(item.label);
        label.setTextSize(14);
        label.setTextColor(hidden ? TEXT_MUTED : TEXT);
        label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(label);
        if (hidden) {
            TextView sub = new TextView(this);
            sub.setText(SheinExtension.t(
                    "Oculto · toca para mostrar",
                    "Hidden · tap to show"));
            sub.setTextSize(11);
            sub.setTextColor(TEXT_MUTED);
            texts.addView(sub);
        }
        row.addView(texts, textsLp);
        row.addView(eyeView(hidden, new View.OnClickListener() {
            public void onClick(View v) {
                if (editorHiddenItems.contains(itemKey)) {
                    editorHiddenItems.remove(itemKey);
                } else {
                    editorHiddenItems.add(itemKey);
                }
                rebuildSlices();
            }
        }));
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (editorHiddenItems.contains(itemKey)) {
                    editorHiddenItems.remove(itemKey);
                } else {
                    editorHiddenItems.add(itemKey);
                }
                rebuildSlices();
            }
        });
        return row;
    }

    /** Small drag handle that lives inside the card's title bar. */
    private TextView dragHandle(final int index, final View slice) {
        TextView handle = new TextView(this);
        handle.setText("≡");
        handle.setTextSize(18);
        handle.setTextColor(TEXT_MUTED);
        handle.setGravity(Gravity.CENTER);
        handle.setContentDescription(SheinExtension.t(
                "Arrastrar para reordenar", "Drag to reorder"));
        handle.setLayoutParams(new LinearLayout.LayoutParams(
                dp(36), dp(40)));
        handle.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent event) {
                return onDragHandleTouch(index, slice, event);
            }
        });
        return handle;
    }

    /** Eye (visible) / crossed eye (hidden), drawn in SHEIN pink/grey. */
    private View eyeView(final boolean hidden,
                         View.OnClickListener listener) {
        View eye = new View(this) {
            @Override
            protected void onDraw(android.graphics.Canvas canvas) {
                super.onDraw(canvas);
                float w = getWidth();
                float h = getHeight();
                float cx = w / 2f;
                float cy = h / 2f;
                android.graphics.Paint paint = new android.graphics.Paint(
                        android.graphics.Paint.ANTI_ALIAS_FLAG);
                paint.setStyle(android.graphics.Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2));
                paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                paint.setColor(hidden ? TEXT_MUTED : PINK);
                android.graphics.Path almond = new android.graphics.Path();
                almond.moveTo(cx - dp(11), cy);
                almond.quadTo(cx, cy - dp(10), cx + dp(11), cy);
                almond.quadTo(cx, cy + dp(10), cx - dp(11), cy);
                canvas.drawPath(almond, paint);
                paint.setStyle(android.graphics.Paint.Style.FILL);
                canvas.drawCircle(cx, cy, dp(3.5f), paint);
                if (hidden) {
                    paint.setStyle(android.graphics.Paint.Style.STROKE);
                    canvas.drawLine(cx - dp(10), cy + dp(9),
                            cx + dp(10), cy - dp(9), paint);
                }
            }
        };
        eye.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        eye.setContentDescription(hidden
                ? SheinExtension.t("Mostrar sección", "Show section")
                : SheinExtension.t("Ocultar sección", "Hide section"));
        eye.setOnClickListener(listener);
        return eye;
    }

    /**
     * Drag to reorder, like One UI's panel editor: the slice follows
     * the finger, the others shift to make room, and the new order
     * is committed on release. Views are never rebuilt mid-gesture,
     * which would break the touch sequence.
     */
    private boolean onDragHandleTouch(int index, View slice,
                                      MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragIndex = index;
                dragTarget = index;
                dragView = slice;
                dragStartY = event.getRawY();
                slice.bringToFront();
                slice.setElevation(dp(6));
                ViewParent slicesParent = editorSlices.getParent();
                if (slicesParent != null) {
                    slicesParent.requestDisallowInterceptTouchEvent(true);
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragIndex < 0 || dragView == null) return true;
                float dy = event.getRawY() - dragStartY;
                dragView.setTranslationY(dy);
                // Slot tops from the current slice heights.
                int count = editorSlices.getChildCount();
                int[] tops = new int[count];
                int cursor = 0;
                for (int i = 0; i < count; i++) {
                    tops[i] = cursor;
                    cursor += editorSlices.getChildAt(i).getHeight()
                            + dp(10);
                }
                int draggedHeight = dragView.getHeight() + dp(10);
                int center = tops[dragIndex] + Math.round(dy)
                        + dragView.getHeight() / 2;
                int target = dragIndex;
                for (int i = 0; i < count; i++) {
                    int slotCenter = tops[i]
                            + editorSlices.getChildAt(i).getHeight() / 2;
                    if (center > slotCenter) target = i;
                }
                dragTarget = Math.max(0, Math.min(count - 1, target));
                for (int i = 0; i < count; i++) {
                    if (i == dragIndex) continue;
                    View child = editorSlices.getChildAt(i);
                    float shift = 0f;
                    if (dragTarget > dragIndex
                            && i > dragIndex && i <= dragTarget) {
                        shift = -draggedHeight;
                    } else if (dragTarget < dragIndex
                            && i < dragIndex && i >= dragTarget) {
                        shift = draggedHeight;
                    }
                    child.setTranslationY(shift);
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragIndex >= 0 && dragTarget >= 0
                        && dragTarget != dragIndex
                        && event.getActionMasked()
                                == MotionEvent.ACTION_UP) {
                    LayoutCustomizer.Section moved =
                            editorSections.remove(dragIndex);
                    editorSections.add(dragTarget, moved);
                }
                dragIndex = -1;
                dragTarget = -1;
                dragView = null;
                rebuildSlices();
                return true;
            default:
                return false;
        }
    }

    /**
     * Loads one of SHEIN's own drawables by name from the patched app's
     * resources, trying each candidate in order. Returns false when none
     * of them exists in this SHEIN version.
     */
    private boolean loadSheinImage(ImageView image, String... names) {
        for (String name : names) {
            try {
                int id = getResources().getIdentifier(
                        name, "drawable", getPackageName());
                if (id == 0) {
                    id = getResources().getIdentifier(
                            name, "drawable", "com.zzkko");
                }
                if (id == 0) continue;
                android.graphics.drawable.Drawable drawable =
                        getResources().getDrawable(id, getTheme());
                if (drawable == null) continue;
                image.setImageDrawable(drawable);
                return true;
            } catch (Throwable ignored) {
                // Try the next candidate name.
            }
        }
        return false;
    }

    /** Visible warning box, shown before the control it belongs to. */
    private TextView warning(String text) {
        TextView warning = new TextView(this);
        warning.setText(text);
        warning.setTextSize(13);
        warning.setTextColor(0xFF8D5A00);
        warning.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFF4E0);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), 0xFFF0D9A8);
        warning.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(16), dp(8), dp(16), dp(8));
        warning.setLayoutParams(lp);
        return warning;
    }

    private TextView note(String text) {
        TextView note = new TextView(this);
        note.setText(text);
        note.setTextSize(13);
        note.setTextColor(TEXT_MUTED);
        note.setPadding(dp(16), dp(4), dp(16), dp(12));
        return note;
    }
}
