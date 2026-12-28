package app.pubky.observability

import android.content.Context
import io.sentry.Breadcrumb
import io.sentry.KeyValueCollectionBehavior
import io.sentry.SentryEvent
import io.sentry.SentryOptions
import io.sentry.android.core.SentryAndroid
import io.sentry.android.core.SentryAndroidOptions

/**
 * Configures and starts the Sentry Android SDK with the iPhone app's privacy rules and scrubbing.
 *
 * Referenced only by [CrashReporting.start] after the release-build and non-empty-DSN check passes.
 */
internal object SentryCrashReporter {
    const val ENVIRONMENT_PRODUCTION = "production"

    /** Tags Android's DefaultAndroidEventProcessor adds unconditionally that iOS does not send. */
    private val strippedTags = setOf("isSideLoaded", "installerStore")

    fun start(context: Context, dsn: String) {
        SentryAndroid.init(context) { options ->
            configure(options, dsn)
        }
    }

    /**
     * Applies every privacy, data-minimisation and scrubbing switch to [options]. Kept standalone
     * so JVM unit tests can verify every switch without booting Android or contacting Sentry.
     */
    internal fun configure(options: SentryAndroidOptions, dsn: String) {
        options.dsn = dsn
        options.environment = ENVIRONMENT_PRODUCTION

        // Privacy: no default PII, explicit DataCollection off (userInfo, filePaths, cookies,
        // query params, HTTP headers/bodies, DB query data), no server name, no additional/external
        // device probes, no root check, no dependency module list, no external config, no Spotlight.
        @Suppress("DEPRECATION")
        options.isSendDefaultPii = false
        options.dataCollection.apply {
            userInfo = false
            filePaths = false
            databaseQueryData = false
            cookies = KeyValueCollectionBehavior.off()
            urlQueryParams = KeyValueCollectionBehavior.off()
            httpBodies = emptySet()
            httpHeaders.request = KeyValueCollectionBehavior.off()
            httpHeaders.response = KeyValueCollectionBehavior.off()
        }
        options.isAttachServerName = false
        options.isCollectAdditionalContext = false
        options.isCollectExternalStorageContext = false
        options.isEnableRootCheck = false
        options.isSendModules = false
        options.isEnableExternalConfiguration = false
        options.isEnableSpotlight = false

        // No tracing, performance monitoring, profiling, frame metrics or trace-header propagation.
        options.tracesSampleRate = null
        options.tracesSampler = null
        options.profilesSampleRate = null
        options.profileSessionSampleRate = null
        options.anrProfilingSampleRate = null
        options.nonFatalAnrSampleRate = null
        options.isTraceOptionsRequests = false
        options.isEnableAutoActivityLifecycleTracing = false
        options.isEnableActivityLifecycleTracingAutoFinish = false
        options.isEnableUserInteractionTracing = false
        options.isEnableFramesTracking = false
        options.isEnablePerformanceV2 = false
        options.isEnableTimeToFullDisplayTracing = false
        options.isEnableStandaloneAppStartTracing = false
        options.isEnableAppStartProfiling = false
        options.isStartProfilerOnAppStart = false
        options.isEnableLegacyProfiling = false
        options.isEnableAutoTraceIdGeneration = false
        options.isEnableDatabaseTransactionTracing = false
        options.isEnableCacheTracing = false
        options.isEnableQueueTracing = false

        // No screenshots, view hierarchy, session replay, logs or metrics.
        options.isAttachScreenshot = false
        options.isAttachViewHierarchy = false
        options.sessionReplay.sessionSampleRate = null
        options.sessionReplay.onErrorSampleRate = null
        options.logs.isEnabled = false
        options.metrics.isEnabled = false

        // Disable every automatic breadcrumb source (activities, taps, app lifecycle, components,
        // system intents and their extras, network changes, ANR warnings, screen tracking).
        options.enableAllAutoBreadcrumbs(false)
        options.isEnableSystemEventBreadcrumbsExtras = false
        options.isEnableScreenTracking = false

        // Native crash reporting (NDK / Tombstones / Memory Limiter): off.
        // sentry-android-ndk is omitted because Crashpad minidumps capture raw thread stack memory
        // that beforeSend cannot scrub; TombstoneIntegration is off too.
        options.isEnableNdk = false
        options.isEnableNdkAppHangTracking = false
        options.isEnableScopeSync = false
        options.isEnableScopePersistence = false
        options.isTombstoneEnabled = false
        options.isAttachRawTombstone = false
        options.isReportHistoricalTombstones = false
        options.isMemoryLimiterEnabled = false
        options.isReportHistoricalMemoryLimiterExits = false

        // Crash reporting: uncaught exceptions + release-health crash-free sessions.
        // ANRs are turned off (Google Play vitals cover them; AnrV2Integration reads 91 days of
        // ApplicationExitInfo history and populates thread names and native mapping paths).
        options.isEnableUncaughtExceptionHandler = true
        options.isAnrEnabled = false
        options.isAnrReportInDebug = false
        options.isAttachAnrThreadDump = false
        options.isReportHistoricalAnrs = false
        options.isEnableAutoSessionTracking = true
        options.isAttachStacktrace = true
        options.isAttachThreads = false

        // Scrub every event and breadcrumb before it leaves the device.
        options.beforeSend = SentryOptions.BeforeSendCallback { event, _ -> scrub(event) }
        options.beforeBreadcrumb = SentryOptions.BeforeBreadcrumbCallback { breadcrumb, _ -> scrub(breadcrumb) }
    }

