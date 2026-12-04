package com.example.zombie_map

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * « Mode poche » : pendant une partie, ce service au premier plan garde l'appli active écran
 * éteint (GPS, boucle de jeu, vibrations d'alerte). Il ne fait rien d'autre : la partie elle-même
 * reste gérée par [MainActivity]. Une notification permet de revenir au jeu.
 */
class GameService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, buildNotification())
        }
        if (wakeLock == null) {
            // Sans ce verrou, le processeur peut s'endormir écran éteint et la partie se figer
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RunningMap:game")
                .apply { acquire(MAX_GAME_MS) }
        }
        return START_NOT_STICKY // si Android tue l'appli, la partie est perdue : inutile de relancer le service
    }

    override fun onDestroy() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        // Même effet que l'icône de l'appli : ramène la partie en cours au premier plan
        val open = packageManager.getLaunchIntentForPackage(packageName)!!.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        val pending = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_run)
            .setColor(ContextCompat.getColor(this, R.color.toxic))
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setUsesChronometer(true)
            .setWhen(System.currentTimeMillis())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(pending)
            .build()
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "game"
        private const val NOTIFICATION_ID = 1
        /** Sécurité : le verrou se relâche de lui-même après 4 h. */
        private const val MAX_GAME_MS = 4 * 60 * 60 * 1000L

        /** Retourne false si Android refuse (appli déjà en arrière-plan, permission retirée…). */
        fun start(context: Context): Boolean = try {
            ContextCompat.startForegroundService(context, Intent(context, GameService::class.java))
            true
        } catch (e: IllegalStateException) {
            false
        } catch (e: SecurityException) {
            false
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, GameService::class.java))
        }
    }
}
