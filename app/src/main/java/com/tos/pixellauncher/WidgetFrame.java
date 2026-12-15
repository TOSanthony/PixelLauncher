package com.tos.pixellauncher;

import android.content.Context;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

/** Conteneur d'un widget : détecte l'appui long sans gêner les clics du widget. */
public class WidgetFrame extends FrameLayout {
    private Runnable onLongPress;
    private float downX, downY;
    private final int slop;
    private final Runnable fire = new Runnable() {
        @Override
        public void run() {
            if (onLongPress != null) onLongPress.run();
        }
    };

    public WidgetFrame(Context c) {
        super(c);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
    }

    public void setOnLongPress(Runnable r) {
        onLongPress = r;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                postDelayed(fire, ViewConfiguration.getLongPressTimeout());
                break;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(ev.getX() - downX) > slop || Math.abs(ev.getY() - downY) > slop) {
                    removeCallbacks(fire);
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(fire);
                break;
            default:
                break;
        }
        return false;
    }
}
