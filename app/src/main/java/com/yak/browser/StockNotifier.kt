package com.yak.browser

import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import org.json.JSONException
import org.json.JSONObject

/** Persistent, capacity-limited predictions learned from the game's stock syncs and map. */
internal object StockNotifier {
    const val PREFIX = "_stock_"
    private const val PREFS = "stock_predictions"
    private const val WEEK = 7L * 24 * 60 * 60 * 1000
    private val zoneId = Regex("^[A-Za-z0-9-]{1,40}$")

    private fun preferences(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun enabled(context: Context) = AppPreferences.isPushNotificationsEnabled(context)

    fun onReport(context: Context, message: JSONObject) {
        val prefs = preferences(context)
        val stock = message.optJSONObject("stock")
        if (stock != null) {
            val now = stock.optLong("serverTime")
            val scale = stock.optInt("devTimeScale")
            val zones = stock.optJSONObject("zones")
            if (now <= 0 || now > 8_000_000_000_000_000L || scale !in 1..1_000_000 || zones == null) {
                Log.w("StockNotifier", "Ignoring invalid stock clock data.")
                return
            }
            for (id in prefs.all.keys.filter { !zones.has(it) && now > read(context, it).optLong("serverTime") }) {
                ZoneNotifier.cancelReminder(context, PREFIX + id)
                prefs.edit().remove(id).apply()
            }
            for (id in zones.keys().asSequence().take(16)) {
                val data = zones.optJSONObject(id)
                if (!zoneId.matches(id) || data == null || !validData(data, now)) {
                    Log.w("StockNotifier", "Ignoring invalid zone stock data.")
                    continue
                }
                val saved = read(context, id)
                val old = saved.optJSONObject("data")
                if (now <= saved.optLong("serverTime")) continue
                val removed = old?.optJSONArray("residents")?.let { residents ->
                    val current = data.getJSONArray("residents")
                    val serials = (0 until current.length()).map { current.getLong(it) }.toSet()
                    (0 until residents.length()).any { residents.getLong(it) !in serials }
                } ?: false
                val changed = removed || old == null || old.optLong("seed") != data.optLong("seed") ||
                    old.optLong("anchor") != data.optLong("anchor") || saved.optInt("scale") != scale
                if (changed || !enabled(context)) {
                    saved.remove("baseline")
                    saved.remove("deliveredFull")
                    ZoneNotifier.cancelReminder(context, PREFIX + id)
                }
                saved.put("data", data).put("serverTime", now).put("scale", scale)
                    .put("receivedAt", System.currentTimeMillis())
                prefs.edit().putString(id, saved.toString()).apply()
            }
        }
        message.optJSONObject("pins")?.let { pins ->
            for (id in pins.keys().asSequence().take(16)) {
                val pin = pins.optJSONObject(id)
                val capacity = pin?.optInt("capacity") ?: 0
                val name = pin?.optString("name").orEmpty()
                if (!zoneId.matches(id) || StockSchedule.capacityFromTotal(capacity) == null ||
                    name.isBlank() || name.length > 80) {
                    Log.w("StockNotifier", "Ignoring an unrecognised map capacity or zone name.")
                    if (zoneId.matches(id)) invalidateCapacity(context, id)
                    continue
                }
                val saved = read(context, id)
                val data = saved.optJSONObject("data")
                if (data != null && pin?.opt("fullAt") is Number &&
                    pin.optInt("held") == StockSchedule.TIERS.sumOf { data.getJSONObject("held").getInt(it) }) {
                    val predicted = StockSchedule.fullAt(zone(id, saved),
                        requireNotNull(StockSchedule.capacityFromTotal(capacity)))
                    if (predicted == null || kotlin.math.abs(predicted - pin.getLong("fullAt")) > 120_000L) {
                        Log.w("StockNotifier", "Stock prediction disagrees with the map; not scheduling this zone.")
                        invalidateCapacity(context, id)
                        continue
                    }
                }
                if (saved.optInt("capacity") != capacity) {
                    saved.remove("baseline")
                    saved.remove("deliveredFull")
                    ZoneNotifier.cancelReminder(context, PREFIX + id)
                }
                saved.put("capacity", capacity).put("name", name)
                prefs.edit().putString(id, saved.toString()).apply()
            }
        }
        refresh(context)
    }

    private fun invalidateCapacity(context: Context, id: String) {
        val saved = read(context, id)
        saved.remove("capacity")
        saved.remove("baseline")
        preferences(context).edit().putString(id, saved.toString()).apply()
        ZoneNotifier.cancelReminder(context, PREFIX + id)
    }

    private fun validData(data: JSONObject, now: Long): Boolean {
        val clocks = data.optJSONObject("clocks") ?: return false
        val held = data.optJSONObject("held") ?: return false
        val residents = data.optJSONArray("residents") ?: return false
        return data.opt("seed") is Number && data.optLong("seed") in 0..0xFFFF_FFFFL &&
            data.optLong("anchor") in 1..now &&
            StockSchedule.TIERS.all {
                clocks.opt(it) is Number && clocks.optLong(it) in 1..(now + WEEK) &&
                    held.opt(it) is Number && held.optInt(it) in 0..28
            } && residents.length() <= 100 &&
            (0 until residents.length()).all { residents.opt(it) is Number }
    }

    private fun read(context: Context, id: String): JSONObject = try {
        JSONObject(preferences(context).getString(id, "{}")!!)
    } catch (e: JSONException) {
        Log.w("StockNotifier", "Discarding unreadable saved stock prediction.", e)
        JSONObject()
    }

    private fun zone(id: String, saved: JSONObject, baseline: Boolean = false): StockSchedule.Zone {
        val data = if (baseline) saved.getJSONObject("baseline") else saved.getJSONObject("data")
        return StockSchedule.Zone(
            id, data.getLong("seed"), data.getLong("anchor"), saved.getInt("scale"),
            StockSchedule.TIERS.associateWith { data.getJSONObject("clocks").getLong(it) },
            StockSchedule.TIERS.associateWith { data.getJSONObject("held").getInt(it) },
            false, null, null, null,
            if (baseline) saved.getLong("baselineTime") else saved.getLong("serverTime")
        )
    }

    fun settingsChanged(context: Context) {
        val prefs = preferences(context)
        for (id in prefs.all.keys) {
            val saved = read(context, id)
            saved.remove("baseline")
            saved.remove("deliveredFull")
            prefs.edit().putString(id, saved.toString()).apply()
            ZoneNotifier.cancelReminder(context, PREFIX + id)
        }
        refresh(context)
    }

    fun refresh(context: Context) {
        for (id in preferences(context).all.keys) schedule(context, id)
        ZoneWidgetProvider.updateAll(context)
    }

    data class ZoneProgress(
        val id: String,
        val name: String,
        val held: Int?,
        val capacity: Int?,
        val nextUpdateAt: Long?
    )

    /** Project from the same persisted clocks without needing enabled alerts or a WebView. */
    fun progress(context: Context, now: Long = System.currentTimeMillis()): List<ZoneProgress> =
        preferences(context).all.keys.map { id ->
            val saved = read(context, id)
            val name = saved.optString("name", id)
            val capacity = StockSchedule.capacityFromTotal(saved.optInt("capacity"))
            val age = now - saved.optLong("receivedAt")
            if (!saved.has("data") || capacity == null || age !in 0..WEEK) {
                ZoneProgress(id, name, null, null, null)
            } else {
                val current = zone(id, saved)
                val serverNow = current.serverTime + age
                val events = StockSchedule.arrivals(current, capacity)
                val held = StockSchedule.TIERS.sumOf {
                    (current.held[it] ?: 0).coerceIn(0, capacity.getValue(it))
                } + events.count { it <= serverNow }
                val expiry = saved.getLong("receivedAt") + WEEK + 1
                val next = events.firstOrNull { it > serverNow }?.let { now + it - serverNow }
                ZoneProgress(id, name, held.coerceAtMost(capacity.values.sum()),
                    capacity.values.sum(), minOf(next ?: expiry, expiry))
            }
        }.sortedBy { it.name }

    private fun schedule(context: Context, id: String) {
        val alarmId = PREFIX + id
        if (!enabled(context)) {
            ZoneNotifier.cancelReminder(context, alarmId)
            return
        }
        val saved = read(context, id)
        val capacity = StockSchedule.capacityFromTotal(saved.optInt("capacity"))
        if (!saved.has("data") || capacity == null) {
            ZoneNotifier.cancelReminder(context, alarmId)
            return
        }
        val age = System.currentTimeMillis() - saved.getLong("receivedAt")
        if (age !in 0..WEEK) {
            Log.w("StockNotifier", "Stock prediction expired; open the game to refresh it.")
            ZoneNotifier.cancelReminder(context, alarmId)
            return
        }
        val current = zone(id, saved)
        val serverNow = current.serverTime + age
        val at: Long
        if (AppPreferences.zoneAlertMode(context) == AppPreferences.ZONE_MODE_COUNT) {
            if (!saved.has("baseline")) {
                saved.put("baseline", saved.getJSONObject("data"))
                    .put("baselineTime", current.serverTime).put("consumed", 0)
                    .put("startedAt", serverNow)
            }
            val events = StockSchedule.arrivals(zone(id, saved, true), capacity)
                .filter { it > saved.getLong("startedAt") }
            val end = saved.optInt("consumed") + AppPreferences.zoneAlertCount(context)
            if (end > events.size) {
                ZoneNotifier.cancelReminder(context, alarmId)
                preferences(context).edit().putString(id, saved.toString()).apply()
                return
            }
            at = events[end - 1]
            saved.put("end", end)
        } else {
            val fullAt = StockSchedule.fullAt(current, capacity)
            if (fullAt == null || saved.optLong("deliveredFull") == fullAt) {
                ZoneNotifier.cancelReminder(context, alarmId)
                return
            }
            at = fullAt - AppPreferences.zoneAlertOffsetMs(context)
            saved.put("fullAt", fullAt)
        }
        saved.put("target", at)
        preferences(context).edit().putString(id, saved.toString()).apply()
        val remaining = at - serverNow
        if (remaining > WEEK) {
            Log.w("StockNotifier", "Stock prediction exceeds the supported reminder window.")
            ZoneNotifier.cancelReminder(context, alarmId)
            return
        }
        ZoneNotifier.schedule(context, alarmId, at, System.currentTimeMillis() + remaining.coerceAtLeast(1))
    }

    fun notify(context: Context, alarmId: String) {
        if (!enabled(context)) return
        val id = alarmId.removePrefix(PREFIX)
        val saved = read(context, id)
        if (!saved.has("target")) return
        if (ZoneNotifier.scheduledAt(context, alarmId) != saved.getLong("target")) return
        val age = System.currentTimeMillis() - saved.getLong("receivedAt")
        if (age !in 0..WEEK) {
            Log.w("StockNotifier", "Ignoring an expired stock notification.")
            ZoneNotifier.cancelReminder(context, alarmId)
            return
        }
        val serverNow = saved.getLong("serverTime") + age
        if (saved.getLong("target") > serverNow) return
        val localized = ContextCompat.getContextForLanguage(context)
        val name = saved.getString("name")
        val text: String
        if (AppPreferences.zoneAlertMode(context) == AppPreferences.ZONE_MODE_COUNT) {
            val count = AppPreferences.zoneAlertCount(context)
            text = localized.resources.getQuantityString(R.plurals.zone_count_notification, count, count, name)
            val capacity = StockSchedule.capacityFromTotal(saved.getInt("capacity")) ?: return
            val arrived = StockSchedule.arrivals(zone(id, saved, true), capacity)
                .count { it > saved.getLong("startedAt") && it <= serverNow }
            saved.put("consumed", maxOf(saved.getInt("end"), arrived / count * count))
        } else {
            val fullAt = saved.getLong("fullAt")
            if (saved.optLong("deliveredFull") == fullAt) return
            val remaining = fullAt - serverNow
            text = if (remaining <= 0) localized.getString(R.string.zone_full_notification, name)
            else localized.getString(R.string.zone_soon_notification, name)
            saved.put("deliveredFull", fullAt)
        }
        if (!ZoneNotifier.post(context, alarmId, text, R.string.safari_notification_title)) return
        preferences(context).edit().putString(id, saved.toString()).apply()
        ZoneNotifier.cancelReminder(context, alarmId)
        schedule(context, id)
    }
}
