package dev.campuspocket.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Ui {
    static final int BG = 0xfff7f8fc, WHITE = 0xffffffff, INK = 0xff1b1b2f, SUB = 0xff6b6b80;
    static final int ACCENT = 0xff5b5bd6, PALE = 0xffedefff, BORDER = 0xffe6e8f2;
    static final int DARK = 0xff23233d, LILAC = 0xffd9dbff, GREEN = 0xff2e7d32, MINT = 0xffe8f5e9;
    static final int RED_LIGHT = 0xff7b7bff, RED_DARK = 0xff4b4bc8;
    static final int APRICOT = 0xfffcecdf, AMBER = 0xff83421f;

    static int dp(Context c, float x) {
        return Math.round(x * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable shape(Context c, int color, int radius, int border) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(c, radius));
        if (border != 0) drawable.setStroke(dp(c, 1), border);
        return drawable;
    }

    static GradientDrawable gradientShape(Context c, int[] colors, int radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors);
        g.setCornerRadius(dp(c, radius));
        return g;
    }

    /** 带图标的区块标题（红底图标盒 + 标题）。 */
    static LinearLayout sectionTitle(Context c, String icon, String title) {
        LinearLayout row = row(c);
        row.addView(iconBox(c, icon, WHITE, ACCENT, 34));
        spaceX(row, 10);
        row.addView(text(c, title, 17, INK, true));
        return row;
    }

    /** 半透明胶囊徽章。 */
    static TextView badge(Context c, String value) {
        TextView v = text(c, value, 11, WHITE, true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(c, 11), dp(c, 5), dp(c, 11), dp(c, 5));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(c, 99));
        bg.setColor(0x33ffffff);
        bg.setStroke(dp(c, 1), 0x55ffffff);
        v.setBackground(bg);
        return v;
    }

    static RippleDrawable ripple(Context c, int fill, int round, int border) {
        return new RippleDrawable(ColorStateList.valueOf(0x221b1832), shape(c, fill, round, border),
                shape(c, WHITE, round, 0));
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static TextView text(Context c, String value, int size, int color, boolean bold) {
        TextView view = new TextView(c);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setLineSpacing(dp(c, 3), 1);
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    static TextView button(Context c, String name, boolean primary, Runnable action) {
        TextView v = text(c, name, 14, primary ? WHITE : ACCENT, true);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(c, 48));
        v.setPadding(dp(c, 13), dp(c, 10), dp(c, 13), dp(c, 10));
        if (primary) {
            GradientDrawable fill = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{RED_LIGHT, RED_DARK});
            fill.setCornerRadius(dp(c, 16));
            RippleDrawable ripple = new RippleDrawable(ColorStateList.valueOf(0x33ffffff),
                    fill, shape(c, WHITE, 16, 0));
            v.setBackground(ripple);
            v.setElevation(dp(c, 2));
        } else {
            v.setBackground(ripple(c, PALE, 16, 0));
        }
        v.setFocusable(true);
        v.setOnClickListener(w -> action.run());
        return v;
    }

    static void pad(View v, int h, int top, int bottom) {
        Context c = v.getContext();
        v.setPadding(dp(c, h), dp(c, top), dp(c, h), dp(c, bottom));
    }

    static void gap(LinearLayout l, int h) {
        l.addView(new View(l.getContext()), new LinearLayout.LayoutParams(1, dp(l.getContext(), h)));
    }

    static void spaceX(LinearLayout l, int w) {
        l.addView(new View(l.getContext()), new LinearLayout.LayoutParams(dp(l.getContext(), w), 1));
    }

    static void stretch(LinearLayout l, View v) {
        l.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
    }

    static void rule(LinearLayout l) {
        View line = new View(l.getContext());
        line.setBackgroundColor(BORDER);
        l.addView(line, new LinearLayout.LayoutParams(-1, dp(l.getContext(), 1)));
    }

    static LinearLayout card(Context c) {
        LinearLayout v = column(c);
        v.setBackground(shape(c, WHITE, 18, BORDER));
        v.setElevation(dp(c, 2));
        pad(v, 16, 17, 17);
        return v;
    }

    static EditText field(Context c, String hint, String value, boolean multiline) {
        EditText input = new EditText(c);
        input.setTextColor(INK);
        input.setHintTextColor(SUB);
        input.setHint(hint);
        input.setText(value);
        input.setTextSize(15);
        input.setBackground(shape(c, BG, 13, BORDER));
        if (multiline) {
            input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            input.setGravity(Gravity.TOP | Gravity.START);
            input.setMinLines(3);
            input.setMaxLines(10);
        } else {
            input.setSingleLine(true);
        }
        input.setMinHeight(dp(c, 48));
        pad(input, 13, 11, 11);
        return input;
    }

    static LinearLayout iconBox(Context c, String type, int fg, int bg, int size) {
        LinearLayout box = row(c);
        box.setGravity(Gravity.CENTER);
        box.setBackground(shape(c, bg, 12, 0));
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(c, size), dp(c, size)));
        box.addView(new Icon(c, type, fg), new LinearLayout.LayoutParams(dp(c, 22), dp(c, 22)));
        return box;
    }

    /** 柔光圆斑，用于 Hero 背景装饰。 */
    static final class Glow extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int color;

        Glow(Context c, int color) {
            super(c);
            this.color = color;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            float r = Math.min(getWidth(), getHeight()) / 2f;
            paint.setShader(new android.graphics.RadialGradient(
                    getWidth() / 2f, getHeight() / 2f, r,
                    new int[]{color, 0x00ffffff}, new float[]{0f, 1f},
                    android.graphics.Shader.TileMode.CLAMP));
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, r, paint);
        }
    }


    /** 陪伴小猫：纯绘制，无图片资源。 */
    static final class Cat extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);

        Cat(Context c) {
            super(c);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(dp(c, 1.6f));
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setColor(0xff2b2b45);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h * 0.58f, r = w * 0.33f;

            Path earL = new Path();
            earL.moveTo(cx - r * 0.92f, cy - r * 0.5f);
            earL.lineTo(cx - r * 0.58f, cy - r * 1.38f);
            earL.lineTo(cx - r * 0.12f, cy - r * 0.72f);
            earL.close();
            Path earR = new Path();
            earR.moveTo(cx + r * 0.92f, cy - r * 0.5f);
            earR.lineTo(cx + r * 0.58f, cy - r * 1.38f);
            earR.lineTo(cx + r * 0.12f, cy - r * 0.72f);
            earR.close();
            fill.setColor(0xffffffff);
            canvas.drawPath(earL, fill);
            canvas.drawPath(earR, fill);
            canvas.drawPath(earL, line);
            canvas.drawPath(earR, line);

            fill.setColor(0xffffc9c4);
            Path inL = new Path();
            inL.moveTo(cx - r * 0.78f, cy - r * 0.58f);
            inL.lineTo(cx - r * 0.58f, cy - r * 1.12f);
            inL.lineTo(cx - r * 0.32f, cy - r * 0.72f);
            inL.close();
            Path inR = new Path();
            inR.moveTo(cx + r * 0.78f, cy - r * 0.58f);
            inR.lineTo(cx + r * 0.58f, cy - r * 1.12f);
            inR.lineTo(cx + r * 0.32f, cy - r * 0.72f);
            inR.close();
            canvas.drawPath(inL, fill);
            canvas.drawPath(inR, fill);

            fill.setColor(0xffffffff);
            canvas.drawCircle(cx, cy, r, fill);
            canvas.drawCircle(cx, cy, r, line);

            fill.setColor(0xff2b2b45);
            canvas.drawCircle(cx - r * 0.4f, cy - r * 0.08f, r * 0.12f, fill);
            canvas.drawCircle(cx + r * 0.4f, cy - r * 0.08f, r * 0.12f, fill);
            fill.setColor(0xffffffff);
            canvas.drawCircle(cx - r * 0.36f, cy - r * 0.13f, r * 0.045f, fill);
            canvas.drawCircle(cx + r * 0.44f, cy - r * 0.13f, r * 0.045f, fill);

            fill.setColor(0xffff8a80);
            Path nose = new Path();
            nose.moveTo(cx - r * 0.1f, cy + r * 0.16f);
            nose.lineTo(cx + r * 0.1f, cy + r * 0.16f);
            nose.lineTo(cx, cy + r * 0.3f);
            nose.close();
            canvas.drawPath(nose, fill);

            canvas.drawLine(cx, cy + r * 0.3f, cx, cy + r * 0.42f, line);
            canvas.drawArc(cx - r * 0.26f, cy + r * 0.28f, cx + r * 0.02f, cy + r * 0.56f,
                    0, 90, false, line);
            canvas.drawArc(cx - r * 0.02f, cy + r * 0.28f, cx + r * 0.26f, cy + r * 0.56f,
                    90, 90, false, line);

            fill.setColor(0x33ff8a80);
            canvas.drawCircle(cx - r * 0.56f, cy + r * 0.2f, r * 0.16f, fill);
            canvas.drawCircle(cx + r * 0.56f, cy + r * 0.2f, r * 0.16f, fill);

            line.setStrokeWidth(dp(getContext(), 1.2f));
            canvas.drawLine(cx - r * 1.15f, cy + r * 0.05f, cx - r * 0.72f, cy + r * 0.12f, line);
            canvas.drawLine(cx - r * 1.15f, cy + r * 0.3f, cx - r * 0.72f, cy + r * 0.3f, line);
            canvas.drawLine(cx + r * 1.15f, cy + r * 0.05f, cx + r * 0.72f, cy + r * 0.12f, line);
            canvas.drawLine(cx + r * 1.15f, cy + r * 0.3f, cx + r * 0.72f, cy + r * 0.3f, line);
        }
    }

    static final class Icon extends View {
        private final String type;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Icon(Context c, String type, int color) {
            super(c);
            this.type = type;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.65f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas c) {
            c.scale(getWidth() / 24f, getHeight() / 24f);
            switch (type) {
                case "home":
                    path(c, 3,11, 12,3, 21,11);
                    path(c, 5,10, 5,21, 10,21, 10,15, 14,15, 14,21, 19,21, 19,10);
                    break;
                case "book":
                    path(c, 12,6, 8,4, 3,5, 3,18, 8,17, 12,20, 16,17, 21,18, 21,5, 16,4, 12,6, 12,20);
                    break;
                case "headphones":
                    c.drawArc(3, 3, 21, 21, 180, 180, false, paint);
                    c.drawRoundRect(3, 12, 7, 20, 2, 2, paint);
                    c.drawRoundRect(17, 12, 21, 20, 2, 2, paint);
                    break;
                case "mic":
                    c.drawRoundRect(9, 3, 15, 15, 3, 3, paint);
                    c.drawArc(5.5f, 7, 18.5f, 19.5f, 0, 180, false, paint);
                    path(c, 12,20, 12,22);
                    path(c, 9,22, 15,22);
                    break;
                case "list":
                    path(c, 3,6, 5,8, 8,4);
                    path(c, 11,6, 21,6);
                    path(c, 3,13, 5,15, 8,11);
                    path(c, 11,13, 21,13);
                    path(c, 11,20, 21,20);
                    break;
                case "wave":
                    path(c, 3,12, 6,12, 8,7, 11,17, 14,5, 17,14, 20,12, 22,12);
                    break;
                case "tune":
                    path(c, 3,6, 7,6); path(c, 11,6, 21,6);
                    path(c, 3,12, 13,12); path(c, 17,12, 21,12);
                    path(c, 3,18, 8,18); path(c, 12,18, 21,18);
                    c.drawCircle(9, 6, 2, paint); c.drawCircle(15, 12, 2, paint); c.drawCircle(10, 18, 2, paint);
                    break;
                case "arrow":
                    path(c, 6,12, 18,12); path(c, 13,7, 18,12, 13,17);
                    break;
                case "spark":
                    path(c, 12,2, 14.5f,9, 22,12, 14.5f,14.5f, 12,22, 9.5f,14.5f, 2,12, 9.5f,9, 12,2);
                    break;
                default:
                    c.drawCircle(12, 12, 8, paint);
            }
        }

        private void path(Canvas canvas, float... xy) {
            Path p = new Path();
            p.moveTo(xy[0], xy[1]);
            for (int i = 2; i < xy.length; i += 2) p.lineTo(xy[i], xy[i + 1]);
            canvas.drawPath(p, paint);
        }
    }
}
