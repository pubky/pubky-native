package app.pubky.observability

import io.sentry.Breadcrumb
import io.sentry.Hint
import io.sentry.JsonSerializer
import io.sentry.KeyValueCollectionBehavior
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.android.core.SentryAndroidOptions
import io.sentry.protocol.App
import io.sentry.protocol.DebugImage
import io.sentry.protocol.DebugMeta
import io.sentry.protocol.Device
import io.sentry.protocol.Message
import io.sentry.protocol.Request
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryThread
import io.sentry.protocol.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter

/**
 * Tests for crash-reporting gating (release builds with a DSN only), every privacy switch on
 * [SentryAndroidOptions], and end-to-end event and breadcrumb scrubbing.
 */
class CrashReportingTest {
    private val pubky = "zm5a38z6ijwqhwmhgbnt91a8bb5hg9fir39rqmxmi1jc5uitezxy"
    private val homeserver = "https://_pubky.$pubky/pub/pubky.app/profile.json"
    private val email = "bob@example.com"
    private val phone = "+44 20 7946 0958"
    private val inviteCode = "TEST-9876-ABCD"
    private val filePath = "/storage/emulated/0/Download/Alice Smith (Private).jpg"
    private val contentUri = "content://media/external/images/My(Private)File.jpg"
    private val fakeDsn = "https://00000000000000000000000000000000@o0.ingest.sentry.io/0"

    @Test
    fun staysOffWhenNoDsnIsSet() {
        var started = false
        for (raw in listOf(null, "", "   ", "\t\n")) {
            assertFalse(
                CrashReporting.startIfEnabled(reportingEnabled = true, rawDsn = raw) { started = true },
            )
        }
        assertFalse("SDK must not start without a DSN", started)
    }

    @Test
    fun staysOffForDebugAndTestOnlyBuildsEvenWhenADsnIsSupplied() {
        var started = false
        val startedNow = CrashReporting.startIfEnabled(
            reportingEnabled = false,
            rawDsn = fakeDsn,
        ) { started = true }
        assertFalse(startedNow)
        assertFalse("SDK must not start when reportingEnabled is false", started)
    }

    @Test
    fun startsWithTrimmedDsnOnReleaseBuildCarryingADsn() {
        var receivedDsn: String? = null
        val started = CrashReporting.startIfEnabled(
            reportingEnabled = true,
            rawDsn = "  $fakeDsn  ",
        ) { dsn -> receivedDsn = dsn }
        assertTrue(started)
        assertEquals(fakeDsn, receivedDsn)
    }

