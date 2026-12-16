// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.widget.Toast
import app.bliola.extension.discord.settings.appContext
import app.bliola.extension.discord.settings.postMain
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private const val CHANNEL_ID = "bliola_attachment_uploads"
private const val ACTION_CANCEL_UPLOAD = "app.bliola.action.CANCEL_ATTACHMENT_UPLOAD"
private const val EXTRA_NOTIFICATION_ID = "notification_id"

/**
 * Surfaces attachment upload progress in a silent cancellable notification and reports outcomes via [Toast].
 */
internal object UploadNotifier : AttachmentFeedback {
    private val nextId = AtomicInteger(42_000)
    private val channelReady = AtomicBoolean()
    private val receiverRegistered = AtomicBoolean()
    private val cancelCallbacks = ConcurrentHashMap<Int, () -> Unit>()

    override fun onUploadStart(title: String, onCancel: () -> Unit): AttachmentFeedback.UploadHandle {
        val app = appContext() ?: return NoOpHandle
        val notificationId = nextId.getAndIncrement()
        cancelCallbacks[notificationId] = onCancel
        ensureChannel(app)
        ensureReceiver(app)
        val posted = showProgress(app, notificationId, title, 0, indeterminate = true, cancellable = true)
        toast(app, title)
        return object : AttachmentFeedback.UploadHandle {
            private val dismissed = AtomicBoolean()
            private var lastTitle = title
            private var lastPercent = -1
            private var lastCancellable = true

            override fun update(title: String, percent: Int, cancellable: Boolean) {
                if (dismissed.get()) return
                if (!cancellable) cancelCallbacks.remove(notificationId)
                val clamped = percent.coerceIn(0, 100)
                val titleChanged = title != lastTitle
                val cancelChanged = cancellable != lastCancellable
                if (!titleChanged && !cancelChanged && clamped != 100 && lastPercent >= 0 && kotlin.math.abs(clamped - lastPercent) < 2) {
                    return
                }
                lastTitle = title
                lastPercent = clamped
                lastCancellable = cancellable
                if (dismissed.get()) return
                val updated = showProgress(app, notificationId, title, clamped, indeterminate = false, cancellable = cancellable)
                if (!updated && !posted && titleChanged) {
                    toast(app, title)
                }
            }

            override fun dismiss() {
                if (!dismissed.compareAndSet(false, true)) return
                cancelCallbacks.remove(notificationId)
                runCatching { notificationManager(app)?.cancel(notificationId) }
            }
        }
    }

    override fun onSuccess(message: String) {
        val app = appContext() ?: return
        toast(app, message)
    }

    override fun onError(message: String) {
        val app = appContext() ?: return
        toast(app, message, long = true)
    }

    @SuppressLint("MissingPermission", "NotificationPermission")
    private fun showProgress(
        app: Application,
        notificationId: Int,
        title: String,
        percent: Int,
        indeterminate: Boolean,
        cancellable: Boolean
    ): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return runCatching {
            val manager = notificationManager(app) ?: return false
            if (!manager.areNotificationsEnabled()) return false
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(app, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(app)
            }
            builder
                .setSmallIcon(smallIcon(app))
                .setContentTitle(title)
                .setContentText(if (indeterminate) "Preparing…" else "$percent%")
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, percent, indeterminate)

            if (cancellable) {
                val cancelIntent = Intent(ACTION_CANCEL_UPLOAD)
                    .setPackage(app.packageName)
                    .putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                val pending = PendingIntent.getBroadcast(app, notificationId, cancelIntent, flags)
                builder.addAction(Notification.Action.Builder(null, "Cancel", pending).build())
            }

            manager.notify(notificationId, builder.build())
            true
        }.onFailure { error ->
            Log.w("Bliola", "Could not post upload progress notification", error)
        }.getOrDefault(false)
    }

    private fun ensureChannel(app: Application) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (!channelReady.compareAndSet(false, true)) return
        runCatching {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Attachment uploads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress while uploading replacement or added message attachments."
                setShowBadge(false)
            }
            notificationManager(app)?.createNotificationChannel(channel)
        }
    }

    private fun ensureReceiver(app: Application) {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val id = intent?.getIntExtra(EXTRA_NOTIFICATION_ID, -1) ?: return
                if (id < 0) return
                val callback = cancelCallbacks.remove(id)
                if (callback != null) {
                    callback.invoke()
                } else {
                    // Dismiss an orphaned ongoing notification left over from a previous process.
                    runCatching { notificationManager(app)?.cancel(id) }
                }
            }
        }
        val filter = IntentFilter(ACTION_CANCEL_UPLOAD)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                app.registerReceiver(receiver, filter)
            }
        }
    }

    private fun smallIcon(app: Application): Int {
        val resources = app.resources
        val resPkg = runCatching { resources.getResourcePackageName(app.applicationInfo.icon) }
            .getOrDefault(app.packageName)
        for (name in listOf("ic_notification_message_24dp", "ic_bliola", "ic_notification_24dp")) {
            val id = resources.getIdentifier(name, "drawable", resPkg)
            if (id != 0) return id
        }
        return app.applicationInfo.icon
    }

    private fun notificationManager(app: Application): NotificationManager? =
        app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    private fun toast(app: Application, text: String, long: Boolean = false) {
        postMain {
            Toast.makeText(app, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        }
    }

    private object NoOpHandle : AttachmentFeedback.UploadHandle {
        override fun update(title: String, percent: Int, cancellable: Boolean) {}
        override fun dismiss() {}
    }
}
