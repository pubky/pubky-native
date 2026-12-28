package app.pubky.observability

import app.pubky.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Debug-only check of [BuildConfig] flags: kept under `src/testDebug/` because `src/test/` is
 * shared with release unit tests where `CRASH_REPORTING_ENABLED` is `true`.
 */
class DebugCrashReportingTest {
    @Test
    fun debugBuildHasNoDsnAndDisablesReporting() {
        assertFalse("debug builds must never enable crash reporting", BuildConfig.CRASH_REPORTING_ENABLED)
        assertEquals("debug builds must carry no DSN", "", BuildConfig.SENTRY_DSN)
        assertNull(CrashReporting.activeDsn(BuildConfig.CRASH_REPORTING_ENABLED, BuildConfig.SENTRY_DSN))
    }
}
