package org.jellyfin.androidtv.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.View;

import org.jellyfin.androidtv.R;
import org.jellyfin.androidtv.ui.livetv.LiveTvGuide;
import org.jellyfin.androidtv.util.Utils;
import org.jellyfin.androidtv.util.sdk.BaseItemExtensionsKt;
import org.jellyfin.sdk.model.api.BaseItemDto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * A programme in the guide grid. The cell is a single view that draws its title, labels and recording indicator itself,
 * and only works out their layout when it is first drawn, so building the many cells of a page stays cheap.
 */
public class ProgramGridCell extends View implements RecordingIndicatorView {

    private final LiveTvGuide mActivity;
    private final ProgramGridCellStyle mStyle;
    private BaseItemDto mProgram;
    private final String mTitle;
    private final boolean mShowStartTime;
    private final List<GuideCellBadge> mBadges;
    private final String mRating;
    private int mBackgroundColor = 0;
    private int mRecIconRes = 0;
    private String mStartTimeText;
    private boolean isLast;
    private boolean isFirst;

    public ProgramGridCell(Context context, LiveTvGuide activity, BaseItemDto program, boolean keyListen) {
        this(context, activity, program, keyListen, new ProgramGridCellStyle(context));
    }

    public ProgramGridCell(Context context, LiveTvGuide activity, BaseItemDto program, boolean keyListen, ProgramGridCellStyle style) {
        super(context);
        mActivity = activity;
        mStyle = style;
        mProgram = program;

        setFocusable(true);

        String name = program.getName() == null ? "" : program.getName();
        boolean startsBeforeGuide = false;
        if (program.getStartDate() != null && program.getEndDate() != null) {
            LocalDateTime localStart = program.getStartDate();
            startsBeforeGuide = localStart.plusMinutes(1).isBefore(activity.getCurrentLocalStartDate());
        }
        mShowStartTime = startsBeforeGuide;
        mTitle = startsBeforeGuide ? "<< " + name : name;
        setContentDescription(name);

        setCellBackground();

        mRating = program.getOfficialRating() != null && !program.getOfficialRating().equals("0") ? program.getOfficialRating() : null;
        mBadges = GuideCellBadgesKt.selectGuideCellBadges(
                BaseItemExtensionsKt.isNew(program),
                Utils.isTrue(program.isPremiere()),
                Utils.isTrue(program.isRepeat()),
                mRating != null,
                Utils.isTrue(program.isHd()),
                style.showNew,
                style.showPremiere,
                style.showRepeat,
                style.showHd
        );

        if (program.getSeriesTimerId() != null) {
            mRecIconRes = program.getTimerId() != null ? R.drawable.ic_record_series_red : R.drawable.ic_record_series;
        } else if (program.getTimerId() != null) {
            mRecIconRes = R.drawable.ic_record_red;
        }

        if (keyListen) {
            setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    mActivity.showProgramOptions();
                }
            });
        }
    }

    public void setCellBackground() {
        mBackgroundColor = mStyle.backgroundColorFor(
                Utils.isTrue(mProgram.isMovie()),
                Utils.isTrue(mProgram.isNews()),
                Utils.isTrue(mProgram.isSports()),
                Utils.isTrue(mProgram.isKids())
        );
        invalidate();
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        invalidate();

        if (gainFocus) {
            mActivity.setSelectedProgram(this);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final ProgramGridCellStyle s = mStyle;
        final int width = getWidth();
        final int height = getHeight();

        int fill = isFocused() ? s.accentColor : mBackgroundColor;
        if (fill != 0) {
            s.fillPaint.setColor(fill);
            canvas.drawRect(0, 0, width, height, s.fillPaint);
        }

        float half = s.strokeWidth / 2f;
        canvas.drawRect(half, half, width - half, height - half, s.borderPaint);

        canvas.save();
        canvas.clipRect(s.padding, s.padding, width - s.padding, height - s.padding);

        // Title
        float left = s.padding + s.horizontalMargin;
        float titleTop = s.padding + s.verticalMargin;
        float titleAvailable = width - 2 * (s.padding + s.horizontalMargin);
        int titleAscent = s.titlePaint.getFontMetricsInt().top;
        int titleHeight = s.titlePaint.getFontMetricsInt().bottom - titleAscent;
        if (titleAvailable > 0) {
            CharSequence title = TextUtils.ellipsize(mTitle, s.titlePaint, titleAvailable, TextUtils.TruncateAt.END);
            canvas.drawText(title, 0, title.length(), left, titleTop - titleAscent, s.titlePaint);
        }

        // Info row: start time and labels, separated by a divider
        float infoTop = titleTop + titleHeight + 2 * s.verticalMargin;
        float infoBottom = height - s.padding - s.horizontalMargin;
        float infoWidth = measureInfoRow();

        canvas.save();
        canvas.clipRect(left, infoTop, Math.min(left + infoWidth, width - s.padding - s.infoMarginEnd), infoBottom);
        float x = left;
        boolean first = true;
        if (mShowStartTime) {
            if (mStartTimeText == null) mStartTimeText = s.timeFormatter.format(mProgram.getStartDate());
            int ascent = s.timePaint.getFontMetricsInt().top;
            canvas.drawText(mStartTimeText, x, infoTop - ascent, s.timePaint);
            x += s.timePaint.measureText(mStartTimeText);
            first = false;
        }
        for (GuideCellBadge badge : mBadges) {
            if (!first) x += s.dividerWidth;
            first = false;
            x += drawBadge(canvas, badge, x, infoTop + s.badgeTopOffset);
        }
        canvas.restore();

        // Recording indicator, scaled to fit a box as high as the indicator view and centered in it
        Drawable icon = mRecIconRes == 0 ? null : s.getDrawable(mRecIconRes);
        if (icon != null && icon.getIntrinsicWidth() > 0 && icon.getIntrinsicHeight() > 0) {
            float boxWidth = icon.getIntrinsicWidth();
            float boxHeight = s.recIconHeight;
            float scale = Math.min(boxWidth / icon.getIntrinsicWidth(), boxHeight / icon.getIntrinsicHeight());
            float iconWidth = icon.getIntrinsicWidth() * scale;
            float iconHeight = icon.getIntrinsicHeight() * scale;
            float iconLeft = left + infoWidth + s.recIconMarginStart + (boxWidth - iconWidth) / 2f;
            float iconTop = infoTop + s.recIconTopOffset + (boxHeight - iconHeight) / 2f;
            icon.setBounds(Math.round(iconLeft), Math.round(iconTop), Math.round(iconLeft + iconWidth), Math.round(iconTop + iconHeight));
            icon.draw(canvas);
        }

        canvas.restore();
    }

    private String badgeText(GuideCellBadge badge) {
        switch (badge) {
            case NEW: return " " + mStyle.newLabel + " ";
            case PREMIERE: return " " + mStyle.premiereLabel + " ";
            case REPEAT: return " " + mStyle.repeatLabel + " ";
            case RATING: return " " + mRating + " ";
            default: return " HD ";
        }
    }

    private float measureInfoRow() {
        float total = 0f;
        boolean first = true;
        if (mShowStartTime) {
            if (mStartTimeText == null) mStartTimeText = mStyle.timeFormatter.format(mProgram.getStartDate());
            total += mStyle.timePaint.measureText(mStartTimeText);
            first = false;
        }
        for (GuideCellBadge badge : mBadges) {
            if (!first) total += mStyle.dividerWidth;
            first = false;
            total += mStyle.badgePaint.measureText(badgeText(badge));
        }
        return total;
    }

    /** Draw a label with its background and return its width. */
    private float drawBadge(Canvas canvas, GuideCellBadge badge, float x, float top) {
        final ProgramGridCellStyle s = mStyle;
        String text = badgeText(badge);
        float badgeWidth = s.badgePaint.measureText(text);
        int ascent = s.badgePaint.getFontMetricsInt().top;
        float badgeHeight = s.badgePaint.getFontMetricsInt().bottom - ascent;

        int textColor = android.graphics.Color.BLACK;
        switch (badge) {
            case NEW:
            case PREMIERE:
                textColor = android.graphics.Color.GRAY;
                drawBadgeBackground(canvas, s.getDrawable(R.drawable.dark_green_gradient), x, top, badgeWidth, badgeHeight);
                break;
            case REPEAT:
                textColor = android.graphics.Color.GRAY;
                s.fillPaint.setColor(s.repeatBadgeColor);
                canvas.drawRect(x, top, x + badgeWidth, top + badgeHeight, s.fillPaint);
                break;
            default:
                drawBadgeBackground(canvas, s.getDrawable(R.drawable.block_text_bg), x, top, badgeWidth, badgeHeight);
                break;
        }

        s.badgePaint.setColor(textColor);
        canvas.drawText(text, x, top - ascent, s.badgePaint);
        return badgeWidth;
    }

    private void drawBadgeBackground(Canvas canvas, Drawable background, float x, float top, float width, float height) {
        background.setBounds(Math.round(x), Math.round(top), Math.round(x + width), Math.round(top + height));
        background.draw(canvas);
    }

    public BaseItemDto getProgram() { return mProgram; }

    public void setLast() { isLast = true; }
    public boolean isLast() { return isLast; }
    public void setFirst() { isFirst = true; }
    public boolean isFirst() { return isFirst; }

    public void setRecTimer(String id) {
        if (mProgram == null) return;
        mProgram = LiveProgramDetailPopupHelperKt.copyWithTimerId(mProgram, id);
        mRecIconRes = id != null ? (mProgram.getSeriesTimerId() != null ? R.drawable.ic_record_series_red : R.drawable.ic_record_red) : mProgram.getSeriesTimerId() != null ? R.drawable.ic_record_series : 0;
        invalidate();
    }

    public void setRecSeriesTimer(String id) {
        if (mProgram == null) return;
        mProgram = LiveProgramDetailPopupHelperKt.copyWithSeriesTimerId(mProgram, id);
        mRecIconRes = id != null ? R.drawable.ic_record_series_red : 0;
        invalidate();
    }
}
