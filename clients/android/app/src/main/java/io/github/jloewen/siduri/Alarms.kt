package io.github.jloewen.siduri

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/** One brew-day alarm, as the web app sends it (ShellAlarm in packages/shared/src/shell.ts). */
data class Alarm(val key: String, val at: Long, val title: String, val body: String) {
    fun toJson(): JSONObject = JSONObject().put("key", key).put("at", at).put("title", title).put("body", body)

    companion object {
        fun list(json: JSONArray): List<Alarm> =
            (0 until json.length()).map { i ->
                json.getJSONObject(i).run { Alarm(getString("key"), getLong("at"), getString("title"), getString("body")) }
            }
    }
}

/** What a new list from the web app means: alarms [pending] still to ring, and [cancelled] ones. */
data class AlarmUpdate(val pending: List<Alarm>, val cancelled: List<Alarm>)

/**
 * Compares the alarms not rung yet with a new list. Times in the past are not set again: they have
 * rung already, or were over before the page opened. Except those still waiting to ring: their time
 * came this very moment.
 */
fun updateAlarms(waiting: List<Alarm>, new: List<Alarm>, now: Long): AlarmUpdate {
    val waitingKeys = waiting.mapTo(HashSet()) { it.key }
    val pending = new.filter { it.at > now || it.key in waitingKeys }
    val pendingKeys = pending.mapTo(HashSet()) { it.key }
    return AlarmUpdate(pending, waiting.filter { it.key !in pendingKeys })
}

/**
 * Brew-day alarms. The web app sends all alarms of a batch whenever they change; this sets them
 * with the system, which rings on time even when the phone sleeps and the app isn't running.
 */
object Alarms {
    private const val CHANNEL = "brewday"
    private const val NOTIFICATION_ID = 1

    /** After the phone was off: alarms older than this are dropped instead of rung late. */
    private const val TOO_LATE_MS = 60 * 60_000L

    /** Alarms that haven't rung yet, as a JSON array per batch. */
    private fun store(context: Context): SharedPreferences = context.getSharedPreferences("alarms", Context.MODE_PRIVATE)

    private fun load(context: Context, batchId: String): List<Alarm> = store(context).getString(batchId, null)?.let { Alarm.list(JSONArray(it)) } ?: emptyList()

    private fun save(context: Context, batchId: String, alarms: List<Alarm>) =
        store(context).edit(commit = true) {
            if (alarms.isEmpty()) remove(batchId) else putString(batchId, JSONArray(alarms.map { it.toJson() }).toString())
        }

    fun set(context: Context, batchId: String, alarms: List<Alarm>) {
        val now = System.currentTimeMillis()
        val update = updateAlarms(load(context, batchId), alarms, now)
        update.cancelled.forEach { cancel(context, batchId, it.key) }
        save(context, batchId, update.pending)
        update.pending.forEach { schedule(context, batchId, it) }
        // Ticked off, or the timer was set back: the notification has served its purpose.
        val due = alarms.filter { it.at <= now }.mapTo(HashSet()) { tag(batchId, it.key) }
        dismiss(context) { it.startsWith("$batchId/") && it !in due }
    }

    fun clear(context: Context) {
        for (batchId in store(context).all.keys) load(context, batchId).forEach { cancel(context, batchId, it.key) }
        store(context).edit(commit = true) { clear() }
        dismiss(context) { true }
    }

    /** The system forgets alarms when the phone restarts and when the app is updated. */
    fun restore(context: Context) {
        val now = System.currentTimeMillis()
        for (batchId in store(context).all.keys.toList()) {
            val alarms = load(context, batchId).filter { it.at > now - TOO_LATE_MS }
            save(context, batchId, alarms)
            alarms.forEach { schedule(context, batchId, it) }
        }
    }

    fun ring(context: Context, batchId: String, key: String) {
        val alarms = load(context, batchId)
        val alarm = alarms.find { it.key == key } ?: return
        save(context, batchId, alarms - alarm)
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        createChannel(context)
        val notification =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(context.getColor(R.color.amber))
                .setContentTitle(alarm.title)
                .setContentText(alarm.body)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setWhen(alarm.at)
                .setShowWhen(true)
                .setAutoCancel(true)
                .setContentIntent(openBrewDay(context, batchId))
                .build()
        manager(context).notify(tag(batchId, key), NOTIFICATION_ID, notification)
    }

    /** Alarms may show and ring on time. */
    fun allowed(context: Context): Boolean {
        createChannel(context)
        val channel = manager(context).getNotificationChannel(CHANNEL)
        return NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            channel?.importance != NotificationManager.IMPORTANCE_NONE &&
            canBeExact(context)
    }

    private fun schedule(context: Context, batchId: String, alarm: Alarm) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val ring = ringIntent(context, batchId, alarm.key)
        if (canBeExact(context)) {
            alarms.setAlarmClock(AlarmManager.AlarmClockInfo(alarm.at, openBrewDay(context, batchId)), ring)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarm.at, ring)
        }
    }

    private fun cancel(context: Context, batchId: String, key: String) = context.getSystemService(AlarmManager::class.java).cancel(ringIntent(context, batchId, key))

    private fun canBeExact(context: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun ringIntent(context: Context, batchId: String, key: String): PendingIntent {
        // The address tells the alarms apart; extras don't count for that.
        val address = Uri.Builder().scheme("siduri-alarm").authority(batchId).appendPath(key).build()
        val intent = Intent(context, AlarmReceiver::class.java).setData(address)
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun openBrewDay(context: Context, batchId: String): PendingIntent {
        val intent = MainActivity.brewDayIntent(context, batchId)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun tag(batchId: String, key: String) = "$batchId/$key"

    private fun dismiss(context: Context, which: (String) -> Boolean) {
        val manager = manager(context)
        for (shown in manager.activeNotifications) if (shown.tag?.let(which) == true) manager.cancel(shown.tag, shown.id)
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    private fun createChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL, context.getString(R.string.channel_brewday), NotificationManager.IMPORTANCE_HIGH)
        channel.description = context.getString(R.string.channel_brewday_description)
        // As an alarm: at the alarm volume, also when the phone is set to silent.
        channel.setSound(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
        )
        channel.enableVibration(true)
        channel.vibrationPattern = longArrayOf(0, 300, 120, 300, 120, 300)
        channel.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        // Keeps the user's settings when it exists already.
        manager(context).createNotificationChannel(channel)
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val address = intent.data ?: return
        Alarms.ring(context, address.authority ?: return, address.lastPathSegment ?: return)
    }
}

class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) Alarms.restore(context)
    }
}
