package com.example.engine

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import com.example.utils.TimeParser
import java.util.Calendar

/**
 * One single place for alarm, timer and clock answers.
 * VoiceIntentRouter calls this, so
 * so a fix made here is a fix everywhere (no more three copies drifting apart).
 *
 * Nothing here ever invents a default time: if the time is not understood, Jarvis asks.
 */
object CoreActions {

    data class Outcome(val success: Boolean, val spoken: String, val logs: List<String>)

    suspend fun alarm(context: Context, params: Map<String, String>, rawQuery: String = ""): Outcome {
        val q = rawQuery.ifBlank { params["_raw_query"].orEmpty() }
        val t = TimeParser.alarmFromParameters(params) ?: TimeParser.parseAlarmTime(q)
            ?: return Outcome(false, "FACT: no alarm time was understood. Ask what time the alarm should be.", listOf("Alarm not set: no time understood"))
        val msg = params["message"]?.takeIf { it.isNotBlank() } ?: "Jarvis Alarm"
        val res = AutomationEngine.setAlarm(context, t.hour, t.minute, msg)
        return Outcome(res.success, res.spokenResponse, res.actionsExecuted)
    }

    suspend fun timer(context: Context, params: Map<String, String>, rawQuery: String = ""): Outcome {
        val q = rawQuery.ifBlank { params["_raw_query"].orEmpty() }
        val seconds = TimeParser.timerFromParameters(params) ?: TimeParser.parseTimerSeconds(q)
            ?: return Outcome(false, "FACT: no timer duration was understood. Ask how long the timer should run.", listOf("Timer not set: no duration understood"))
        val msg = params["message"]?.takeIf { it.isNotBlank() } ?: "Jarvis Timer"
        val res = AutomationEngine.setTimer(context, seconds, msg)
        return Outcome(res.success, res.spokenResponse, res.actionsExecuted)
    }

    private suspend fun openList(context: Context, action: String, spoken: String, why: String): Outcome = try {
        com.example.engine.ActivityLauncher.start(context, Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Outcome(true, spoken, listOf(why))
    } catch (e: Exception) {
        Outcome(false, "FACT: the clock app could not be opened, so this was NOT done.", listOf("$why failed: ${e.message}"))
    }

    /**
     * Turns an alarm off: the one named by time, all of them, or the next one. This is the missing half of "set an alarm";
     * before, "disable the alarm" simply set another one. The clock app does the deleting, so the answer says what was
     * asked of it instead of pretending to know the result.
     */
    suspend fun cancelAlarm(context: Context, params: Map<String, String>, rawQuery: String = ""): Outcome {
        val q = rawQuery.ifBlank { params["_raw_query"].orEmpty() }
        val all = params["mode"].equals("all", true) || params["all"].equals("true", true)
        val t = if (all) null else (TimeParser.alarmFromParameters(params) ?: TimeParser.parseAlarmTime(q))
        return try {
            val intent = Intent(AlarmClock.ACTION_DISMISS_ALARM).apply {
                when {
                    all -> putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_ALL)
                    t != null -> {
                        putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_TIME)
                        putExtra(AlarmClock.EXTRA_HOUR, t.hour)
                        putExtra(AlarmClock.EXTRA_MINUTES, t.minute)
                        putExtra(AlarmClock.EXTRA_IS_PM, t.hour >= 12)
                    }
                    else -> putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_NEXT)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            com.example.engine.ActivityLauncher.start(context, intent)
            val what = when {
                all -> "every alarm"
                t != null -> "the alarm at %02d:%02d".format(t.hour, t.minute)
                else -> "the next alarm"
            }
            Outcome(true, "FACT: asked the clock app to turn off $what; this was NOT checked on screen, so it may not have worked (offer to open the list)", listOf("Dismiss alarm requested: all=$all time=${t?.hour}:${t?.minute}"))
        } catch (e: Exception) {
            openList(
                context, AlarmClock.ACTION_SHOW_ALARMS,
                "FACT: the clock app does not accept the turn-off request, so the alarm list was opened; the user has to switch it off there",
                "Dismiss not supported (${e.message}); opened the alarm list"
            )
        }
    }

    /**
     * Really switches an alarm off, in the clock app, looking at the screen after every step (ScreenAgent). The "dismiss" intent
     * above is not supported by every clock app and used to leave the clock app merely open while Jarvis said it was done.
     * Nothing is deleted: the toggle of the alarm is turned off, which is what "disable" means. The answer comes from what the
     * screen showed, not from what was asked.
     */
    suspend fun disableAlarmOnScreen(
        context: Context,
        brain: com.example.ai.GeminiBrain,
        apiKey: String,
        model: String,
        params: Map<String, String>,
        rawQuery: String,
        onProgress: (String) -> Unit
    ): Outcome {
        val all = params["mode"].equals("all", true) || params["all"].equals("true", true)
        val t = if (all) null else (TimeParser.alarmFromParameters(params) ?: TimeParser.parseAlarmTime(rawQuery.ifBlank { params["_raw_query"].orEmpty() }))
        val which = when {
            all -> "EVERY alarm in the list"
            t != null -> "the alarm set for %02d:%02d (it may be shown in 12-hour form, AM/PM decided by the 24-hour value)".format(t.hour, t.minute)
            else -> "the next alarm that is currently ON (the first one whose switch is ON)"
        }
        try { ActivityLauncher.start(context, Intent(AlarmClock.ACTION_SHOW_ALARMS)) } catch (e: Exception) {
            return Outcome(false, "FACT: the clock app could not be opened, so the alarm was NOT turned off.", listOf("Could not open the alarm list: ${e.message}"))
        }
        kotlinx.coroutines.delay(900L)
        val goal = "The clock app's alarm list is open. Turn OFF (disable) $which by tapping its on/off switch (a switch showing [ON] must become [OFF]). " +
            "Do NOT delete any alarm and do not open its settings. If the switch already shows [OFF], that is done. The user said: \"${rawQuery.take(200)}\"."
        val res = ScreenAgent.run(context, brain, apiKey, model, goal, onProgress)
        return Outcome(res.success, res.spoken, res.steps)
    }

    suspend fun cancelTimer(context: Context): Outcome = try {
        // ACTION_DISMISS_TIMER exists from Android 8; the app supports Android 7 too.
        if (android.os.Build.VERSION.SDK_INT < 26) throw UnsupportedOperationException("needs Android 8")
        com.example.engine.ActivityLauncher.start(context, Intent(AlarmClock.ACTION_DISMISS_TIMER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Outcome(true, "FACT: asked the clock app to stop the timer; not checked on screen", listOf("Dismiss timer requested"))
    } catch (e: Exception) {
        openList(context, AlarmClock.ACTION_SHOW_ALARMS, "FACT: the clock app does not accept the stop-timer request, so the clock was opened instead", "Dismiss timer not supported (${e.message})")
    }

    /** The real clock, spoken in natural Hindi. */
    fun clockAnswer(isDate: Boolean): String {
        val cal = Calendar.getInstance()
        return if (isDate) TimeParser.spokenDateHindi(cal) else TimeParser.spokenNowHindi(cal)
    }
}
