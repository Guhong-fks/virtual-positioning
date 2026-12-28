package com.zcshou.utils;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

public final class MapMarkerFactory {
    private MapMarkerFactory() {}

    /**
     * Creates a crisp high-DPI numbered / labeled circular waypoint marker:
     * start = green "起", end = rose "终", intermediate = amber "2", "3", ...
     */
    public static Drawable createWaypointMarker(Context context, int index, int totalCount) {
        float density = context.getResources().getDisplayMetrics().density;
        int sizePx = Math.round(34 * density);
        Bitmap bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);

        float cx = sizePx / 2f;
        float cy = sizePx / 2f;
        float radius = (sizePx / 2f) - (3f * density);

        int fillColor;
        String label;
        if (index == 0) {
            fillColor = Color.parseColor("#059669"); // Emerald start
            label = "起";
        } else if (totalCount >= 2 && index == totalCount - 1) {
            fillColor = Color.parseColor("#E11D48"); // Rose end
            label = "终";
        } else {
            fillColor = Color.parseColor("#D97706"); // Warm amber intermediate
            label = String.valueOf(index + 1);
        }

        // Subtle drop shadow
        Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadowPaint.setColor(Color.parseColor("#33000000"));
        canvas.drawCircle(cx, cy + 1.5f * density, radius + 1f * density, shadowPaint);

        // White outer ring
        Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        borderPaint.setColor(Color.WHITE);
        canvas.drawCircle(cx, cy, radius, borderPaint);

        // Colored inner fill
        Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        fillPaint.setColor(fillColor);
        canvas.drawCircle(cx, cy, radius - 2.2f * density, fillPaint);

        // Centered bold white label
        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(Color.WHITE);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextSize((label.length() > 1 ? 11f : 12.5f) * density);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textY = cy - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(label, cx, textY, textPaint);

        return new BitmapDrawable(context.getResources(), bitmap);
    }
}
