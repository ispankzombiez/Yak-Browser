package com.yak.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Golden-value tests for [StockSchedule], the transcription of the stock
 * model yakkamon.com runs in its own client bundle.
 *
 * Every expected number below was minted by replaying the site's code
 * (a JavaScript copy of `Ht`/`Wwe`/`Ov`/`_4e`) against a state message
 * captured live from the game, so a regression here means the app would
 * stop agreeing with what the map pins actually show.
 */
class StockScheduleTest {

    private val serverTime = 1_796_415_092_690L

    /** Safari (the game's "Clover Meadow") as captured live. */
    private val safari = StockSchedule.Zone(
        id = "safari",
        seed = 2_003_078_408L,
        anchor = 1_796_357_282_892L,
        devTimeScale = 1,
        clocks = mapOf(
            "common" to 1_796_414_882_892L,
            "uncommon" to 1_796_410_252_363L,
            "exotic" to 1_796_388_196_201L
        ),
        held = emptyMap(),
        vip = true,
        percent = 0,
        fullInMin = null,
        fullInMax = null,
        serverTime = serverTime
    )

    /** Bramble Fields as captured live. */
    private val bramble = StockSchedule.Zone(
        id = "bramble",
        seed = 296_485_166L,
        anchor = 1_796_357_356_354L,
        devTimeScale = 1,
        clocks = mapOf(
            "common" to 1_796_414_956_354L,
            "uncommon" to 1_796_400_745_764L,
            "exotic" to 1_796_405_346_479L
        ),
        held = emptyMap(),
        vip = true,
        percent = 0,
        fullInMin = null,
        fullInMax = null,
        serverTime = serverTime
    )

    /** Mistmere Marsh as captured live — one common already held. */
    private val mistmere = StockSchedule.Zone(
        id = "mistmere",
        seed = 816_007_183L,
        anchor = 1_796_357_356_447L,
        devTimeScale = 1,
        clocks = mapOf(
            "common" to 1_796_414_956_447L,
            "uncommon" to 1_796_410_725_533L,
            "exotic" to 1_796_414_350_092L
        ),
        held = mapOf("common" to 1),
        vip = true,
        percent = 4,
        fullInMin = null,
        fullInMax = null,
        serverTime = serverTime
    )

    private fun withPill(zone: StockSchedule.Zone, min: Long?, max: Long?) =
        zone.copy(fullInMin = min, fullInMax = max)

    // ---------------------------------------------------------------- hash

    @Test
    fun rollMatchesTheSitesSeededHash() {
        data class Case(val seed: Long, val zone: String, val tier: String, val band: Int, val index: Int, val expected: Double)

        val cases = listOf(
            Case(2_003_078_408L, "safari", "common", 0, 0, 0.7918925897683948),
            Case(2_003_078_408L, "safari", "exotic", 0, 0, 0.9560740110464394),
            Case(2_003_078_408L, "safari", "exotic", 3, 7, 0.8593181206379086),
            Case(2_003_078_408L, "safari", "uncommon", 5, 2, 0.8311037113890052),
            Case(296_485_166L, "bramble", "common", 0, 0, 0.5646046528127044),
            Case(296_485_166L, "bramble", "exotic", 0, 0, 0.5590247914660722),
            Case(296_485_166L, "bramble", "exotic", 3, 7, 0.572028084192425),
            Case(296_485_166L, "bramble", "uncommon", 5, 2, 0.6523293687496334),
            Case(816_007_183L, "mistmere", "common", 0, 0, 0.7912189385388047),
            Case(816_007_183L, "mistmere", "exotic", 0, 0, 0.37284282757900655),
            Case(816_007_183L, "mistmere", "exotic", 3, 7, 0.9747758468147367),
            Case(816_007_183L, "mistmere", "uncommon", 5, 2, 0.00909922388382256)
        )
        for (c in cases) {
            assertEquals("${c.zone} ${c.tier} band ${c.band} #${c.index}",
                c.expected, StockSchedule.roll(c.seed, c.zone, c.tier, c.band, c.index), 0.0)
        }
    }

    // -------------------------------------------------------------- bands

