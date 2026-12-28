package app.pubky.observability

import android.content.Context
import app.pubky.BuildConfig

/**
 * Entry point for release-only crash reporting through Sentry.
 *
 * Every reference to `io.sentry.*` lives in [SentryCrashReporter] so that when reporting is
 * disabled or the build carries no DSN, [start] returns immediately without loading any SDK class
 * or adding startup cost.
 */
object CrashReporting {
    /**
     * Starts crash reporting only for a `release` build carrying a non-blank DSN. Does nothing on
     * `debug`, `minified`, `benchmark`, `shrunk` or on a `release` build made without a DSN.
     */
    fun start(context: Context): Boolean = startIfEnabled(
        reportingEnabled = BuildConfig.CRASH_REPORTING_ENABLED,
        rawDsn = BuildConfig.SENTRY_DSN,
    ) { dsn ->
        SentryCrashReporter.start(context, dsn)
    }

    /** Testable gate that invokes [starter] with the trimmed DSN only when reporting is active. */
    internal inline fun startIfEnabled(
        reportingEnabled: Boolean,
        rawDsn: String?,
        starter: (String) -> Unit,
    ): Boolean {
        val dsn = activeDsn(reportingEnabled = reportingEnabled, rawDsn = rawDsn) ?: return false
        starter(dsn)
        return true
    }

    /** The trimmed DSN when this build is permitted to report, or null otherwise. */
    internal fun activeDsn(reportingEnabled: Boolean, rawDsn: String?): String? {
        if (!reportingEnabled) return null
        val trimmed = rawDsn?.trim().orEmpty()
        return trimmed.ifEmpty { null }
    }
}
