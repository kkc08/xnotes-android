package com.zenith.study

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.xnotes.EditorActivity
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

private const val ZENITH_REVISION_CHANNEL = "zenith_revision_reminders"
private const val ZENITH_REVISION_PREFIX = "zenith-revision-"

private data class RevisionReminder(val id: String, val name: String, val subject: String, val date: String)

private fun reminderSchedule(data: ZenithData): List<RevisionReminder> =
    if (!data.revisionEnabled) emptyList()
    else data.topics.mapNotNull { topic ->
        topic.nextReviewAt?.takeIf(::validZenithDate)?.let { RevisionReminder(topic.id, topic.name, topic.subject, it) }
    }.sortedBy(RevisionReminder::id)

internal fun syncZenithRevisionReminders(context: Context, previous: ZenithData?, next: ZenithData) {
    val scheduled = reminderSchedule(next)
    // Topic progress, attendance, and notes change often; don't cancel/re-enqueue every reminder
    // unless the actual notification payload or its due date changed.
    if (previous != null && reminderSchedule(previous) == scheduled) return

    val workManager = WorkManager.getInstance(context.applicationContext)
    val scheduledIds = scheduled.map(RevisionReminder::id).toSet()
    previous?.topics.orEmpty().filter { it.nextReviewAt != null && it.id !in scheduledIds }.forEach { topic ->
        workManager.cancelUniqueWork(ZENITH_REVISION_PREFIX + topic.id)
    }
    scheduled.forEach { topic ->
        val date = LocalDate.parse(topic.date)
        val dueAt = date.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val delay = (dueAt - System.currentTimeMillis()).coerceAtLeast(0)
        val request = OneTimeWorkRequestBuilder<ZenithRevisionReminderWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("topicId" to topic.id, "topicName" to topic.name, "subject" to topic.subject, "reviewDate" to date.toString()))
            .addTag(ZENITH_REVISION_PREFIX + topic.id)
            .build()
        workManager.enqueueUniqueWork(ZENITH_REVISION_PREFIX + topic.id, ExistingWorkPolicy.REPLACE, request)
    }
}

internal class ZenithRevisionReminderWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val topicName = inputData.getString("topicName") ?: return Result.failure()
        val subject = inputData.getString("subject").orEmpty()
        val reviewDate = inputData.getString("reviewDate").orEmpty()
        val manager = ContextCompat.getSystemService(applicationContext, NotificationManager::class.java) ?: return Result.success()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(ZENITH_REVISION_CHANNEL, "Study revision", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Reminders for chapters scheduled in Zenith revision"
            })
        }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return Result.success()
        val openApp = Intent(applicationContext, EditorActivity::class.java)
            .putExtra("openZenithRevision", true)
            .putExtra("zenithTopicId", inputData.getString("topicId"))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pendingIntent = PendingIntent.getActivity(applicationContext, inputData.getString("topicId").orEmpty().hashCode(), openApp, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(applicationContext, ZENITH_REVISION_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Time to revise: $topicName")
            .setContentText(if (subject.isBlank()) "Your Zenith revision is due today." else "$subject · your Zenith revision is due today.")
            .setStyle(NotificationCompat.BigTextStyle().bigText("Review $topicName${if (subject.isBlank()) "" else " · $subject"}. Scheduled for $reviewDate."))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        manager.notify(inputData.getString("topicId").orEmpty().hashCode(), notification)
        return Result.success()
    }
}
