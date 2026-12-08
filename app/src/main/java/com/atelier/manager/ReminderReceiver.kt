package com.atelier.manager

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val pendingResult = goAsync()
            Thread {
                try {
                    val db = AtelierDb(context.applicationContext)
                    val scheduler = ReminderScheduler(context.applicationContext)
                    db.all().forEach { order ->
                        scheduler.schedule(
                            orderId = order.id,
                            customer = order.customer,
                            item = order.item,
                            due = order.due,
                            fitting = order.fitting,
                            status = order.status
                        )
                    }
                    db.close()
                } finally {
                    pendingResult.finish()
                }
            }.start()
            return
        }

        val title = intent.getStringExtra("title") ?: "موعد تسليم قريب"
        val message = intent.getStringExtra("message") ?: "راجعي طلبات الأتيليه"
        val notificationId = intent.getIntExtra("notificationId", System.currentTimeMillis().toInt())

        ReminderNotifier(context.applicationContext).showDeadlineNotification(
            title = title,
            message = message,
            notificationId = notificationId
        )
    }
}

class ReminderNotifier(private val context: Context) {
    fun showDeadlineNotification(title: String, message: String, notificationId: Int) {
        val channelId = "atelier_deadlines"
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "تذكيرات المواعيد",
                NotificationManager.IMPORTANCE_HIGH
            )
            manager.createNotificationChannel(channel)
        }

        val appIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openApp = PendingIntent.getActivity(
            context,
            notificationId,
            appIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openApp)
            .build()

        manager.notify(notificationId, notification)
    }
}
