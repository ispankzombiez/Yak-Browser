package com.yak.browser

import android.content.Context

/**
 * "What's New" notes shown once after an app update.
 *
 * Add a localized string array per release (ascending version order).
 * Versions are compared numerically: "1.0.10" sorts after "1.0.9".
 */
object WhatsNew {

    private val NOTES = listOf(
        "1.0.3" to R.array.whats_new_1_0_3,
        "1.0.4" to R.array.whats_new_1_0_4,
        "1.0.5" to R.array.whats_new_1_0_5,
        "1.0.6" to R.array.whats_new_1_0_6,
        "1.0.7" to R.array.whats_new_1_0_7,
        "1.0.8" to R.array.whats_new_1_0_8,
        "1.0.9" to R.array.whats_new_1_0_9,
        "1.0.10" to R.array.whats_new_1_0_10,
        "1.0.11" to R.array.whats_new_1_0_11,
        "1.0.12" to R.array.whats_new_1_0_12,
        "1.0.14" to R.array.whats_new_1_0_14,
        "1.0.15" to R.array.whats_new_1_0_15,
        "1.0.16" to R.array.whats_new_1_0_16,
        "1.0.17" to R.array.whats_new_1_0_17,
        "1.0.18" to R.array.whats_new_1_0_18,
        "1.1.1" to R.array.whats_new_1_1_1
    )

    /** Bullet points for everything newer than [lastSeenVersion], in order. */
    fun notesSince(context: Context, lastSeenVersion: String?): List<String> {
        if (lastSeenVersion == null) return emptyList()
        return NOTES
            .filter { (version, _) -> compareVersions(version, lastSeenVersion) > 0 }
            .flatMap { context.resources.getStringArray(it.second).toList() }
    }

    /** Numeric dotted-version compare: -1 / 0 / +1. */
    fun compareVersions(a: String, b: String): Int {
        val pa = a.split('.').mapNotNull { it.toIntOrNull() }
        val pb = b.split('.').mapNotNull { it.toIntOrNull() }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return if (x < y) -1 else 1
        }
        return 0
    }
}
