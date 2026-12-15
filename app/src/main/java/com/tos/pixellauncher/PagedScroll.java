package com.tos.pixellauncher;

import android.content.Context;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;

/** Défilement horizontal page par page (aimantation sur la page la plus proche). */
public class PagedScroll extends HorizontalScrollView {
    private int lastFling = 0;

    public PagedScroll(Context c) {
        super(c);
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setFillViewport(true);
    }

    public int getPage() {
        int w = getWidth();
        return w == 0 ? 0 : Math.round(getScrollX() / (float) w);
    }

    public int pageCount() {
        ViewGroup c = (ViewGroup) getChildAt(0);
        return c == null ? 0 : c.getChildCount();
    }

    public void goToPage(int p, boolean animate) {
        int w = getWidth();
        int max = Math.max(0, pageCount() - 1);
        int x = Math.max(0, Math.min(p, max)) * w;
        if (animate) smoothScrollTo(x, 0);
        else scrollTo(x, 0);
    }

    @Override
    public void fling(int velocityX) {
        lastFling = velocityX;
        super.fling(velocityX);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        boolean r = super.onTouchEvent(ev);
        int a = ev.getActionMasked();
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            snap();
        }
        return r;
    }

    private void snap() {
        int w = getWidth();
        if (w == 0) return;
        float base = getScrollX() / (float) w;
        int t;
        if (lastFling > 600) t = (int) Math.ceil(base);
        else if (lastFling < -600) t = (int) Math.floor(base);
        else t = Math.round(base);
        lastFling = 0;
        t = Math.max(0, Math.min(t, Math.max(0, pageCount() - 1)));
        smoothScrollTo(t * w, 0);
    }
}