    @Test
    fun bandTimesMatchTheSitesJitteredSpawns() {
        assertEquals(listOf(1_796_384_817_823L),
            StockSchedule.bandTimes(safari, "exotic", 0))
        assertEquals(listOf(1_796_408_069_129L, 1_796_410_252_363L),
            StockSchedule.bandTimes(safari, "uncommon", 1))

        assertEquals(listOf(1_796_373_456_268L),
            StockSchedule.bandTimes(bramble, "exotic", 0))
        assertEquals(listOf(1_796_391_515_336L, 1_796_400_745_764L),
            StockSchedule.bandTimes(bramble, "uncommon", 1))

        assertEquals(listOf(1_796_368_094_321L),
            StockSchedule.bandTimes(mistmere, "exotic", 0))
        assertEquals(listOf(1_796_399_492_069L, 1_796_410_725_533L),
            StockSchedule.bandTimes(mistmere, "uncommon", 1))
    }

    @Test
    fun commonSpawnsAreAFixedIntervalWhileScatteredTiersLandInsideABand() {
        val interval = 30L * 60_000L
        val width = StockSchedule.BAND_MS
        for (zone in listOf(safari, bramble, mistmere)) {
            val common = zone.clocks.getValue("common")
            assertEquals("${zone.id} common", common + interval,
                StockSchedule.nextSpawn(zone, "common", common))

            for (tier in listOf("uncommon", "exotic")) {
                val clock = zone.clocks.getValue(tier)
                val next = StockSchedule.nextSpawn(zone, tier, clock)
                assertTrue("next $tier spawn for ${zone.id} must be after the clock", next > clock)
                // The instant belongs to exactly one band's jittered list —
                // scattered spawns are never a clean multiple of the interval.
                val band = Math.floorDiv(next - zone.anchor, width).toInt()
                assertTrue(
                    "$tier@$next must be one of ${zone.id}'s band $band spawns",
                    StockSchedule.bandTimes(zone, tier, band).contains(next)
                )
                assertTrue(
                    "$tier@$next must fall inside ${zone.id}'s band $band",
                    next >= zone.anchor + band * width && next < zone.anchor + (band + 1L) * width
                )
            }
        }
    }

    // -------------------------------------------------------- next spawns

    @Test
    fun nextSpawnMatchesTheSitesWalkForEachZoneAndTier() {
        fun next(zone: StockSchedule.Zone) = StockSchedule.TIERS.associateWith {
            StockSchedule.nextSpawn(zone, it, zone.clocks.getValue(it))
        }

        assertEquals(
            mapOf(
                "common" to 1_796_416_682_892L,
                "uncommon" to 1_796_416_370_379L,
                "exotic" to 1_796_435_015_915L
            ),
            next(safari)
        )
        assertEquals(
            mapOf(
                "common" to 1_796_416_756_354L,
                "uncommon" to 1_796_424_263_800L,
                "exotic" to 1_796_438_608_569L
            ),
            next(bramble)
        )
        assertEquals(
            mapOf(
                "common" to 1_796_416_756_447L,
                "uncommon" to 1_796_422_444_847L,
                "exotic" to 1_796_442_666_104L
            ),
            next(mistmere)
        )
    }

    @Test
    fun walkingSixSpawnsAheadStaysOnTheSitesGrid() {
        fun walk(zone: StockSchedule.Zone, tier: String, steps: Int): Long {
            var clock = zone.clocks.getValue(tier)
            repeat(steps) { clock = StockSchedule.nextSpawn(zone, tier, clock) }
            return clock
        }
        // Jittered tiers re-enter their band walk, so a long walk exercises
        // band boundaries rather than simple addition.
        assertEquals(1_796_486_393_093L, walk(safari, "uncommon", 6))
        assertEquals(1_796_567_527_324L, walk(safari, "exotic", 6))
        assertEquals(1_796_479_699_064L, walk(bramble, "uncommon", 6))
        assertEquals(1_796_575_065_067L, walk(bramble, "exotic", 6))
        assertEquals(1_796_485_101_288L, walk(mistmere, "uncommon", 6))
        assertEquals(1_796_567_838_142L, walk(mistmere, "exotic", 6))
    }

    // -------------------------------------------------------- count mode

    @Test
    fun spawnsAfterMergesEveryTierInAscendingOrder() {
        assertEquals(
            listOf(1_796_416_370_379L, 1_796_416_682_892L, 1_796_418_482_892L,
                1_796_420_282_892L, 1_796_422_082_892L),
            StockSchedule.spawnsAfter(safari, serverTime, 5)
        )
        assertEquals(listOf(1_796_416_370_379L),
            StockSchedule.spawnsAfter(safari, serverTime, 1))
        assertEquals(
            listOf(1_796_416_756_354L, 1_796_418_556_354L, 1_796_420_356_354L),
            StockSchedule.spawnsAfter(bramble, serverTime, 3)
        )
        assertEquals(
            listOf(1_796_416_756_447L, 1_796_418_556_447L, 1_796_420_356_447L,
                1_796_422_156_447L),
            StockSchedule.spawnsAfter(mistmere, serverTime, 4)
        )
    }

