package com.bcova.namplayer.trainer

import android.content.Context
import androidx.core.content.edit
import java.time.LocalDate

/** Best result per exercise. tempoPct: the fastest tempo (% of the exercise's BPM) passed at ≥ 90%. */
data class ExerciseBest(val accuracy: Int = 0, val tempoPct: Int = 0, val plays: Int = 0)

/** The day streak: [days] in a row ending today or yesterday. */
data class Streak(val days: Int, val playedToday: Boolean)

/** Pure streak arithmetic (unit-tested). */
object StreakMath {
    fun after(lastDay: LocalDate?, days: Int, today: LocalDate): Int = when {
        lastDay == null -> 1
        lastDay == today -> days.coerceAtLeast(1)
        lastDay == today.minusDays(1) -> days + 1
        else -> 1
    }

    fun current(lastDay: LocalDate?, days: Int, today: LocalDate): Streak = when {
        lastDay == null -> Streak(0, false)
        lastDay == today -> Streak(days, true)
        lastDay == today.minusDays(1) -> Streak(days, false)
        else -> Streak(0, false)
    }
}

/** Trainer progress, saved on the phone. */
class TrainerProgress(context: Context) {
    private val prefs = context.getSharedPreferences("ampfield_trainer", 0)

    fun best(id: String): ExerciseBest = ExerciseBest(
        accuracy = prefs.getInt("acc_$id", 0),
        tempoPct = prefs.getInt("tempo_$id", 0),
        plays = prefs.getInt("plays_$id", 0),
    )

    /** Saves a finished run; returns true if it beat the old best accuracy. */
    fun record(id: String, accuracyPct: Int, tempoPct: Int, today: LocalDate = LocalDate.now()): Boolean {
        val old = best(id)
        prefs.edit {
            putInt("plays_$id", old.plays + 1)
            if (accuracyPct > old.accuracy) putInt("acc_$id", accuracyPct)
            if (accuracyPct >= 90 && tempoPct > old.tempoPct) putInt("tempo_$id", tempoPct)
        }
        markPlayed(today)
        return accuracyPct > old.accuracy
    }

    /** Counts toward today's practice and the day streak (wait mode, too). */
    fun markPlayed(today: LocalDate = LocalDate.now()) {
        val last = prefs.getString("streak_day", null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        prefs.edit {
            putInt("streak_days", StreakMath.after(last, prefs.getInt("streak_days", 0), today))
            putString("streak_day", today.toString())
            putInt("today_count", if (last == today) prefs.getInt("today_count", 0) + 1 else 1)
        }
    }

    fun streak(today: LocalDate = LocalDate.now()): Streak {
        val last = prefs.getString("streak_day", null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return StreakMath.current(last, prefs.getInt("streak_days", 0), today)
    }

    fun playedToday(today: LocalDate = LocalDate.now()): Int =
        if (prefs.getString("streak_day", null) == today.toString()) prefs.getInt("today_count", 0) else 0

    // ---- Setup
    var latencyMs: Double?
        get() = if (prefs.contains("latency_ms")) prefs.getFloat("latency_ms", 0f).toDouble() else null
        set(value) = prefs.edit { if (value == null) remove("latency_ms") else putFloat("latency_ms", value.toFloat()) }

    var thresholdDb: Float
        get() = prefs.getFloat("threshold_db", -50f)
        set(value) = prefs.edit { putFloat("threshold_db", value) }

    var backingVolume: Float
        get() = prefs.getFloat("backing_volume", 0.7f)
        set(value) = prefs.edit { putFloat("backing_volume", value) }

    var setupDone: Boolean
        get() = prefs.getBoolean("setup_done", false)
        set(value) = prefs.edit { putBoolean("setup_done", value) }
}

/** Today's session: a warm-up, a scale and a riff, picked from what you've played least. */
object TodaysSession {
    fun pick(bestOf: (String) -> ExerciseBest, dayOfYear: Int): List<Exercise> =
        TrainerPath.entries.map { path ->
            val list = Exercises.inPath(path)
            // Unfinished first (below 90%), then by fewest plays; the day of the year breaks ties.
            list.sortedWith(
                compareBy<Exercise> { bestOf(it.id).accuracy >= 90 }
                    .thenBy { bestOf(it.id).plays }
                    .thenBy { (list.indexOf(it) - dayOfYear).mod(list.size) },
            ).first()
        }
}
