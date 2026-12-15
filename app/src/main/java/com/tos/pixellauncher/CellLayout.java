package com.tos.pixellauncher;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** Une page d'accueil : grille COLS x ROWS où chaque enfant occupe un bloc de cases. */
public class CellLayout extends ViewGroup {
    public static final int COLS = 4;
    public static final int ROWS = 5;

    public static class LP extends ViewGroup.LayoutParams {
        public int col, row, spanX, spanY;

        public LP(int col, int row, int spanX, int spanY) {
            super(WRAP_CONTENT, WRAP_CONTENT);
            this.col = col;
            this.row = row;
            this.spanX = spanX;
            this.spanY = spanY;
        }
    }

    public CellLayout(Context c) {
        super(c);
    }

    public float cellW() {
        return (getWidth() - getPaddingLeft() - getPaddingRight()) / (float) COLS;
    }

    public float cellH() {
        return (getHeight() - getPaddingTop() - getPaddingBottom()) / (float) ROWS;
    }

    @Override
    protected void onMeasure(int wms, int hms) {
        int w = MeasureSpec.getSize(wms);
        int h = MeasureSpec.getSize(hms);
        setMeasuredDimension(w, h);
        float cw = (w - getPaddingLeft() - getPaddingRight()) / (float) COLS;
        float ch = (h - getPaddingTop() - getPaddingBottom()) / (float) ROWS;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            LP lp = (LP) v.getLayoutParams();
            v.measure(MeasureSpec.makeMeasureSpec(Math.round(cw * lp.spanX), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(Math.round(ch * lp.spanY), MeasureSpec.EXACTLY));
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        float cw = ((r - l) - getPaddingLeft() - getPaddingRight()) / (float) COLS;
        float ch = ((b - t) - getPaddingTop() - getPaddingBottom()) / (float) ROWS;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            LP lp = (LP) v.getLayoutParams();
            int left = getPaddingLeft() + Math.round(lp.col * cw);
            int top = getPaddingTop() + Math.round(lp.row * ch);
            v.layout(left, top, left + v.getMeasuredWidth(), top + v.getMeasuredHeight());
        }
    }

    @Override
    protected boolean checkLayoutParams(ViewGroup.LayoutParams p) {
        return p instanceof LP;
    }

    @Override
    protected ViewGroup.LayoutParams generateDefaultLayoutParams() {
        return new LP(0, 0, 1, 1);
    }

    @Override
    protected ViewGroup.LayoutParams generateLayoutParams(ViewGroup.LayoutParams p) {
        return new LP(0, 0, 1, 1);
    }
}
