package com.yak.browser

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * A transcription of the stock model yakkamon.com uses for its hunting
 * zones, so the app can predict when a zone fills and when the next
 * Yakkamon appear without the site having to tell it.
 *
 * Everything here is copied from the site's own client bundle
 * (`config-D7Ok-rt6.js` / `main-DqZS2oMd.js`) and is read-only with respect
 * to the game: it only replays numbers the server already decided. Species
 * are deliberately absent — a zone's stock is entirely a function of the
 * per-tier spawn clocks, the zone seed and the tier capacities.
 *
 * The three tiers spawn on their own schedule: `common` on a fixed
 * interval, `uncommon` and `exotic` jittered inside repeating 8-hour bands
 * whose offsets come from a seeded hash of (seed, "stock", zone, tier,
 * band, index). Because that hash is pure, the whole future is
 * reproducible from the last known clocks.
 */
internal object StockSchedule {

    /** The map exposes an exact total; each supported tier split has a unique sum. */
    fun capacityFromTotal(total: Int): Map<String, Int>? {
        for (multiplier in listOf(1, VIP_CAPACITY)) {
            for (bits in 1 until (1 shl TIERS.size)) {
                val split = TIERS.mapIndexed { i, tier ->
                    tier to if ((bits shr i) and 1 == 1) BASE_CAPACITY.getValue(tier) * multiplier else 0
                }.toMap()
                if (split.values.sum() == total) return split
            }
        }
        return null
    }

    /** Only actual arrivals count: locked tiers and full tiers cannot add stock. */
    fun arrivals(zone: Zone, capacity: Map<String, Int>): List<Long> =
        TIERS.flatMap { tier ->
            var clock = zone.clocks.getValue(tier)
            List(((capacity[tier] ?: 0) - (zone.held[tier] ?: 0)).coerceAtLeast(0)) {
                clock = nextSpawn(zone, tier, clock)
                max(zone.serverTime, clock)
            }
        }.sorted()

    /** Length of one spawn band, in ms (`stocks.bandMs`). */
    const val BAND_MS = 480L * 60_000L

    /** Spawn order used by the site (`As` in the config bundle). */
    val TIERS = listOf("common", "uncommon", "exotic")

    private val INTERVAL_MS = mapOf(
        "common" to 30L * 60_000,
        "uncommon" to 240L * 60_000,
        "exotic" to 480L * 60_000
    )

    private val BASE_CAPACITY = mapOf("common" to 9, "uncommon" to 3, "exotic" to 2)

    private const val VIP_CAPACITY = 2

    /** Tiers whose spawns are jittered inside a band rather than fixed. */
    private val SCATTERED = setOf("uncommon", "exotic")

    /**
     * Slack allowed when matching a computed fill time against the site's
     * own "Full in …" pill. The pill re-renders on a 15-second tick and
     * rounds up to the minute (and drops minutes entirely once the value
     * reaches a day), so the number it shows is only a window onto the
     * real fill time.
     */
    private const val PILL_TOLERANCE_MS = 120_000L

    /** Keeps a pathological clock from spinning the band walk forever. */
    private const val MAX_BAND_STEPS = 100_000

    /**
     * Everything one state sync says about a zone. [percent] and
     * [fullInMin]/[fullInMax] come from the map pin's progress bar and
     * countdown pill and are null whenever the map is not on screen; the
     * rest is always present in the state message.
     */
    data class Zone(
        val id: String,
        val seed: Long,
        val anchor: Long,
        val devTimeScale: Int,
        val clocks: Map<String, Long>,
        val held: Map<String, Int>,
        val vip: Boolean,
        val percent: Int?,
        val fullInMin: Long?,
        val fullInMax: Long?,
        val serverTime: Long
    )

    // ---------------------------------------------------------------- hash

