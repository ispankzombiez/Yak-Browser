package com.yak.browser

import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.NumberFormat

/** Local, opt-in estimates from the game's observed bin totals and capacities. */
internal object BinNotifier {
    const val PREFIX = "_bin_"
    const val ENABLED_PREFIX = "bin_alert_enabled:"
    const val TARGET_PREFIX = "bin_alert_target:"
    private const val PREFS = "bin_predictions"
    private const val META_PREFS = "bin_prediction_meta"
    private const val MAX_AGE = 7L * 24 * 60 * 60 * 1000
    private const val WINDOW = 30L * 60 * 1000
    private const val MIN_SPAN = 60_000L
    private const val MAX_CLOCK_SKEW = 120_000L
    private val idPattern = Regex("^bin:[a-z0-9-]{1,40}$")
    private val playerPattern = Regex("^[0-9a-f]{64}$")

    data class Bin(val id: String, val kind: String, val amount: Int, val capacity: Int)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun settings(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)
    private fun playerHash(context: Context) =
        context.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE).getString("player", "").orEmpty()
    fun enabledKey(context: Context, id: String) = ENABLED_PREFIX + playerHash(context) + ":" + id
    fun targetKey(context: Context, id: String) = TARGET_PREFIX + playerHash(context) + ":" + id
    fun idFromKey(key: String): String = key.substringAfter(':').substringAfter(':')
    fun isEnabled(context: Context, id: String) = settings(context).getBoolean(enabledKey(context, id), false)
    fun customTarget(context: Context, id: String): Int? =
        settings(context).getString(targetKey(context, id), "")?.trim()?.toIntOrNull()

    fun name(context: Context, kind: String): String {
        val localized = ContextCompat.getContextForLanguage(context)
        val res = when (kind) {
            "wood" -> R.string.bin_wood
            "berry" -> R.string.bin_berry
            "stone" -> R.string.bin_stone
            "crops" -> R.string.bin_crops
            "water" -> R.string.bin_water
            "clay" -> R.string.bin_clay
            else -> null
        }
        return res?.let(localized::getString) ?: kind.replace('-', ' ')
    }

    private fun read(context: Context, id: String): JSONObject = try {
        JSONObject(prefs(context).getString(id, "{}") ?: "{}")
    } catch (e: JSONException) {
        Log.w("BinNotifier", "Discarding unreadable bin observation.")
        JSONObject()
    }

    fun bins(context: Context): List<Bin> = prefs(context).all.keys.mapNotNull { id ->
        val data = read(context, id)
        val kind = data.optString("kind")
        val capacity = data.optInt("capacity")
        val amount = data.optInt("amount", -1)
        if (!idPattern.matches(id) || id != "bin:$kind" || capacity < 1 || amount !in 0..capacity) null
        else Bin(id, kind, amount, capacity)
    }.sortedBy { name(context, it.kind).lowercase() }

    /** Validate a whole snapshot before deleting or updating any saved bins. */
    fun onReport(context: Context, message: JSONObject) {
        val report = message.optJSONObject("bins") ?: return
        val player = report.optString("player")
        val at = report.optLong("observedAt", 0L)
        val now = System.currentTimeMillis()
        val items = report.optJSONArray("items") ?: return
        if (!playerPattern.matches(player) || report.opt("observedAt") !is Number ||
            report.optDouble("observedAt") != at.toDouble() || at <= 0 ||
            at !in (now - MAX_CLOCK_SKEW)..(now + MAX_CLOCK_SKEW) || items.length() > 64) return
        val incoming = LinkedHashMap<String, Bin>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: return
            val id = item.optString("id")
            val kind = item.optString("kind")
            if (!idPattern.matches(id) || id != "bin:$kind" || incoming.containsKey(id) ||
                item.opt("amount") !is Number || item.opt("capacity") !is Number) return
            val amount = item.optLong("amount", -1)
            val capacity = item.optLong("capacity", -1)
            if (capacity !in 1..1_000_000_000L || amount !in 0..capacity ||
                item.optDouble("amount") != amount.toDouble() || item.optDouble("capacity") != capacity.toDouble()) return
            incoming[id] = Bin(id, kind, amount.toInt(), capacity.toInt())
        }
        val storage = prefs(context)
        if (playerHash(context) != player) {
            storage.all.keys.forEach { ZoneNotifier.cancelReminder(context, PREFIX + it) }
            storage.edit().clear().apply()
            context.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE).edit().putString("player", player).apply()
        }
        for (id in storage.all.keys.filter { it !in incoming }) {
            if (at <= read(context, id).optLong("at")) continue
            ZoneNotifier.cancelReminder(context, PREFIX + id)
            storage.edit().remove(id).apply()
        }
        for ((id, bin) in incoming) {
            val saved = read(context, id)
            val lastAt = saved.optLong("at")
            if (at <= lastAt) continue
            val newCycle = !saved.has("amount") || bin.capacity != saved.optInt("capacity") ||
                bin.amount < saved.optInt("amount")
            val resetHistory = newCycle || at - lastAt > WINDOW
            var samples = if (resetHistory) JSONArray() else saved.optJSONArray("samples") ?: JSONArray()
            if (newCycle) {
                saved.remove("deliveredTarget")
            }
            if (resetHistory) {
                ZoneNotifier.cancelReminder(context, PREFIX + id)
            }
            val recent = JSONArray()
            for (i in 0 until samples.length()) {
                val sample = samples.optJSONObject(i) ?: continue
                if (sample.optLong("at") >= at - WINDOW) recent.put(sample)
            }
            recent.put(JSONObject().put("at", at).put("amount", bin.amount))
            samples = JSONArray()
            for (i in maxOf(0, recent.length() - 128) until recent.length()) samples.put(recent.getJSONObject(i))
            saved.put("kind", bin.kind).put("amount", bin.amount).put("capacity", bin.capacity)
                .put("at", at).put("samples", samples)
            storage.edit().putString(id, saved.toString()).apply()
        }
        refresh(context)
    }

    fun settingsChanged(context: Context, id: String) {
        if (!idPattern.matches(id)) return
        schedule(context, id)
    }

    fun refresh(context: Context) {
        for (id in prefs(context).all.keys) schedule(context, id)
    }

    private fun schedule(context: Context, id: String) {
        val alarm = PREFIX + id
        if (!idPattern.matches(id) || !AppPreferences.isPushNotificationsEnabled(context) || !isEnabled(context, id)) {
            ZoneNotifier.cancelReminder(context, alarm)
            return
        }
        val saved = read(context, id)
        val at = saved.optLong("at")
        val now = System.currentTimeMillis()
        val capacity = saved.optInt("capacity")
        val amount = saved.optInt("amount", -1)
        if (capacity < 1 || amount !in 0..capacity || now - at !in 0..MAX_AGE) {
            ZoneNotifier.cancelReminder(context, alarm)
            return
        }
        val raw = settings(context).getString(targetKey(context, id), "")?.trim().orEmpty()
        val target = if (raw.isEmpty()) capacity else raw.toIntOrNull()
        if (target == null || target !in 1..capacity) {
            ZoneNotifier.cancelReminder(context, alarm)
            return
        }
        if (saved.optInt("targetValue", -1) != target) {
            saved.put("targetValue", target).remove("deliveredTarget")
            ZoneNotifier.cancelReminder(context, alarm)
        }
        if (saved.optInt("deliveredTarget", -1) == target) {
            prefs(context).edit().putString(id, saved.toString()).apply()
            ZoneNotifier.cancelReminder(context, alarm)
            return
        }
        val estimated: Boolean
        val trigger: Long
        if (amount >= target) {
            // Only observations taken recently establish that the target has
            // actually been reached; old saved counts are not confirmations.
            if (now - at > MAX_CLOCK_SKEW) {
                ZoneNotifier.cancelReminder(context, alarm)
                return
            }
            estimated = false
            trigger = at
        } else {
            val samples = saved.optJSONArray("samples") ?: JSONArray()
            if (samples.length() < 3) {
                ZoneNotifier.cancelReminder(context, alarm)
                prefs(context).edit().putString(id, saved.toString()).apply()
                return
            }
            val first = samples.optJSONObject(0) ?: return
            val span = at - first.optLong("at")
            val gain = amount - first.optInt("amount", amount)
            if (span < MIN_SPAN || gain <= 0 || span > WINDOW) {
                ZoneNotifier.cancelReminder(context, alarm)
                prefs(context).edit().putString(id, saved.toString()).apply()
                return
            }
            val remaining = ((target - amount).toLong() * span + gain - 1) / gain
            if (remaining > MAX_AGE) {
                ZoneNotifier.cancelReminder(context, alarm)
                return
            }
            estimated = true
            trigger = at + remaining
        }
        saved.put("targetAt", trigger).put("estimated", estimated)
        prefs(context).edit().putString(id, saved.toString()).apply()
        ZoneNotifier.schedule(context, alarm, trigger, maxOf(trigger, now + 1))
    }

    fun notify(context: Context, alarm: String) {
        val id = alarm.removePrefix(PREFIX)
        if (!idPattern.matches(id) || !AppPreferences.isPushNotificationsEnabled(context) || !isEnabled(context, id)) return
        val saved = read(context, id)
        val at = saved.optLong("at")
        val target = saved.optInt("targetValue", -1)
        val raw = settings(context).getString(targetKey(context, id), "")?.trim().orEmpty()
        val currentTarget = if (raw.isEmpty()) saved.optInt("capacity", -1) else raw.toIntOrNull()
        if (target < 1 || saved.optInt("deliveredTarget", -1) == target ||
            target != currentTarget ||
            System.currentTimeMillis() - at !in 0..MAX_AGE ||
            ZoneNotifier.scheduledAt(context, alarm) != saved.optLong("targetAt") ||
            saved.optLong("targetAt") > System.currentTimeMillis()) return
        val localized = ContextCompat.getContextForLanguage(context)
        val kind = saved.optString("kind")
        val amount = NumberFormat.getIntegerInstance(localized.resources.configuration.locales[0]).format(target)
        val text = localized.getString(R.string.bin_notification_target, amount)
        if (!ZoneNotifier.post(context, alarm, text, name(context, kind),
                "bin_alerts", R.string.bin_channel_name, R.string.bin_channel_description)) return
        saved.put("deliveredTarget", target)
        prefs(context).edit().putString(id, saved.toString()).apply()
        ZoneNotifier.cancelReminder(context, alarm)
    }
}
