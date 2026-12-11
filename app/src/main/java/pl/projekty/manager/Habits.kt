package pl.projekty.manager

import android.annotation.SuppressLint
import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.TimeUnit

/* ============================================================
 *  Nawyki z przypomnieniami (np. nauka języka, trening)
 * ============================================================ */

data class Habit(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    /** Co chcesz osiągnąć, np. „poziom B1”. */
    val goalName: String = "",
    /** Ile sesji potrzeba do celu (0 = bez celu liczbowego, tylko przypomnienia). */
    val target: Int = 0,
    /** Dni tygodnia (Calendar.SUNDAY..SATURDAY). */
    val days: Set<Int> = (1..7).toSet(),
    val hour: Int = 19,
    val minute: Int = 0,
    /** Dni (początek dnia), w których sesja była zrobiona. */
    val done: List<Long> = emptyList(),
    val projectId: String? = null,
    val active: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun isScheduled(day: Long) = Calendar.getInstance().apply { timeInMillis = day }.get(Calendar.DAY_OF_WEEK) in days
    fun isDone(day: Long) = startOfDay(day) in done
    val remaining get() = (target - done.size).coerceAtLeast(0)
    val progress get() = if (target <= 0) 0f else (done.size.toFloat() / target).coerceIn(0f, 1f)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("goalName", goalName).put("target", target)
        .put("days", JSONArray(days.sorted())).put("hour", hour).put("minute", minute)
        .put("done", JSONArray(done)).put("projectId", projectId ?: JSONObject.NULL)
        .put("active", active).put("createdAt", createdAt)

    companion object {
        fun fromJson(o: JSONObject): Habit {
            val d = o.optJSONArray("days")
            val dn = o.optJSONArray("done")
            return Habit(
                id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                name = o.optString("name", "Nawyk"),
                goalName = o.optString("goalName", ""),
                target = o.optInt("target", 0),
                days = d?.let { a -> (0 until a.length()).map { a.getInt(it) }.toSet() } ?: (1..7).toSet(),
                hour = o.optInt("hour", 19),
                minute = o.optInt("minute", 0),
                done = dn?.let { a -> (0 until a.length()).map { a.getLong(it) } } ?: emptyList(),
                projectId = if (o.isNull("projectId")) null else o.getString("projectId"),
                active = o.optBoolean("active", true),
                createdAt = o.optLong("createdAt", System.currentTimeMillis())
            )
        }

        val DAY_LABELS = listOf(
            Calendar.MONDAY to "Pn", Calendar.TUESDAY to "Wt", Calendar.WEDNESDAY to "Śr", Calendar.THURSDAY to "Cz",
            Calendar.FRIDAY to "Pt", Calendar.SATURDAY to "So", Calendar.SUNDAY to "Nd"
        )
    }
}

object HabitMath {

    /** Seria: kolejne zaplanowane dni zakończone sesją (dziś liczy się, jeśli już zrobione). */
    fun streak(h: Habit, now: Long = System.currentTimeMillis()): Int {
        var d = startOfDay(now)
        if (!h.isDone(d)) d = addDaysLocal(d, -1)
        var n = 0
        var guard = 0
        while (guard++ < 2000) {
            if (h.isScheduled(d)) { if (h.isDone(d)) n++ else break }
            else if (h.isDone(d)) n++ // sesja dodatkowa w wolny dzień
            d = addDaysLocal(d, -1)
            if (d < startOfDay(h.createdAt) - DAY_MS) break
        }
        return n
    }

    /** Dzień osiągnięcia celu przy regularnych sesjach (null = brak celu lub osiągnięty). */
    fun finish(h: Habit, skipToday: Boolean = false, now: Long = System.currentTimeMillis()): Long? {
        if (h.target <= 0 || h.remaining == 0 || h.days.isEmpty()) return null
        val today = startOfDay(now)
        var left = h.remaining
        var d = today
        var guard = 0
        while (guard++ < 3 * 366) {
            val counts = h.isScheduled(d) && !h.isDone(d) && !(skipToday && d == today)
            if (counts) { left--; if (left == 0) return d }
            d = addDaysLocal(d, 1)
        }
        return null
    }

    /** O ile dni przesunie się cel, jeśli dziś odpuścisz. */
    fun delayIfSkipped(h: Habit, now: Long = System.currentTimeMillis()): Int? {
        val a = finish(h, false, now) ?: return null
        val b = finish(h, true, now) ?: return null
        return daysBetween(a, b)
    }

    /** Opuszczone zaplanowane dni w ostatnim tygodniu (bez dzisiaj). */
    fun missedLastWeek(h: Habit, now: Long = System.currentTimeMillis()): Int {
        val today = startOfDay(now)
        return (1..7).map { addDaysLocal(today, -it) }
            .count { it >= startOfDay(h.createdAt) && h.isScheduled(it) && !h.isDone(it) }
    }

