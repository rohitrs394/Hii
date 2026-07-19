package com.example

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

class NovaNotificationListenerService : NotificationListenerService() {
    companion object {
        private var instance: NovaNotificationListenerService? = null
        fun getInstance(): NovaNotificationListenerService? = instance
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        Log.d("NOVA_NOTIF_SERVICE", "Notification Listener Service Created")
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) {
            instance = null
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        Log.d("NOVA_NOTIF_SERVICE", "Notification posted from: ${sbn?.packageName}")
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        Log.d("NOVA_NOTIF_SERVICE", "Notification removed: ${sbn?.packageName}")
    }
}
