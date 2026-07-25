package com.gra.bookdigest.summary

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
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.gra.bookdigest.MainActivity
import com.gra.bookdigest.R
import com.gra.bookdigest.data.LibraryRepository
import com.gra.bookdigest.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Пересказ идёт в foreground-службе: это единственный способ, при котором
 * Android не убьёт долгий счёт, когда пользователь свернёт приложение или
 * погасит экран. Книга на 400 страниц считается десятки минут.
 */
class SummaryService : Service() {

    private val scope = CoroutineScope(SupervisorJob())
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                job?.cancel()
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val bookId = intent?.getLongExtra(EXTRA_BOOK_ID, -1L) ?: -1L
        if (bookId <= 0) {
            stopSelf()
            return START_NOT_STICKY
        }

        startInForeground(getString(R.string.notification_preparing), 0, 0)

        val controller = controller(applicationContext)
        job?.cancel()
        job = scope.launch {
            val progressJob = launch {
                controller.state.collect { state ->
                    if (state.running && state.total > 0) {
                        updateNotification(
                            text = getString(R.string.notification_progress, state.done, state.total),
                            done = state.done,
                            total = state.total,
                        )
                    }
                }
            }
            try {
                controller.summarize(bookId)
            } catch (_: Exception) {
                // Подробности уже записаны в лог и в состояние; служба просто завершается.
            } finally {
                progressJob.cancel()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun startInForeground(text: String, done: Int, total: Int) {
        val notification = buildNotification(text, done, total)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String, done: Int, total: Int) {
        val manager = NotificationManagerCompat.from(this)
        if (manager.areNotificationsEnabled()) {
            try {
                manager.notify(NOTIFICATION_ID, buildNotification(text, done, total))
            } catch (_: SecurityException) {
                // Разрешение на уведомления отозвано — пересказ продолжается молча.
            }
        }
    }

    private fun buildNotification(text: String, done: Int, total: Int): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, SummaryService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.action_stop), stop)
            .apply { if (total > 0) setProgress(total, done, false) }
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "summarization"
        private const val NOTIFICATION_ID = 1001
        private const val EXTRA_BOOK_ID = "book_id"
        private const val ACTION_STOP = "com.gra.bookdigest.STOP"

        /**
         * Контроллер один на процесс: интерфейс и служба должны видеть один и
         * тот же прогресс, а модель — существовать в памяти в одном экземпляре.
         */
        @Volatile
        private var sharedController: SummaryController? = null

        fun controller(context: Context): SummaryController =
            sharedController ?: synchronized(this) {
                sharedController ?: SummaryController(
                    context = context.applicationContext,
                    repository = LibraryRepository(context.applicationContext),
                    settingsStore = SettingsStore(context.applicationContext),
                ).also { sharedController = it }
            }

        fun start(context: Context, bookId: Long) {
            val intent = Intent(context, SummaryService::class.java).putExtra(EXTRA_BOOK_ID, bookId)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, SummaryService::class.java).setAction(ACTION_STOP))
        }
    }
}