    fun dueToday(h: Habit, now: Long = System.currentTimeMillis()) =
        h.active && h.isScheduled(startOfDay(now)) && !h.isDone(now)

    /** Motywujący tekst przypomnienia – gra na emocjach, ale konkretnie i z liczbami. */
    fun message(h: Habit, now: Long = System.currentTimeMillis()): Pair<String, String> {
        val streak = streak(h, now)
        val delay = delayIfSkipped(h, now)
        val fin = finish(h, false, now)
        val goal = h.goalName.ifBlank { "cel" }
        val missed = missedLastWeek(h, now)
        val title = when {
            streak >= 3 -> "🔥 ${h.name}: seria $streak dni – nie przerywaj jej!"
            missed >= 2 -> "${h.name}: w tym tygodniu opuściłeś już $missed " + (if (missed in 2..4) "sesje" else "sesji")
            else -> "Czas na: ${h.name}"
        }
        val lines = buildList {
            if (delay != null && delay > 0 && fin != null) {
                val late = addDaysLocal(fin, delay)
                add("Jeśli odpuścisz dziś, $goal osiągniesz ${formatDate(late)} zamiast ${formatDate(fin)} (+${dni(delay)}).")
            }
            if (streak >= 3) add("Przerwanie serii boli bardziej niż 15 minut nauki dziś.")
            else if (streak == 0 && missed > 0) add("Każdy kolejny pominięty dzień oddala $goal. Wróć dziś – choćby na chwilę.")
            if (h.target > 0) add("Postęp: ${h.done.size}/${h.target} (${(h.progress * 100).toInt()}%). Zostało ${h.remaining}.")
            if (isEmpty()) add("Krótka sesja dziś to krok bliżej. Zaczynasz?")
        }
        return title to lines.joinToString("\n")
    }

    /** Następne przypomnienie (dziś lub w kolejny zaplanowany dzień). */
    fun nextReminder(h: Habit, now: Long = System.currentTimeMillis()): Long? {
        if (!h.active || h.days.isEmpty()) return null
        var d = startOfDay(now)
        repeat(8) {
            val at = Calendar.getInstance().apply {
                timeInMillis = d; set(Calendar.HOUR_OF_DAY, h.hour); set(Calendar.MINUTE, h.minute)
            }.timeInMillis
            if (h.isScheduled(d) && at > now && !h.isDone(d)) return at
            d = addDaysLocal(d, 1)
        }
        return null
    }
}

/** Zapis i przypomnienia nawyków. */
object HabitStore {
    private fun file(c: Context) = File(c.filesDir, "habits.json")

    fun load(c: Context): List<Habit> = runCatching {
        val f = file(c)
        if (!f.exists()) return emptyList()
        val a = JSONArray(f.readText())
        (0 until a.length()).map { Habit.fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun save(c: Context, list: List<Habit>) {
        val tmp = File(c.filesDir, "habits.json.tmp")
        tmp.writeText(JSONArray().apply { list.forEach { put(it.toJson()) } }.toString())
        if (!tmp.renameTo(file(c))) { file(c).delete(); tmp.renameTo(file(c)) }
    }

    /** Planuje najbliższe przypomnienie każdego nawyku (WorkManager przeżywa restart telefonu). */
    fun scheduleAll(c: Context, habits: List<Habit> = load(c)) {
        val wm = WorkManager.getInstance(c)
        val now = System.currentTimeMillis()
        for (h in habits) {
            val name = "habit_${h.id}"
            val at = HabitMath.nextReminder(h, now)
            if (at == null) { wm.cancelUniqueWork(name); continue }
            wm.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<HabitWorker>()
                    .setInitialDelay(at - now, TimeUnit.MILLISECONDS)
                    .setInputData(workDataOf("id" to h.id))
                    .build())
        }
    }

    fun cancel(c: Context, id: String) = WorkManager.getInstance(c).cancelUniqueWork("habit_$id")

    @SuppressLint("MissingPermission")
    fun notify(c: Context, h: Habit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        Reminders.ensureChannel(c)
        val (title, text) = HabitMath.message(h)
        val intent = Intent(c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(Reminders.EXTRA_OPEN_ASSISTANT, true)
        val pi = PendingIntent.getActivity(c, h.id.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(c, Reminders.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text.lineSequence().firstOrNull() ?: "")
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(c).notify(h.id.hashCode(), n)
    }
}

class HabitWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        val habits = HabitStore.load(c)
        val h = habits.find { it.id == inputData.getString("id") }
        if (h != null && HabitMath.dueToday(h)) HabitStore.notify(c, h)
        // zaplanuj kolejne (od chwili po bieżącym przypomnieniu)
        HabitStore.scheduleAll(c, habits.filter { it.id == h?.id })
        return Result.success()
    }
}
