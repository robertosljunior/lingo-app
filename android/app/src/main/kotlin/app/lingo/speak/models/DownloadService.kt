package app.lingo.speak.models

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.lingo.speak.LingoApp
import app.lingo.speak.MainActivity
import app.lingo.speak.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps the one-time download alive while the phone is used for something else. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var work: Job? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val store = (application as LingoApp).kit.store
        if (i?.action == STOP) {
            work?.cancel()
            stopSelf()
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Preparando o Lingo", NotificationManager.IMPORTANCE_LOW))
        ServiceCompat.startForeground(this, 1, notification("Preparando…", 0, true), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val ids = i?.getStringArrayExtra(PACKS)?.toList().orEmpty()
        val mobile = i?.getBooleanExtra(MOBILE, false) == true
        work?.cancel()
        work = scope.launch {
            val show = launch {
                var last = -1
                store.state.collect { states ->
                    val total = ids.sumOf { store.catalog[it].bytes }
                    val done = ids.sumOf { id ->
                        when (val s = states[id]) {
                            is PackState.Downloading -> s.done
                            is PackState.Checking -> s.total
                            is PackState.Failed -> s.done
                            PackState.Ready -> store.catalog[id].bytes
                            else -> 0L
                        }
                    }
                    val percent = if (total == 0L) 0 else (done * 100 / total).toInt()
                    if (percent != last) {
                        last = percent
                        getSystemService(NotificationManager::class.java).notify(1, notification("$percent% pronto", percent, false))
                    }
                }
            }
            store.download(ids, mobile)
            show.cancel()
            ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Android 15 limits this kind of work per day; the download resumes where it stopped. */
    override fun onTimeout(startId: Int, type: Int) {
        work?.cancel()
        stopSelf()
    }

    private fun notification(text: String, percent: Int, waiting: Boolean): Notification = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat).setContentTitle("Preparando o Lingo").setContentText(text).setProgress(100, percent, waiting).setOngoing(true).setOnlyAlertOnce(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "download"
        private const val PACKS = "packs"
        private const val MOBILE = "mobile"
        private const val STOP = "stop"

        fun start(c: Context, packs: List<String>, mobileData: Boolean) {
            c.startForegroundService(Intent(c, DownloadService::class.java).putExtra(PACKS, packs.toTypedArray()).putExtra(MOBILE, mobileData))
        }

        fun stop(c: Context) {
            c.startService(Intent(c, DownloadService::class.java).setAction(STOP))
        }
    }
}