    @Test
    fun spawnsAfterCountsSpawnsThatAlreadyHappenedWhenTheyPostDateThePreviousAlert() {
        // `from` sits between two common spawns: the fixed-interval tier must
        // resume from the grid rather than skip to the most recent clock, and
        // an uncommon band entry inside the window must still be counted.
        val from = 1_796_400_000_000L
        assertEquals(
            listOf(1_796_400_482_892L, 1_796_402_282_892L, 1_796_404_082_892L,
                1_796_405_882_892L, 1_796_407_682_892L, 1_796_408_069_129L),
            StockSchedule.spawnsAfter(safari, from, 6)
        )
    }

    @Test
    fun spawnsAfterTreatsAnAlertLandingOnASpawnInstantAsExclusive() {
        val exactlyOnCommonSpawn = bramble.clocks.getValue("common")
        assertEquals(
            listOf(1_796_416_756_354L, 1_796_418_556_354L, 1_796_420_356_354L),
            StockSchedule.spawnsAfter(bramble, exactlyOnCommonSpawn, 3)
        )
        assertEquals(emptyList<Long>(), StockSchedule.spawnsAfter(safari, serverTime, 0))
    }

    // ----------------------------------------------------------- capacity

    @Test
    fun capacityForReadsTheSplitOffThePinPercentBar() {
        // 0 % held in a VIP zone: only the splits that round to 0 % qualify,
        // and only the ones whose fill time matches the countdown pill.
        val pill = withPill(safari, 71_300_403L - 60_000L, 71_300_403L)
        val split = requireNotNull(StockSchedule.capacityFor(pill, null))
        assertEquals(mapOf("common" to 0, "uncommon" to 6, "exotic" to 0), split)

        // The pill disambiguates: exotic splits fill far later than it says.
        assertEquals(setOf("common", "uncommon", "exotic"), split.keys)
        assertEquals(6, split.getValue("uncommon"))
        assertEquals(0, split.getValue("exotic"))

        // A split already believed and still consistent with the pill wins,
        // so the app does not flip-flop between two equally good readings.
        val held = mapOf("common" to 18, "uncommon" to 6, "exotic" to 0)
        assertEquals(held, StockSchedule.capacityFor(pill, held))
    }

    @Test
    fun capacityForHoldsTheLastKnownSplitWhileTheMapIsOffScreen() {
        val offScreen = safari.copy(percent = null, fullInMin = null, fullInMax = null)
        val cached = mapOf("common" to 18, "uncommon" to 6, "exotic" to 4)
        assertEquals(cached, StockSchedule.capacityFor(offScreen, cached))
        assertNull(StockSchedule.capacityFor(offScreen, null))

        // Mistmere's 4 % bar admits two splits; the pill picks between them.
        val pill = withPill(mistmere, 1_796_485_101_288L - serverTime - 60_000L,
            1_796_485_101_288L - serverTime)
        val split = requireNotNull(StockSchedule.capacityFor(pill, null))
        assertEquals(mapOf("common" to 18, "uncommon" to 6, "exotic" to 0), split)
    }

    @Test
    fun capacityForFallsBackWhenNoSplitMatchesThePill() {
        val nonsense = withPill(safari, 1_000L, 2_000L)
        val cached = mapOf("common" to 18, "uncommon" to 6, "exotic" to 4)
        assertEquals(cached, StockSchedule.capacityFor(nonsense, cached))
        // Nothing cached and nothing believable: leave it unresolvable rather
        // than guess a split that would produce a wrong alert time.
        assertNull(StockSchedule.capacityFor(nonsense, null))
    }

    // ----------------------------------------------------------- fill time

