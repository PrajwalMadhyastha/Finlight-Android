package io.pm.finlight.utils

import java.text.SimpleDateFormat
import java.util.TimeZone

/**
 * Runs [block] with the JVM default time zone set to [zoneId] and every formatter in [pinnedFormatters] set to
 * that zone, restoring the previous default zone and each formatter's previous zone afterwards (also on failure).
 * Pass the cached `FormatUtils.getFormatter(...)` instances a screen uses: they keep the zone from when they were
 * first created on the thread and do not follow `TimeZone.setDefault`.
 */
internal fun <T> withDefaultTimeZone(
    zoneId: String,
    vararg pinnedFormatters: SimpleDateFormat,
    block: () -> T,
): T {
    val target = TimeZone.getTimeZone(zoneId)
    check(target.id == zoneId) { "Unknown time zone: $zoneId" }
    val previousDefault = TimeZone.getDefault()
    val previousFormatterZones = pinnedFormatters.map { it.timeZone }
    TimeZone.setDefault(target)
    pinnedFormatters.forEach { it.timeZone = target }
    return try {
        block()
    } finally {
        TimeZone.setDefault(previousDefault)
        pinnedFormatters.forEachIndexed { index, formatter ->
            formatter.timeZone = previousFormatterZones[index]
        }
    }
}