    internal fun scrub(event: SentryEvent): SentryEvent {
        // Strip user, installation ID, app permissions/split-APK metadata, sideload/store tags,
        // thread dumps, debug-image file paths, server name and HTTP request data that Android's
        // default event processor or SDK integrations can attach even with sendDefaultPii off.
        event.user = null
        event.contexts.device?.id = null
        event.contexts.app?.apply {
            permissions = null
            splitApks = null
            splitNames = null
        }
        event.threads = null
        event.debugMeta?.images?.forEach { image ->
            image.codeFile = null
            image.debugFile = null
        }
        event.serverName = null
        event.request = null
        for (tag in strippedTags) {
            event.removeTag(tag)
        }

        event.message?.let { message ->
            message.formatted = message.formatted?.let(TelemetryScrubber::scrub)
            message.message = message.message?.let(TelemetryScrubber::scrub)
            message.params = message.params?.map(TelemetryScrubber::scrub)
        }
        event.transaction = event.transaction?.let(TelemetryScrubber::scrub)
        event.exceptions?.forEach { exception ->
            exception.value = exception.value?.let(TelemetryScrubber::scrub)
        }
        event.breadcrumbs?.forEach { breadcrumb ->
            scrub(breadcrumb)
        }
        event.extras?.let { extras ->
            val scrubbed = TelemetryScrubber.scrub(extras)
            event.setExtras(scrubbed.filterValues { it != null }.mapValues { (_, v) -> v!! })
        }
        event.tags?.let { tags ->
            val scrubbed = tags.mapValues { (key, value) ->
                if (TelemetryScrubber.isSensitiveKey(key)) {
                    TelemetryScrubber.SENSITIVE_VALUE_REDACTED
                } else {
                    TelemetryScrubber.scrub(value)
                }
            }
            event.setTags(scrubbed)
        }
        return event
    }

    internal fun scrub(breadcrumb: Breadcrumb): Breadcrumb {
        breadcrumb.message = breadcrumb.message?.let(TelemetryScrubber::scrub)
        val data = breadcrumb.data
        if (data.isNotEmpty()) {
            val scrubbed = TelemetryScrubber.scrub(data)
            for ((key, value) in scrubbed) {
                if (value != null) {
                    breadcrumb.setData(key, value)
                } else {
                    breadcrumb.removeData(key)
                }
            }
        }
        return breadcrumb
    }
}
