package com.tos.pixellauncher;

import android.app.Notification;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.HashSet;
import java.util.Set;

/** Suit les notifications actives pour afficher les pastilles sur les icônes. */
public class NotifService extends NotificationListenerService {
    public static final Set<String> active = new HashSet<>();
    public static Runnable onChange;

    private void recompute() {
        Set<String> n = new HashSet<>();
        try {
            StatusBarNotification[] arr = getActiveNotifications();
            if (arr != null) {
                for (StatusBarNotification sbn : arr) {
                    int f = sbn.getNotification().flags;
                    boolean ongoing = (f & Notification.FLAG_ONGOING_EVENT) != 0;
                    boolean summary = (f & Notification.FLAG_GROUP_SUMMARY) != 0;
                    if (!ongoing && !summary) n.add(sbn.getPackageName());
                }
            }
        } catch (Exception ignored) {
        }
        active.clear();
        active.addAll(n);
        if (onChange != null) onChange.run();
    }

    @Override
    public void onListenerConnected() {
        recompute();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        recompute();
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        recompute();
    }
}
