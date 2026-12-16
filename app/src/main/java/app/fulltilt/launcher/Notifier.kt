package app.fulltilt.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/** The always-present notification that is the way into settings from the kiosk screen. */
object Notifier {
    private const val CHANNEL = "control"
    private const val ID = 1

    fun show(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "設定入口", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val drawer = PendingIntent.getActivity(
            ctx, 1,
            Intent(ctx, AppDrawerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("FullTilt 執行中")
            .setContentText("點這裡開啟設定（網址、引擎、方向、音量）")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (Prefs.of(ctx).getInt(Prefs.DRAWER, Prefs.DRAWER_OFF) != Prefs.DRAWER_OFF) {
            b.addAction(Notification.Action.Builder(null, "應用程式", drawer).build())
        }
        nm.notify(ID, b.build())
    }
}
