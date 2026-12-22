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
 * SHEIN pink accent on the switches and the save button.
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

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(16), dp(16), dp(24));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        int features = SheinExtension.featuresMask();

        LinearLayout featuresCard = card(content,
                SheinExtension.t("Funciones", "Features"));
        boolean first = true;
        if ((features & SheinExtension.FEATURE_PROMO_POPUPS) != 0) {
            first = toggleRow(featuresCard, first,
                    SheinExtension.t("Sin popups promocionales", "Disable promo popups"),
                    "promoPopups");
        }
        if ((features & SheinExtension.FEATURE_COUPONS) != 0) {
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

        LinearLayout statusCard = card(content,
                SheinExtension.t("Estado", "Status"));
        toggleRow(statusCard, true,
                SheinExtension.t("Mostrar toast como status", "Show toast as status"),
                "showToastStatus");
        TextView statusNote = note(SheinExtension.t(
                "Activado: verás avisos de lo que hace el mod. Desactivado: trabaja en silencio.",
                "On: you will see messages about what the mod does. Off: it works silently."));
        statusCard.addView(statusNote);

        if ((features & SheinExtension.FEATURE_COUPONS) != 0) {
            LinearLayout codesCard = card(content,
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
        }

        TextView footer = note(SheinExtension.t(
                "Los cambios se aplican al momento, sin reparchear.",
                "Changes apply right away, no re-patching needed."));
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(dp(16), dp(4), dp(16), 0);
        content.addView(footer);

        setContentView(root);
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
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sw.toggle();
            }
        });
        card.addView(row);
        return false;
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
