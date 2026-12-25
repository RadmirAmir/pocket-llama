package dev.pocketllama.photo;

import android.content.Context;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** A single view hierarchy keeps the live TextureView attached during window changes. */
final class ScanViewport extends ViewGroup {
    private final View header, stage, shutter;
    private final LinearLayout options;
    private final ScrollView settings;
    private int rail;

    ScanViewport(
            Context context,
            View header,
            View stage,
            View edges,
            View light,
            View hint,
            View shutter) {
        super(context);
        this.header = header;
        this.stage = stage;
        this.shutter = shutter;
        addView(header);
        addView(stage);

        options = new LinearLayout(context);
        options.setGravity(Gravity.CENTER_VERTICAL);
        edges.setMinimumHeight(dp(52));
        options.addView(edges, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        options.addView(light);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(options);
        content.addView(hint);
        settings = new ScrollView(context);
        settings.setFillViewport(true);
        settings.addView(content, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        addView(settings);
        shutter.setMinimumHeight(dp(64));
        addView(shutter);
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    private static int exact(int pixels) {
        return MeasureSpec.makeMeasureSpec(Math.max(0, pixels), MeasureSpec.EXACTLY);
    }

    private static int atMost(int pixels) {
        return MeasureSpec.makeMeasureSpec(Math.max(0, pixels), MeasureSpec.AT_MOST);
    }

    static int sideWidth(int width, int height, float density) {
        if (width < 460 * density || width <= height) return 0;
        return Math.min(Math.round(336 * density), Math.max(Math.round(216 * density), width / 3));
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int height = MeasureSpec.getSize(heightSpec);
        setMeasuredDimension(width, height);
        int w = Math.max(0, width - getPaddingLeft() - getPaddingRight());
        int h = Math.max(0, height - getPaddingTop() - getPaddingBottom());
        rail = sideWidth(w, h, getResources().getDisplayMetrics().density);
        int controls = rail == 0 ? w : rail;
        header.measure(exact(w), atMost(Math.min(dp(92), h / 3)));
        int body = h - header.getMeasuredHeight();
        shutter.measure(exact(controls), atMost(Math.min(dp(110), body / 2)));
        int remaining = body - shutter.getMeasuredHeight();
        // Large text and narrow split windows may need scrollable instructions. Keep the
        // navigation and capture controls outside the scroll area and reserve a viewfinder.
        boolean stack = controls < dp(320);
        int direction = stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL;
        if (options.getOrientation() != direction) {
            options.setOrientation(direction);
            LinearLayout.LayoutParams toggle =
                    (LinearLayout.LayoutParams) options.getChildAt(0).getLayoutParams();
            toggle.width = stack ? LayoutParams.MATCH_PARENT : 0;
            toggle.weight = stack ? 0 : 1;
            options.getChildAt(1).getLayoutParams().width =
                    stack ? LayoutParams.MATCH_PARENT : LayoutParams.WRAP_CONTENT;
        }
        if (rail == 0) {
            settings.measure(exact(w), atMost(remaining - Math.min(dp(240), remaining / 2)));
            stage.measure(exact(w), exact(remaining - settings.getMeasuredHeight()));
        } else {
            settings.measure(exact(rail), exact(remaining));
            stage.measure(exact(w - rail - dp(12)), exact(body));
        }
    }

    private static void place(View view, int left, int top) {
        view.layout(left, top, left + view.getMeasuredWidth(), top + view.getMeasuredHeight());
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int x = getPaddingLeft();
        int y = getPaddingTop();
        place(header, x, y);
        y += header.getMeasuredHeight();
        place(stage, x, y);
        if (rail == 0) y += stage.getMeasuredHeight();
        else x = getWidth() - getPaddingRight() - rail;
        place(settings, x, y);
        place(shutter, x, y + settings.getMeasuredHeight());
    }

    static Size fit(Size input, int relative, int width, int height) {
        double ratio = (double) input.getWidth() / input.getHeight();
        if (relative % 180 != 0) ratio = 1 / ratio;
        int w = width, h = (int) Math.round(w / ratio);
        if (h > height) {
            h = height;
            w = (int) Math.round(h * ratio);
        }
        return new Size(Math.max(1, w), Math.max(1, h));
    }
}
