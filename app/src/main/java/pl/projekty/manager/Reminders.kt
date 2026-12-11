package pl.projekty.manager

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.json.JSONArray
import java.io.File
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** Ustawienia asystenta (SharedPreferences). */
class AssistantPrefs(context: Context) {
    private val sp = context.getSharedPreferences("asystent", Context.MODE_PRIVATE)

    var remindersEnabled: Boolean
        get() = sp.getBoolean("reminders", true)
        set(v) = sp.edit().putBoolean("reminders", v).apply()

    var reminderHour: Int
        get() = sp.getInt("hour", 8)
        set(v) = sp.edit().putInt("hour", v).apply()

    var lastReview: Long
        get() = sp.getLong("lastReview", 0L)
        set(v) = sp.edit().putLong("lastReview", v).apply()

    var permissionAsked: Boolean
        get() = sp.getBoolean("permAsked", false)
        set(v) = sp.edit().putBoolean("permAsked", v).apply()

    /** Podpowiedzi ukryte przyciskiem „Nie teraz” – klucz -> do kiedy ukryte. */
    fun snoozedUntil(key: String): Long = sp.getLong("snooze_$key", 0L)
    fun snooze(key: String, days: Int) = sp.edit().putLong("snooze_$key", System.currentTimeMillis() + days * DAY_MS).apply()
}

object Reminders {
    const val CHANNEL = "asystent"
    private const val WORK = "codzienne-podsumowanie"
    const val EXTRA_OPEN_ASSISTANT = "open_assistant"

    fun hasPermission(context: Context) =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Planuje (lub wyłącza) codzienne podsumowanie o wybranej godzinie. */
    fun schedule(context: Context) {
        val prefs = AssistantPrefs(context)
        val wm = WorkManager.getInstance(context)
        if (!prefs.remindersEnabled) { wm.cancelUniqueWork(WORK); return }
        val now = Calendar.getInstance()
        val next = (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, prefs.reminderHour); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (!after(now)) add(Calendar.DAY_OF_MONTH, 1)
        }
        val req = PeriodicWorkRequestBuilder<DigestWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(next.timeInMillis - now.timeInMillis, TimeUnit.MILLISECONDS)
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Asystent projektów", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Codzienne podsumowanie: zadania na dziś, zaległości, kamienie milowe"
            }
        )
    }

    /** Wczytuje projekty bezpośrednio z pliku (worker działa bez ekranu aplikacji). */
    fun loadProjects(context: Context): List<Project> = runCatching {
        val f = File(context.filesDir, "projects.json")
        if (!f.exists()) return emptyList()
        val arr = JSONArray(f.readText())
        (0 until arr.length()).map { Project.fromJson(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    /**
     * Osobne powiadomienia o kamieniach milowych: 3 dni przed, dzień przed, w dniu,
     * a gdy kamień się spóźnia – co 3 dni (maks. przez 2 tygodnie). Zwraca liczbę powiadomień.
     */
    @SuppressLint("MissingPermission")
    fun milestoneReminders(context: Context, now: Long = System.currentTimeMillis()): Int {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return 0
        ensureChannel(context)
        val today = startOfDay(now)
        var n = 0
        for (p in loadProjects(context).filter { it.status == ProjectStatus.ACTIVE }) {
            val fc by lazy { Scheduler.forecast(p, now) }
            for (m in p.milestones.filter { !it.done }) {
                val date = m.date ?: fc.milestoneEnd[m.id] ?: continue
                val left = daysBetween(today, date)
                val remind = left in setOf(3, 1, 0) || (left < 0 && left >= -14 && (-left == 1 || -left % 3 == 0))
                if (!remind) continue
                val (title, text) = Morale.milestoneReminder(p, m, left)
                val intent = Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(EXTRA_OPEN_ASSISTANT, true)
                val pi = PendingIntent.getActivity(context, m.id.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val notif = NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(title)
                    .setContentText(text.lineSequence().lastOrNull() ?: "")
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build()
                NotificationManagerCompat.from(context).notify(("ms" + m.id).hashCode(), notif)
                n++
            }
        }
        return n
    }

    /** Pokazuje podsumowanie; zwraca false, gdy nie było o czym przypominać. */
    @SuppressLint("MissingPermission")
    fun showDigest(context: Context, force: Boolean = false): Boolean {
        if (!hasPermission(context)) return false
        val (title, text) = Assistant.digest(loadProjects(context))
            ?: if (force) ("Wszystko pod kontrolą" to "Brak zaległości i zadań na dziś. Dobry moment, żeby zaplanować kolejne kroki.") else return false
        ensureChannel(context)
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_OPEN_ASSISTANT, true)
        val pi = PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text.lineSequence().firstOrNull() ?: "")
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        NotificationManagerCompat.from(context).notify(1001, n)
        return true
    }
}

class DigestWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (AssistantPrefs(applicationContext).remindersEnabled) {
            Reminders.showDigest(applicationContext)
            Reminders.milestoneReminders(applicationContext)
        }
        return Result.success()
    }
}