    @Test
    fun configureTurnsOffPiiTracingBreadcrumbsNativeAndExtraCollection() {
        val options = SentryAndroidOptions()
        SentryCrashReporter.configure(options, fakeDsn)

        assertEquals(fakeDsn, options.dsn)
        assertEquals(SentryCrashReporter.ENVIRONMENT_PRODUCTION, options.environment)

        // Privacy / no PII / explicit DataCollection off / no extra device probes.
        @Suppress("DEPRECATION")
        assertFalse(options.isSendDefaultPii)
        assertFalse(options.dataCollectionResolver.isUserInfo)
        assertFalse(options.dataCollectionResolver.isFilePaths)
        assertFalse(options.dataCollectionResolver.isDatabaseQueryData)
        assertEquals(KeyValueCollectionBehavior.off().mode, options.dataCollectionResolver.cookies.mode)
        assertEquals(KeyValueCollectionBehavior.off().mode, options.dataCollectionResolver.urlQueryParams.mode)
        assertEquals(KeyValueCollectionBehavior.off().mode, options.dataCollectionResolver.httpRequestHeaders.mode)
        assertEquals(KeyValueCollectionBehavior.off().mode, options.dataCollectionResolver.httpResponseHeaders.mode)
        assertFalse(options.dataCollectionResolver.isIncomingRequestBody)
        assertFalse(options.dataCollectionResolver.isOutgoingRequestBody)
        assertFalse(options.isAttachServerName)
        assertFalse(options.isCollectAdditionalContext)
        assertFalse(options.isCollectExternalStorageContext)
        assertFalse(options.isEnableRootCheck)
        assertFalse(options.isSendModules)
        assertFalse(options.isEnableExternalConfiguration)
        assertFalse(options.isEnableSpotlight)

        // No tracing, performance or profiling.
        assertNull(options.tracesSampleRate)
        assertNull(options.tracesSampler)
        assertNull(options.profilesSampleRate)
        assertNull(options.profileSessionSampleRate)
        assertNull(options.anrProfilingSampleRate)
        assertNull(options.nonFatalAnrSampleRate)
        assertFalse(options.isTracingEnabled)
        assertFalse(options.isProfilingEnabled)
        assertFalse(options.isContinuousProfilingEnabled)
        assertFalse(options.isTraceOptionsRequests)
        assertFalse(options.isEnableAutoActivityLifecycleTracing)
        assertFalse(options.isEnableActivityLifecycleTracingAutoFinish)
        assertFalse(options.isEnableUserInteractionTracing)
        assertFalse(options.isEnableFramesTracking)
        assertFalse(options.isEnablePerformanceV2)
        assertFalse(options.isEnableTimeToFullDisplayTracing)
        assertFalse(options.isEnableStandaloneAppStartTracing)
        assertFalse(options.isEnableAppStartProfiling)
        assertFalse(options.isStartProfilerOnAppStart)
        assertFalse(options.isEnableLegacyProfiling)
        assertFalse(options.isEnableAutoTraceIdGeneration)
        assertFalse(options.isEnableDatabaseTransactionTracing)
        assertFalse(options.isEnableCacheTracing)
        assertFalse(options.isEnableQueueTracing)

        // No screenshots, view hierarchy, session replay, logs or metrics.
        assertFalse(options.isAttachScreenshot)
        assertFalse(options.isAttachViewHierarchy)
        assertNull(options.sessionReplay.sessionSampleRate)
        assertNull(options.sessionReplay.onErrorSampleRate)
        assertFalse(options.logs.isEnabled)
        assertFalse(options.metrics.isEnabled)

        // No automatic breadcrumbs of any kind.
        assertFalse(options.isEnableActivityLifecycleBreadcrumbs)
        assertFalse(options.isEnableAppLifecycleBreadcrumbs)
        assertFalse(options.isEnableSystemEventBreadcrumbs)
        assertFalse(options.isEnableSystemEventBreadcrumbsExtras)
        assertFalse(options.isEnableAppComponentBreadcrumbs)
        assertFalse(options.isEnableUserInteractionBreadcrumbs)
        assertFalse(options.isEnableNetworkEventBreadcrumbs)
        assertFalse(options.isEnableAnrWarningBreadcrumbs)
        assertFalse(options.isEnableScreenTracking)

        // No native crash reporting (NDK / tombstones / memory limiter).
        assertFalse(options.isEnableNdk)
        assertFalse(options.isEnableNdkAppHangTracking)
        assertFalse(options.isEnableScopeSync)
        assertFalse(options.isEnableScopePersistence)
        assertFalse(options.isTombstoneEnabled)
        assertFalse(options.isAttachRawTombstone)
        assertFalse(options.isReportHistoricalTombstones)
        assertFalse(options.isMemoryLimiterEnabled)
        assertFalse(options.isReportHistoricalMemoryLimiterExits)

        // Core crash + release-health session switches kept on; ANR reporting off.
        assertTrue(options.isEnableUncaughtExceptionHandler)
        assertFalse(options.isAnrEnabled)
        assertFalse(options.isAnrReportInDebug)
        assertFalse(options.isAttachAnrThreadDump)
        assertFalse(options.isReportHistoricalAnrs)
        assertTrue(options.isEnableAutoSessionTracking)
        assertTrue(options.isAttachStacktrace)
        assertFalse(options.isAttachThreads)

        assertNotNull(options.beforeSend)
        assertNotNull(options.beforeBreadcrumb)
    }

    @Test
    fun scrubsABreadcrumbsMessageAndData() {
        val breadcrumb = Breadcrumb().apply {
            level = SentryLevel.INFO
            category = "nexus"
            message = "GET pubky://$pubky/pub/pubky.app/profile.json"
            setData("contact", email)
            setData("name", "Bob")
            setData("status", 503)
        }

        val scrubbed = SentryCrashReporter.scrub(breadcrumb)

        assertEquals("GET ${TelemetryScrubber.PUBKY_REDACTED}", scrubbed.message)
        assertEquals(TelemetryScrubber.EMAIL_REDACTED, scrubbed.data["contact"])
        assertEquals(TelemetryScrubber.SENSITIVE_VALUE_REDACTED, scrubbed.data["name"])
        assertEquals(503, scrubbed.data["status"])
        assertEquals(3, scrubbed.data.size)
    }

