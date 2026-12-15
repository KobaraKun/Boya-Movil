package es.boya.movil

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat

/** «Hacer sonar el móvil»: tono de alarma a todo volumen hasta que lo pares (o 60 s). */
object Ring {
    @Volatile var active = false
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var prevVolume = -1
    private var appCtx: Context? = null
    private val autoStop = Runnable { appCtx?.let { stop(it) } }

    fun set(ctx: Context, on: Boolean) {
        val app = ctx.applicationContext
        main.post { if (on) start(app) else stop(app) }
    }

    private fun start(app: Context) {
        if (active) return
        appCtx = app
        try {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            prevVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
            val uri = RingtoneManager.getActualDefaultRingtoneUri(app, RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            )
            mp.setDataSource(app, uri)
            mp.isLooping = true
            mp.prepare()
            mp.start()
            player = mp
            active = true
            Status.ringing = true
            main.postDelayed(autoStop, 60_000)
            showNotification(app)
            Sender.enqueue(app, "ping")
        } catch (e: Exception) {
            restoreVolume(app)
            active = false
            Status.ringing = false
        }
    }

    fun stop(app: Context) {
        main.removeCallbacks(autoStop)
        try { player?.stop() } catch (e: Exception) { /* nada */ }
        try { player?.release() } catch (e: Exception) { /* nada */ }
        player = null
        restoreVolume(app)
        val was = active
        active = false
        Status.ringing = false
        Notif.cancel(app, Notif.ID_RING)
        if (was) Sender.enqueue(app, "ping")
    }

    private fun restoreVolume(app: Context) {
        try {
            if (prevVolume >= 0) (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).setStreamVolume(AudioManager.STREAM_ALARM, prevVolume, 0)
        } catch (e: Exception) { /* nada */ }
        prevVolume = -1
    }

    private fun showNotification(app: Context) {
        Notif.ensureChannels(app)
        val stop = PendingIntent.getBroadcast(
            app, 0, Intent(app, StopRingReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(
            app, 1, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = NotificationCompat.Builder(app, Notif.CH_RING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Boya Móvil está sonando")
            .setContentText("Tu PC ha hecho sonar este móvil.")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .addAction(0, "Parar", stop)
        Notif.post(app, Notif.ID_RING, b)
    }
}

class StopRingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Ring.stop(context)
    }
}
