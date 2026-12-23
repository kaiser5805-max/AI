package com.babygpt.voice

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import java.util.Calendar

class DailyCheckInReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val prefs = context.getSharedPreferences("jarvis_preferences", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("daily_checkin_enabled", false)) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "jarvis_daily_checkin"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "자비스 일상 안부", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val messages = arrayOf(
            "오늘 하루는 어때요? 잠깐 수다 떨어요 🙂",
            "문득 안부가 궁금해졌어요. 오늘은 어떤 하루예요?",
            "잠깐 쉬어가도 좋겠어요. 자비스랑 이야기할까요?",
            "오늘 있었던 재밌는 일 하나만 들려줘요!"
        )
        val day = Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
        val contentIntent = PendingIntent.getActivity(
            context, 2001, Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("자비스")
            .setContentText(messages[day % messages.size])
            .setStyle(NotificationCompat.BigTextStyle().bigText(messages[day % messages.size]))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        manager.notify(2001, notification)
    }

    companion object {
        fun cancel(context: Context) {
            val prefs = context.getSharedPreferences("jarvis_preferences", Context.MODE_PRIVATE)
            prefs.edit().putBoolean("daily_checkin_enabled", false).apply()
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = PendingIntent.getBroadcast(
                context, 2001, Intent(context, DailyCheckInReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarm.cancel(intent)
            val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notifications.cancel(2001)
        }

        fun schedule(context: Context) {
            val prefs = context.getSharedPreferences("jarvis_preferences", Context.MODE_PRIVATE)
            prefs.edit().putBoolean("daily_checkin_enabled", true).apply()
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = PendingIntent.getBroadcast(
                context, 2001, Intent(context, DailyCheckInReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val now = Calendar.getInstance()
            val next = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 10)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= now.timeInMillis) add(Calendar.DAY_OF_YEAR, 1)
            }
            alarm.setInexactRepeating(
                AlarmManager.RTC_WAKEUP, next.timeInMillis,
                AlarmManager.INTERVAL_DAY, intent
            )
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences("jarvis_preferences", Context.MODE_PRIVATE)
        if (prefs.getBoolean("daily_checkin_enabled", false)) DailyCheckInReceiver.schedule(context)
    }
}