    @Test
    fun scrubsAllSensitiveDataAcrossMessageExceptionBreadcrumbAndExtras() {
        val options = SentryAndroidOptions()
        SentryCrashReporter.configure(options, fakeDsn)

        val payload = "pubky=$pubky homeserver=$homeserver email=$email phone=$phone invite=$inviteCode path=\"$filePath\" uri=\"$contentUri\""

        val event = SentryEvent().apply {
            message = Message().apply {
                formatted = "Message: $payload"
                message = "Template: $payload"
                params = listOf(pubky, homeserver, email, phone, inviteCode, filePath, contentUri)
            }
            exceptions = listOf(
                SentryException().apply {
                    type = "IllegalStateException"
                    value = "Exception: $payload"
                },
            )
            addBreadcrumb(
                Breadcrumb().apply {
                    category = "app"
                    message = "Breadcrumb: $payload"
                    setData("detail", payload)
                    setData("name", "Alice")
                    setData("nested", mapOf("info" to payload, "count" to 3))
                    setData("status", 503)
                },
            )
            setExtra("detail", payload)
            setExtra("author_id", pubky)
            setExtra("nested", mapOf("note" to payload, "retries" to 2))
            setExtra("items", listOf(pubky, homeserver, email, phone, inviteCode, filePath, 7))
            user = User().apply {
                id = "random-install-uuid"
                email = this@CrashReportingTest.email
            }
            contexts.setDevice(
                Device().apply {
                    id = "random-install-uuid"
                    model = "Pixel 9"
                },
            )
            contexts.setApp(
                App().apply {
                    appName = "Pubky"
                    appVersion = "0.1.0"
                    permissions = mapOf("INTERNET" to "granted", "CAMERA" to "not_granted")
                    splitApks = true
                    splitNames = listOf("config.arm64_v8a", "config.en")
                },
            )
            threads = listOf(
                SentryThread().apply {
                    id = 42L
                    name = "OkHttp https://_pubky.$pubky/..."
                },
            )
            debugMeta = DebugMeta().apply {
                images = listOf(
                    DebugImage().apply {
                        type = DebugImage.PROGUARD
                        uuid = "11111111-2222-3333-4444-555555555555"
                    },
                    DebugImage().apply {
                        type = "elf"
                        debugId = "abcdef01"
                        codeFile = "/data/app/~~hash==/app.pubky.mobile/lib/arm64/libpubky_app_specs_ffi.so"
                        debugFile = "/data/app/~~hash==/app.pubky.mobile/lib/arm64/libpubky_app_specs_ffi.so.dbg"
                    },
                )
            }
            serverName = "localhost"
            request = Request().apply { url = homeserver }
            setTag("isSideLoaded", "true")
            setTag("installerStore", "com.android.vending")
            setTag("safe", "value")
        }

        val scrubbed = requireNotNull(options.beforeSend?.execute(event, Hint()))

        // Serialize through Sentry's own serializer so nothing hidden in any field can slip past.
        val serialized = StringWriter().also { JsonSerializer(options).serialize(scrubbed, it) }.toString()
        val forbidden = listOf(
            pubky,
            homeserver,
            email,
            phone,
            inviteCode,
            filePath,
            "Alice Smith",
            "(Private)",
            contentUri,
            "Alice",
            "random-install-uuid",
            "isSideLoaded",
            "installerStore",
            "com.android.vending",
            "not_granted",
            "config.arm64_v8a",
            "config.en",
            "split_names",
            "split_apks",
            "OkHttp",
            "/data/app/",
            "libpubky_app_specs_ffi.so",
        )
        for (secret in forbidden) {
            assertFalse("scrubbed event must not contain '$secret': $serialized", secret in serialized)
        }

        // Verify stripped Android-only metadata and preserved operational / symbolication values.
        assertNull(scrubbed.user)
        assertNull(scrubbed.contexts.device?.id)
        assertEquals("Pixel 9", scrubbed.contexts.device?.model)
        assertEquals("Pubky", scrubbed.contexts.app?.appName)
        assertEquals("0.1.0", scrubbed.contexts.app?.appVersion)
        assertNull(scrubbed.contexts.app?.permissions)
        assertNull(scrubbed.contexts.app?.splitApks)
        assertNull(scrubbed.contexts.app?.splitNames)
        assertFalse("serialized event must not contain app permissions", "\"permissions\"" in serialized)
        assertTrue("threads must be dropped", scrubbed.threads.isNullOrEmpty())
        assertFalse("serialized event must not contain threads", "\"threads\"" in serialized)
        val images = requireNotNull(scrubbed.debugMeta?.images)
        assertEquals(2, images.size)
        assertEquals("11111111-2222-3333-4444-555555555555", images[0].uuid)
        assertEquals(DebugImage.PROGUARD, images[0].type)
        assertEquals("abcdef01", images[1].debugId)
        assertNull(images[1].codeFile)
        assertNull(images[1].debugFile)
        assertFalse("serialized event must not contain code_file", "\"code_file\"" in serialized)
        assertFalse("serialized event must not contain debug_file", "\"debug_file\"" in serialized)
        assertTrue("ProGuard UUID must stay in serialized output", "11111111-2222-3333-4444-555555555555" in serialized)
        assertNull(scrubbed.serverName)
        assertNull(scrubbed.request)
        assertNull(scrubbed.getTag("isSideLoaded"))
        assertNull(scrubbed.getTag("installerStore"))
        assertEquals("value", scrubbed.getTag("safe"))

        val crumb = scrubbed.breadcrumbs!!.single()
        assertEquals(TelemetryScrubber.SENSITIVE_VALUE_REDACTED, crumb.data["name"])
        assertEquals(503, crumb.data["status"])
        assertEquals(TelemetryScrubber.SENSITIVE_VALUE_REDACTED, scrubbed.getExtra("author_id"))
        @Suppress("UNCHECKED_CAST")
        val nestedExtra = scrubbed.getExtra("nested") as Map<String, Any?>
        assertEquals(2, nestedExtra["retries"])
    }
}
