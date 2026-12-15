package org.jellyfin.androidtv.ui;

import static org.koin.java.KoinJavaComponent.get;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.util.DisplayMetrics;
import android.util.SparseArray;
import android.util.TypedValue;
import android.widget.TextView;

import org.jellyfin.androidtv.R;
import org.jellyfin.androidtv.preference.LiveTvPreferences;
import org.jellyfin.androidtv.util.DateTimeExtensionsKt;
import org.jellyfin.androidtv.util.Utils;

import java.time.format.DateTimeFormatter;

/**
 * Everything the cells of one guide page have in common: the preferences, colours, paints, dimensions and drawables.
 * It is created once per page so a cell does not have to read preferences or resources itself. Create it on the UI
 * thread, the drawables are loaded lazily and must only be requested while drawing.
 */
public final class ProgramGridCellStyle {
    final Context context;

    // Preferences
    final boolean colorCode;
    final boolean showNew;
    final boolean showPremiere;
    final boolean showRepeat;
    final boolean showHd;

    // Colours
    final int movieColor;
    final int newsColor;
    final int sportsColor;
    final int kidsColor;
    final int accentColor;
    final int textColor;
    final int repeatBadgeColor;
    final int borderColor = 0xff373233;

    // Strings
    final String newLabel;
    final String premiereLabel;
    final String repeatLabel;

    // Dimensions in pixels
    final float strokeWidth;
    final float padding;
    final float horizontalMargin;
    final float verticalMargin;
    final float infoMarginEnd;
    final float badgeTopOffset;
    final float recIconMarginStart;
    final float recIconTopOffset;
    final float recIconHeight;
    final float dividerWidth;

    // Paints, only used on the UI thread while drawing
    final TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    final TextPaint timePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    final TextPaint badgePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    final Paint fillPaint = new Paint();
    final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    final DateTimeFormatter timeFormatter;

    private final SparseArray<Drawable> drawables = new SparseArray<>();

    public ProgramGridCellStyle(Context context) {
        this.context = context;
        LiveTvPreferences preferences = get(LiveTvPreferences.class);
        colorCode = preferences.get(LiveTvPreferences.Companion.getColorCodeGuide());
        showNew = preferences.get(LiveTvPreferences.Companion.getShowNewIndicator());
        showPremiere = preferences.get(LiveTvPreferences.Companion.getShowPremiereIndicator());
        showRepeat = preferences.get(LiveTvPreferences.Companion.getShowRepeatIndicator());
        showHd = preferences.get(LiveTvPreferences.Companion.getShowHDIndicator());

        movieColor = context.getColor(R.color.guide_movie_bg);
        newsColor = context.getColor(R.color.guide_news_bg);
        sportsColor = context.getColor(R.color.guide_sports_bg);
        kidsColor = context.getColor(R.color.guide_kids_bg);
        accentColor = Utils.getThemeColor(context, android.R.attr.colorAccent);
        repeatBadgeColor = context.getColor(androidx.leanback.R.color.lb_default_brand_color);

        newLabel = context.getString(R.string.lbl_new);
        premiereLabel = context.getString(R.string.lbl_premiere);
        repeatLabel = context.getString(R.string.lbl_repeat);

        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        strokeWidth = sp(1, metrics);
        padding = sp(2, metrics);
        horizontalMargin = sp(5, metrics);
        verticalMargin = sp(2, metrics);
        infoMarginEnd = sp(5, metrics);
        badgeTopOffset = -dp(2, metrics);
        recIconMarginStart = sp(5, metrics);
        recIconTopOffset = sp(2, metrics);
        recIconHeight = dp(10, metrics);

        // The default text colour and font of a text view in the current theme
        TextView prototype = new TextView(context);
        textColor = prototype.getCurrentTextColor();
        Drawable divider = context.getDrawable(R.drawable.blank10x10);
        dividerWidth = divider == null ? 0f : divider.getIntrinsicWidth();

        titlePaint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        titlePaint.setTextSize(sp(18, metrics));
        titlePaint.setColor(textColor);
        timePaint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        timePaint.setTextSize(sp(12, metrics));
        timePaint.setColor(textColor);
        badgePaint.setTypeface(prototype.getTypeface());
        badgePaint.setTextSize(sp(10, metrics));

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(strokeWidth);
        borderPaint.setColor(borderColor);

        timeFormatter = DateTimeExtensionsKt.getTimeFormatter(context);
    }

    /** A drawable that is shared by all cells, use it only to draw immediately. */
    Drawable getDrawable(int resId) {
        Drawable drawable = drawables.get(resId);
        if (drawable == null) {
            drawable = context.getDrawable(resId);
            drawables.put(resId, drawable);
        }
        return drawable;
    }

    int backgroundColorFor(boolean movie, boolean news, boolean sports, boolean kids) {
        if (!colorCode) return Color.TRANSPARENT;
        if (movie) return movieColor;
        if (news) return newsColor;
        if (sports) return sportsColor;
        if (kids) return kidsColor;
        return Color.TRANSPARENT;
    }

    private static float sp(float value, DisplayMetrics metrics) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, metrics);
    }

    private static float dp(float value, DisplayMetrics metrics) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, metrics);
    }
}
