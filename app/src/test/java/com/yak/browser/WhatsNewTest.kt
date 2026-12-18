package com.yak.browser

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], instrumentedPackages = ["com.yak.browser"])
class WhatsNewTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    /**
     * Each release registered in [WhatsNew] must have a non-empty array in the
     * default locale. The array names mirror WhatsNew.NOTES; a rename there
     * without one here fails this test loudly instead of crashing at runtime.
     */
    @Test
    fun everyRegisteredReleaseHasNotesInTheDefaultLocale() {
        val registered = listOf(
            "whats_new_1_0_3" to "1.0.3", "whats_new_1_0_4" to "1.0.4",
            "whats_new_1_0_5" to "1.0.5", "whats_new_1_0_6" to "1.0.6",
            "whats_new_1_0_7" to "1.0.7", "whats_new_1_0_8" to "1.0.8",
            "whats_new_1_0_9" to "1.0.9", "whats_new_1_0_10" to "1.0.10",
            "whats_new_1_0_11" to "1.0.11", "whats_new_1_0_12" to "1.0.12",
            "whats_new_1_0_14" to "1.0.14", "whats_new_1_0_15" to "1.0.15",
            "whats_new_1_0_16" to "1.0.16", "whats_new_1_0_17" to "1.0.17",
            "whats_new_1_0_18" to "1.0.18", "whats_new_1_1_1" to "1.1.1"
        )
        for ((arrayName, version) in registered) {
            val id = context.resources.getIdentifier(arrayName, "array", context.packageName)
            assertTrue("$arrayName ($version) is not in the default locale", id != 0)
            assertTrue(
                "$arrayName ($version) is empty",
                context.resources.getStringArray(id).isNotEmpty()
            )
        }
    }

    /** A viewer coming from 1.0.16 sees the 1.0.17, 1.0.18 and 1.1.1 notes, in order. */
    @Test
    fun notesSinceAnOldReleaseIncludeEveryNewerReleaseInOrder() {
        val notes = WhatsNew.notesSince(context, "1.0.16")
        val codex = notes.indexOfFirst { it.contains("Codex") }
        val account = notes.indexOfFirst { it.contains("account question") }
        val moveClock = notes.indexOfFirst { it.contains("Move clock") }
        assertTrue("1.0.17 notes missing", codex >= 0)
        assertTrue("1.0.18 notes missing", account > codex)
        assertTrue("1.1.1 notes missing", moveClock > account)
    }

    /** Already up to date, or a first install: no dialog. */
    @Test
    fun noNotesWhenCaughtUpOrFirstInstall() {
        assertTrue(WhatsNew.notesSince(context, "1.1.1").isEmpty())
        assertTrue(WhatsNew.notesSince(context, null).isEmpty())
    }

    @Test
    fun comparesVersionsNumerically() {
        assertTrue(WhatsNew.compareVersions("1.1.1", "1.0.18") > 0)
        assertTrue(WhatsNew.compareVersions("1.0.9", "1.0.10") < 0)
        assertEquals(0, WhatsNew.compareVersions("1.1.1", "1.1.1"))
    }
}