    /**
     * The site's seeded hash (`Ht`, exported as `h` from the nodes bundle):
     * an FNV-1a-flavoured string hash followed by an avalanche, normalised
     * to [0, 1).
     */
    fun roll(seed: Long, zoneId: String, tier: String, band: Int, index: Int): Double {
        var t = FNV_OFFSET xor seed.toInt()
        for (part in listOf("stock", zoneId, tier, band, index)) {
            for (ch in part.toString()) {
                t = t xor ch.code
                t = t * FNV_PRIME
            }
            t = t xor 124
            t = t * FNV_PRIME
        }
        var r = ((t.toLong() and 0xFFFF_FFFFL) + 1_831_565_813L).toInt()
        r = (r xor (r ushr 15)) * (r or 1)
        r = r xor (r + (r xor (r ushr 7)) * (r or 61))
        return ((r xor (r ushr 14)).toLong() and 0xFFFF_FFFFL) / 4_294_967_296.0
    }

    /** `2166136261` as it lands inside a 32-bit XOR. */
    private const val FNV_OFFSET = -2_128_831_035

    private const val FNV_PRIME = 16_777_619

    // ------------------------------------------------------------- timings

    /** `Zo`: one game millisecond in wall-clock milliseconds. */
    private fun scale(zone: Zone, ms: Long): Long =
        round(ms.toDouble() / zone.devTimeScale).toLong().coerceAtLeast(1L)

    /** How many rolls one band holds for a tier (`Uwe`). */
    private fun bandCount(tier: String): Int =
        round(BAND_MS.toDouble() / INTERVAL_MS.getValue(tier)).toInt()

    /** Every spawn time inside one band (`Wwe`), ascending. */
    internal fun bandTimes(zone: Zone, tier: String, band: Int): List<Long> {
        val width = scale(zone, BAND_MS)
        val start = zone.anchor + band * width
        val span = max(1L, width - 1)
        val rolls = (0 until bandCount(tier))
            .map { 1L + floor(roll(zone.seed, zone.id, tier, band, it) * span).toLong() }
            .sorted()
        return rolls.mapIndexed { i, value ->
            val floorValue = if (i == 0) 0L else rolls[i - 1] + 1
            start + max(value, floorValue)
        }
    }

    /** The spawn immediately after [clock] for one tier (`Ov`). */
    fun nextSpawn(zone: Zone, tier: String, clock: Long): Long {
        if (tier !in SCATTERED) return clock + scale(zone, INTERVAL_MS.getValue(tier))
        val width = scale(zone, BAND_MS)
        var band = floor((clock - zone.anchor).toDouble() / width).toLong().coerceAtLeast(0L).toInt()
        repeat(MAX_BAND_STEPS) {
            bandTimes(zone, tier, band).firstOrNull { it > clock }?.let { return it }
            band++
        }
        error("Could not find the next $tier spawn for ${zone.id}")
    }

    /**
     * The first [count] spawn times after [from], across every tier,
     * ascending. Used for the "x Yakkamon have appeared" alert: [from] is
     * the moment the previous alert of that kind went out.
     */
    fun spawnsAfter(zone: Zone, from: Long, count: Int): List<Long> {
        if (count <= 0) return emptyList()
        val perTier = TIERS.map { tier -> tierSpawnsAfter(zone, tier, from, count) }
        return perTier.flatten().sorted().take(count)
    }

    private fun tierSpawnsAfter(zone: Zone, tier: String, from: Long, count: Int): List<Long> {
        val out = ArrayList<Long>(count)
        if (tier in SCATTERED) {
            val width = scale(zone, BAND_MS)
            var band = floor((from - zone.anchor).toDouble() / width).toLong().coerceAtLeast(0L).toInt()
            while (out.size < count && band < MAX_BAND_STEPS) {
                bandTimes(zone, tier, band).forEach { if (it > from && out.size < count) out.add(it) }
                band++
            }
            return out
        }
        // Fixed interval: jump straight to the first spawn after [from] on
        // the tier's grid (grid points run backwards from the last spawn
        // too, so spawns that already happened but post-date [from] still
        // count) instead of stepping back one interval at a time.
        val step = scale(zone, INTERVAL_MS.getValue(tier))
        val clock = zone.clocks.getValue(tier)
        val diff = from - clock
        val steps = if (diff >= 0) diff / step else -(((-diff) + step - 1) / step)
        var spawn = clock + (steps + 1) * step
        while (out.size < count) {
            if (spawn > from) out.add(spawn)
            spawn += step
        }
        return out
    }

