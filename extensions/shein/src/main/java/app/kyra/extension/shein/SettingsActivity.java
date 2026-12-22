package app.kyra.extension.shein;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Full-screen mod settings, styled like SHEIN's own settings: white header
 * with a back arrow, light grey background, white rounded cards and the
 * SHEIN pink accent on the switches and the save button. Organized in
 * sections (Features / Toasts / Coupons) with a tab bar instead of one
 * long scroll; the Toasts section has a switch per kind of status
 * message, under the master "show toast as status" switch.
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
    private final java.util.List<View> tabUnderlines = new java.util.ArrayList<>();
    private final java.util.List<LinearLayout> sections = new java.util.ArrayList<>();

    private int dp(float value) {
        return (int) (value * density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        density = getResources().getDisplayMetrics().density;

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

        // Section tab bar: Features / Toasts / Coupons.
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackgroundColor(Color.WHITE);
        tabBar.setElevation(dp(1));
        root.addView(tabBar);
        addTab(tabBar, SheinExtension.t("Funciones", "Features"));
        addTab(tabBar, SheinExtension.t("Toasts", "Toasts"));
        if (hasCoupons) addTab(tabBar, SheinExtension.t("Cupones", "Coupons"));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(16), dp(16), dp(24));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // --- Section: Features ---
        LinearLayout featuresSection = section(content);
        LinearLayout featuresCard = card(featuresSection,
                SheinExtension.t("Funciones", "Features"));
        boolean first = true;
        if ((features & SheinExtension.FEATURE_PROMO_POPUPS) != 0) {
            first = toggleRow(featuresCard, first,
                    SheinExtension.t("Sin popups promocionales", "Disable promo popups"),
                    "promoPopups");
        }
        if (hasCoupons) {
            first = toggleRow(featuresCard, first,
                    SheinExtension.t("Cupones automáticos", "Automatic coupons"),
                    "coupons");
        }
        if ((features & SheinExtension.FEATURE_DAILY_REWARDS) != 0) {
            first = toggleRow(featuresCard, first,
                    SheinExtension.t("Recompensas diarias y juegos",
                            "Daily rewards and games"),
                    "dailyRewards");
        }
        if ((features & SheinExtension.FEATURE_REWARD_WIDGET_POPUPS) != 0) {
            first = toggleRow(featuresCard, first,
                    SheinExtension.t("Sin popups de recompensas ni widget",
                            "No reward or widget popups"),
                    "rewardWidgetPopups");
        }
        if ((features & SheinExtension.FEATURE_CLEANER_HOME) != 0) {
            toggleRow(featuresCard, first,
                    SheinExtension.t("Inicio más limpio", "Cleaner home screen"),
                    "cleanerHome");
        }

        // --- Section: Toasts ---
        LinearLayout toastsSection = section(content);
        LinearLayout masterCard = card(toastsSection,
                SheinExtension.t("Estado", "Status"));
        toggleRow(masterCard, true,
                SheinExtension.t("Mostrar toast como status", "Show toast as status"),
                "showToastStatus");
        masterCard.addView(note(SheinExtension.t(
                "Interruptor general: desactivado, el mod trabaja en silencio y no se muestra ningún aviso.",
                "Master switch: off, the mod works silently and no message is shown.")));

        LinearLayout toastCard = card(toastsSection,
                SheinExtension.t("Avisos individuales", "Individual messages"));
        boolean toastFirst = true;
        if ((features & SheinExtension.FEATURE_PROMO_POPUPS) != 0) {
            toastFirst = toggleRow(toastCard, toastFirst,
                    SheinExtension.t("Popup promocional omitido", "Promo popup skipped"),
                    SheinExtension.TOAST_PROMO_POPUP);
        }
        if (hasCoupons) {
            toastFirst = toggleRow(toastCard, toastFirst,
                    SheinExtension.t("Cupón probado", "Coupon being tried"),
                    SheinExtension.TOAST_COUPON_TRYING);
            toastFirst = toggleRow(toastCard, toastFirst,
                    SheinExtension.t("Mejor cupón aplicado", "Best coupon applied"),
                    SheinExtension.TOAST_COUPON_BEST);
        }
        if ((features & (SheinExtension.FEATURE_DAILY_REWARDS
                | SheinExtension.FEATURE_REWARD_WIDGET_POPUPS)) != 0) {
            toastFirst = toggleRow(toastCard, toastFirst,
                    SheinExtension.t("Recompensa o juego reclamado",
                            "Reward or game claimed"),
                    SheinExtension.TOAST_REWARD_CLAIMED);
        }
        if ((features & SheinExtension.FEATURE_DAILY_REWARDS) != 0) {
            toastFirst = toggleRow(toastCard, toastFirst,
                    SheinExtension.t("Buscando recompensas al abrir",
                            "Looking for rewards on open"),
                    SheinExtension.TOAST_GAMES_SEARCHING);
        }
        if ((features & SheinExtension.FEATURE_REWARD_WIDGET_POPUPS) != 0) {
            toggleRow(toastCard, toastFirst,
                    SheinExtension.t("Popup de recompensa o widget oculto",
                            "Reward or widget popup hidden"),
                    SheinExtension.TOAST_REWARD_WIDGET_POPUP);
        }
        toastCard.addView(note(SheinExtension.t(
                "Cada aviso se puede activar o desactivar por separado.",
                "Each message can be turned on or off on its own.")));

        // --- Section: Coupons ---
        if (hasCoupons) {
            LinearLayout couponsSection = section(content);
            LinearLayout codesCard = card(couponsSection,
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
                    "Se prueban junto con los de fuentes públicas al abrir Mis cupones.",
                    "They are tried together with the public ones when you open My coupons.")));

            // Cooldown between automatic coupon runs, with its warning
            // shown before the controls, not hidden behind them.
            LinearLayout cooldownCard = card(couponsSection,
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

        TextView footer = note(SheinExtension.t(
                "Los cambios se aplican al momento, sin reparchear.",
                "Changes apply right away, no re-patching needed."));
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(dp(16), dp(4), dp(16), 0);
        content.addView(footer);

        selectTab(0);
        setContentView(root);
    }

    /** One section container inside the scroll content. */
    private LinearLayout section(LinearLayout content) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        content.addView(section);
        sections.add(section);
        return section;
    }

    private void addTab(LinearLayout tabBar, String label) {
        final int index = tabLabels.size();
        LinearLayout tab = new LinearLayout(this);
        tab.setOrientation(LinearLayout.VERTICAL);
        tab.setGravity(Gravity.CENTER);
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(15);
        text.setGravity(Gravity.CENTER);
        text.setPadding(dp(8), dp(12), dp(8), dp(10));
        tab.addView(text);
        View underline = new View(this);
        underline.setBackgroundColor(PINK);
        tab.addView(underline, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));
        tab.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                selectTab(index);
            }
        });
        tabBar.addView(tab, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tabLabels.add(text);
        tabUnderlines.add(underline);
    }

    private void selectTab(int index) {
        for (int i = 0; i < sections.size(); i++) {
            sections.get(i).setVisibility(i == index ? View.VISIBLE : View.GONE);
        }
        for (int i = 0; i < tabLabels.size(); i++) {
            boolean selected = i == index;
            tabLabels.get(i).setTextColor(selected ? PINK : TEXT_MUTED);
            tabLabels.get(i).setTypeface(selected
                    ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tabUnderlines.get(i).setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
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

    /** Label on the left, pink switch on the right; returns false for chaining. */
    private boolean toggleRow(LinearLayout card, boolean first,
                              String label, final String key) {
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
        sw.setChecked(SheinExtension.pref(key, true));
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
