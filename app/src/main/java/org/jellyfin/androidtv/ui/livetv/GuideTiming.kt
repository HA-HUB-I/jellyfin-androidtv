package org.jellyfin.androidtv.ui.livetv

import android.os.SystemClock
import timber.log.Timber

/**
 * Lightweight timing logs for the phases of opening and paging the Live TV guide. Everything is logged at debug level
 * with the `GuideTiming` prefix so the numbers can be read with `adb logcat | grep GuideTiming`.
 */
object GuideTiming {
	private const val PREFIX = "GuideTiming"

	@Volatile
	private var origin = SystemClock.elapsedRealtime()

	@Volatile
	private var label = "init"

	/** Current time to measure the duration of a phase, pass the result to [log]. */
	@JvmStatic
	fun now(): Long = SystemClock.elapsedRealtime()

	/** Start a new measurement, for example when the guide screen is opened or a page is requested. */
	@JvmStatic
	fun restart(reason: String) {
		label = reason
		origin = now()
		Timber.d("%s start: %s", PREFIX, reason)
	}

	/**
	 * Log that a phase finished. [phaseStart] is the value of [now] taken when the phase began, or 0 when only the time
	 * since the last [restart] is of interest.
	 */
	@JvmStatic
	@JvmOverloads
	fun log(event: String, phaseStart: Long = 0L, details: String = "") {
		val current = now()
		val phase = if (phaseStart > 0L) "${current - phaseStart} ms" else "-"
		Timber.d("%s %s: phase=%s sinceStart=%d ms (%s) %s", PREFIX, event, phase, current - origin, label, details)
	}
}