    // ------------------------------------------------------------ capacity

    /** Every capacity split consistent with the pin's progress bar. */
    private fun capacityCandidates(zone: Zone): List<Map<String, Int>> {
        val percent = zone.percent ?: return emptyList()
        val bases = TIERS.associateWith {
            BASE_CAPACITY.getValue(it) * (if (zone.vip) VIP_CAPACITY else 1)
        }
        val heldTotal = TIERS.sumOf { zone.held[it] ?: 0 }
        val candidates = ArrayList<Map<String, Int>>()
        for (bits in 0 until (1 shl TIERS.size)) {
            // Every tier is always present; a locked tier reports 0 rather
            // than a missing key, so splits stay comparable across renders.
            val capacity = TIERS.mapIndexed { i, tier ->
                tier to (if ((bits shr i) and 1 == 1) bases.getValue(tier) else 0)
            }.toMap()
            // A tier holding anything is necessarily at its full base size.
            if (TIERS.any { (zone.held[it] ?: 0) > 0 && capacity.getValue(it) == 0 }) continue
            val total = capacity.values.sum()
            if (total == 0) continue
            val shown = min(100, round(100.0 * heldTotal / total).toInt())
            if (shown == percent) candidates.add(capacity)
        }
        return candidates
    }

    /**
     * The capacity split to trust for this zone: freshly derived from the
     * pin when it is on screen, otherwise the last one derived (the split
     * only changes when a tier unlocks or the day/night window flips), and
     * null when neither exists — in which case nothing can be predicted.
     */
    fun capacityFor(zone: Zone, cached: Map<String, Int>?): Map<String, Int>? {
        if (zone.percent == null) return cached
        val candidates = capacityCandidates(zone)
        if (candidates.isEmpty()) return cached
        val earliest = zone.fullInMin
        val latest = zone.fullInMax
        if (earliest == null || latest == null) return candidates.first()
        val low = earliest - PILL_TOLERANCE_MS
        val high = latest + PILL_TOLERANCE_MS
        val matching = candidates.filter { candidate ->
            val at = fullAt(zone, candidate) ?: return@filter false
            (at - zone.serverTime) in low..high
        }
        if (matching.isEmpty()) return cached
        // Two splits can predict the same instant; prefer the one we already
        // believed rather than flip-flopping on noise.
        return matching.firstOrNull { it == cached } ?: matching.first()
    }

    // ----------------------------------------------------------- fill time

    /** True when every tier has reached its capacity. */
    fun isFull(zone: Zone, capacity: Map<String, Int>): Boolean =
        TIERS.all { (zone.held[it] ?: 0) >= (capacity[it] ?: 0) }

    /**
     * The server-clock instant the zone is completely full, or null when it
     * already is. Mirrors `_4e`: each tier still short of capacity is
     * advanced one spawn at a time and the slowest tier wins.
     */
    fun fullAt(zone: Zone, capacity: Map<String, Int>): Long? {
        val short = TIERS.filter { (zone.held[it] ?: 0) < (capacity[it] ?: 0) }
        if (short.isEmpty()) return null
        return short.maxOf { tier ->
            var clock = zone.clocks.getValue(tier)
            for (held in (zone.held[tier] ?: 0) until capacity.getValue(tier)) {
                clock = nextSpawn(zone, tier, clock)
            }
            max(zone.serverTime, clock)
        }
    }
}