    @Test
    fun exactCapacityAndFillTimesAgreeWithTheConnectedDevicesMap() {
        val now = 1_796_421_968_506L
        val live = listOf(
            Triple(safari.copy(
                serverTime = now,
                clocks = mapOf("common" to 1_796_420_282_892L,
                    "uncommon" to 1_796_416_370_379L, "exotic" to 1_796_388_196_201L)
            ), 24, 1_796_502_254_640L),
            Triple(bramble.copy(
                serverTime = now,
                clocks = mapOf("common" to 1_796_420_356_354L,
                    "uncommon" to 1_796_400_745_764L, "exotic" to 1_796_405_346_479L)
            ), 28, 1_796_504_184_191L),
            Triple(mistmere.copy(
                serverTime = now, held = emptyMap(),
                clocks = mapOf("common" to 1_796_420_356_447L,
                    "uncommon" to 1_796_410_725_533L, "exotic" to 1_796_414_350_092L)
            ), 28, 1_796_517_409_332L)
        )
        for ((zone, total, fullAt) in live) {
            val capacity = requireNotNull(StockSchedule.capacityFromTotal(total))
            assertEquals(fullAt, StockSchedule.fullAt(zone, capacity))
        }
    }

    @Test
    fun countedArrivalsExcludeLockedAndAlreadyFullTiers() {
        val zone = safari.copy(held = mapOf("common" to 17, "uncommon" to 6))
        val capacity = requireNotNull(StockSchedule.capacityFromTotal(24))
        assertEquals(listOf(1_796_416_682_892L), StockSchedule.arrivals(zone, capacity))
        assertEquals(emptyList<Long>(), StockSchedule.arrivals(
            zone.copy(held = mapOf("common" to 18, "uncommon" to 6)), capacity))
        assertNull(StockSchedule.capacityFromTotal(25))
    }

    @Test
    fun fullAtMatchesTheSitesCountdownPillForEachSplit() {
        val safariSplits = listOf(
            mapOf("common" to 18, "uncommon" to 0, "exotic" to 0) to 1_796_447_282_892L,
            mapOf("common" to 0, "uncommon" to 6, "exotic" to 0) to 1_796_486_393_093L,
            mapOf("common" to 18, "uncommon" to 6, "exotic" to 0) to 1_796_486_393_093L,
            mapOf("common" to 0, "uncommon" to 0, "exotic" to 4) to 1_796_528_377_740L,
            mapOf("common" to 18, "uncommon" to 0, "exotic" to 4) to 1_796_528_377_740L,
            mapOf("common" to 0, "uncommon" to 6, "exotic" to 4) to 1_796_528_377_740L,
            mapOf("common" to 18, "uncommon" to 6, "exotic" to 4) to 1_796_528_377_740L
        )
        for ((split, expected) in safariSplits) {
            assertEquals("safari $split", expected, StockSchedule.fullAt(safari, split))
        }

        val brambleSplits = listOf(
            mapOf("common" to 18, "uncommon" to 0, "exotic" to 0) to 1_796_447_356_354L,
            mapOf("common" to 0, "uncommon" to 6, "exotic" to 0) to 1_796_479_699_064L,
            mapOf("common" to 18, "uncommon" to 6, "exotic" to 0) to 1_796_479_699_064L,
            mapOf("common" to 18, "uncommon" to 6, "exotic" to 4) to 1_796_504_184_191L
        )
        for ((split, expected) in brambleSplits) {
            assertEquals("bramble $split", expected, StockSchedule.fullAt(bramble, split))
        }

        assertEquals(1_796_485_101_288L,
            StockSchedule.fullAt(mistmere, mapOf("common" to 18, "uncommon" to 6, "exotic" to 0)))
        assertEquals(1_796_517_409_332L,
            StockSchedule.fullAt(mistmere, mapOf("common" to 18, "uncommon" to 6, "exotic" to 4)))
    }

    @Test
    fun fullAtIsNullOrWhenEveryTierIsAlreadyHeld() {
        assertNull(StockSchedule.fullAt(safari, mapOf("common" to 0, "uncommon" to 0, "exotic" to 0)))
        assertTrue(StockSchedule.isFull(safari, mapOf("common" to 0, "uncommon" to 0, "exotic" to 0)))
        assertFalse(StockSchedule.isFull(safari, mapOf("common" to 18, "uncommon" to 0, "exotic" to 0)))
        assertTrue(StockSchedule.isFull(
            mistmere,
            mapOf("common" to 1, "uncommon" to 0, "exotic" to 0)
        ))
        assertFalse(StockSchedule.isFull(
            mistmere,
            mapOf("common" to 18, "uncommon" to 6, "exotic" to 4)
        ))
    }
}
