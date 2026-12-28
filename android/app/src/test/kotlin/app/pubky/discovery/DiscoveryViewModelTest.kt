package app.pubky.discovery

import app.pubky.home.LoadPhase
import app.pubky.moderation.ModerationRules
import app.pubky.nexus.CrateRulesV1MediaNames
import app.pubky.nexus.Fixtures
import app.pubky.nexus.NexusCache
import app.pubky.nexus.NexusClient
import app.pubky.nexus.NexusConfiguration
import app.pubky.nexus.NexusEndpoints
import app.pubky.nexus.NexusException
import app.pubky.nexus.NexusHttpRequest
import app.pubky.nexus.NexusHttpResponse
import app.pubky.nexus.NexusPolicy
import app.pubky.nexus.NexusReader
import app.pubky.nexus.NexusRepository
import app.pubky.nexus.NexusTransport
import app.pubky.nexus.notFound
import app.pubky.nexus.ok
import app.pubky.nexus.path
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.Timeout
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

/** Discovery drawer's state holder against a fake Nexus, the real repository and a real cache (iOS `DiscoveryModel`). */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoveryViewModelTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(30)

    @get:Rule
    val folder = TemporaryFolder()

    private var now = 1_800_000_000_000L
    private lateinit var directory: File

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        directory = folder.newFolder("nexus-cache")
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun test(body: suspend TestScope.() -> Unit) = runTest(timeout = 10.seconds) { body() }

    private class FakeDiscoveryNexus : NexusTransport {
        val requests = mutableListOf<NexusHttpRequest>()
        var round = ""
        var failsUsers = false
        var failsTags = false
        var flagAuthorB = false
        var holding: (NexusHttpRequest) -> Boolean = { false }
        private val held = mutableListOf<CompletableDeferred<Unit>>()
        val heldCount: Int get() = held.count { !it.isCompleted }

        fun releaseAll() = held.forEach { it.complete(Unit) }

        override suspend fun execute(request: NexusHttpRequest): NexusHttpResponse {
            requests += request
            val tag = round
            val failU = failsUsers
            val failT = failsTags
            val flagB = flagAuthorB
            if (holding(request)) {
                val gate = CompletableDeferred<Unit>().also { held += it }
                withContext(NonCancellable) { gate.await() }
            }
            return when (request.path) {
                "/v1/stream/users" -> {
                    if (failU) throw IOException("users failed")
                    val flaggedTag = if (flagB) """[{"label":"${ModerationRules.PRODUCTION.labels.first()}","taggers":["${ModerationRules.PRODUCTION.moderatorId}"],"taggers_count":1}]""" else "[]"
                    val userB = Fixtures.userJson(Fixtures.AUTHOR_B, "Author B$tag").replace(""""tags":[]""", """"tags":$flaggedTag""")
                    // Includes a repeated entry to verify deduplication.
                    ok("[${Fixtures.userJson(Fixtures.AUTHOR_A, "Author A$tag")},$userB,${Fixtures.userJson(Fixtures.AUTHOR_A, "Duplicate")}]")
                }
                "/v1/tags/hot" -> {
                    if (failT) throw IOException("tags failed")
                    ok(
                        """[
                            {"label":"pubky$tag","taggers_id":["${Fixtures.AUTHOR_A}"],"tagged_count":42,"taggers_count":3},
                            {"label":"bitcoin$tag","taggers_id":["${Fixtures.AUTHOR_B}"],"tagged_count":17,"taggers_count":2},
                            {"label":"pubky$tag","taggers_id":[],"tagged_count":1,"taggers_count":1}
                        ]""",
                    )
                }
                else -> notFound
            }
        }

        fun urls(): List<String> = requests.map { it.url.removePrefix("https://nexus.pubky.app") }
    }

    private fun TestScope.reader(nexus: NexusTransport, viewer: String = Fixtures.VIEWER): NexusReader {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cache = NexusCache(directory, now = { now }, ioDispatcher = dispatcher)
        val client = NexusClient(nexus, dispatcher)
        return NexusReader(viewer, NexusRepository(client, NexusEndpoints(NexusConfiguration.PRODUCTION), CrateRulesV1MediaNames, cache))
    }

    @Test
    fun loadsSuggestionsAndHotTagsDeduplicatesAndRecordsModerationFlags() = test {
        val nexus = FakeDiscoveryNexus().apply { flagAuthorB = true }
        val reader = reader(nexus)
        val holder = DiscoveryViewModel(reader)

        holder.load()
        advanceUntilIdle()

        val state = holder.state.value
        assertEquals(LoadPhase.Loaded, state.phase)
        assertEquals(listOf("Author A", "Author B"), state.page?.suggestions?.map { it.name })
        assertEquals(listOf("pubky" to 42L, "bitcoin" to 17L), state.page?.hotTags?.map { it.label to it.taggedCount })
        assertEquals(
            setOf(
                "/v1/stream/users?source=recommended&user_id=${Fixtures.VIEWER}&viewer_id=${Fixtures.VIEWER}&limit=3",
                "/v1/tags/hot?limit=3",
            ),
            nexus.urls().toSet(),
        )
        assertTrue("flagged user is remembered", Fixtures.AUTHOR_B in reader.repository.moderatedUsers.flagged)
    }

    @Test
    fun freshCacheAsksForNothingAndStaleCacheShowsWhileRefreshing() = test {
        val first = FakeDiscoveryNexus()
        DiscoveryViewModel(reader(first)).also { it.load() }
        advanceUntilIdle()

        // Within TTL: fresh cache answers immediately with no network request.
        now += NexusPolicy.USER_TTL.inWholeMilliseconds / 2
        val freshNexus = FakeDiscoveryNexus()
        val freshHolder = DiscoveryViewModel(reader(freshNexus)).also { it.load() }
        advanceUntilIdle()
        assertEquals(LoadPhase.Loaded, freshHolder.state.value.phase)
        assertEquals(listOf("Author A", "Author B"), freshHolder.state.value.page?.suggestions?.map { it.name })
        assertTrue(freshNexus.requests.isEmpty())

        // Past TTL: stale cache shows immediately, then updates once refresh completes.
        now += NexusPolicy.USER_TTL.inWholeMilliseconds
        val staleNexus = FakeDiscoveryNexus().apply {
            round = "-new"
            holding = { it.path == "/v1/stream/users" }
        }
        val staleHolder = DiscoveryViewModel(reader(staleNexus)).also { it.load() }
        advanceUntilIdle()
        assertEquals(LoadPhase.Loaded, staleHolder.state.value.phase)
        assertEquals(listOf("Author A", "Author B"), staleHolder.state.value.page?.suggestions?.map { it.name })
        assertEquals(1, staleNexus.heldCount)

        staleNexus.releaseAll()
        advanceUntilIdle()
        assertEquals(listOf("Author A-new", "Author B-new"), staleHolder.state.value.page?.suggestions?.map { it.name })
        assertEquals(listOf("pubky-new", "bitcoin-new"), staleHolder.state.value.page?.hotTags?.map { it.label })

        // Past TTL again, refresh fails: keeps existing page without entering Failed.
        now += NexusPolicy.USER_TTL.inWholeMilliseconds + 1
        val failingNexus = FakeDiscoveryNexus().apply { failsUsers = true }
        val keepingHolder = DiscoveryViewModel(reader(failingNexus)).also { it.load() }
        advanceUntilIdle()
        assertEquals(LoadPhase.Loaded, keepingHolder.state.value.phase)
        assertEquals(listOf("Author A-new", "Author B-new"), keepingHolder.state.value.page?.suggestions?.map { it.name })
    }

    @Test
    fun failureWithNothingCachedCanBeRetriedOnNextLoad() = test {
        val nexus = FakeDiscoveryNexus().apply { failsUsers = true }
        val holder = DiscoveryViewModel(reader(nexus))

        holder.load()
        advanceUntilIdle()
        val failed = holder.state.value.phase
        assertTrue("$failed", failed is LoadPhase.Failed && failed.error is NexusException.Network)
        assertNull(holder.state.value.page)

        // Next load retries and succeeds.
        nexus.failsUsers = false
        holder.load()
        advanceUntilIdle()
        assertEquals(LoadPhase.Loaded, holder.state.value.phase)
        assertEquals(listOf("Author A", "Author B"), holder.state.value.page?.suggestions?.map { it.name })
        assertEquals(listOf("pubky", "bitcoin"), holder.state.value.page?.hotTags?.map { it.label })
    }

    @Test
    fun doesNotStartASecondRequestWhileOneRuns() = test {
        val nexus = FakeDiscoveryNexus().apply { holding = { it.path == "/v1/stream/users" } }
        val holder = DiscoveryViewModel(reader(nexus))

        holder.load()
        advanceUntilIdle()
        assertEquals(LoadPhase.Loading, holder.state.value.phase)
        assertEquals(1, nexus.heldCount)
        val countWhileRunning = nexus.requests.size

        // Second call while in flight is ignored.
        holder.load()
        advanceUntilIdle()
        assertEquals(countWhileRunning, nexus.requests.size)

        nexus.releaseAll()
        advanceUntilIdle()
        assertEquals(LoadPhase.Loaded, holder.state.value.phase)
    }

    @Test
    fun accountChangeDropsInFlightResultAndFailureAndIsolatesCache() = test {
        for (failing in listOf(false, true)) {
            directory = folder.newFolder()
            val nexus = FakeDiscoveryNexus().apply {
                failsUsers = failing
                holding = { true }
            }
            val firstReader = reader(nexus, viewer = Fixtures.VIEWER)
            val holder = DiscoveryViewModel(firstReader)
            holder.load()
            advanceUntilIdle()
            assertEquals(LoadPhase.Loading, holder.state.value.phase)

            // Account changes while requests are in flight.
            firstReader.close()
            firstReader.repository.activate(Fixtures.AUTHOR_B)
            nexus.holding = { false }
            nexus.releaseAll()
            advanceUntilIdle()

            assertEquals(LoadPhase.Idle, holder.state.value.phase)
            assertNull(holder.state.value.page)
            assertNull(firstReader.repository.cachedDiscovery(Fixtures.VIEWER).valueOrNull)
            assertNull(firstReader.repository.cachedDiscovery(Fixtures.AUTHOR_B).valueOrNull)

            // Another account's holder loads its own data cleanly.
            nexus.failsUsers = false
            nexus.round = "-other"
            val nextHolder = DiscoveryViewModel(reader(nexus, viewer = Fixtures.AUTHOR_B))
            nextHolder.load()
            advanceUntilIdle()
            assertEquals(LoadPhase.Loaded, nextHolder.state.value.phase)
            assertEquals(listOf("Author A-other", "Author B-other"), nextHolder.state.value.page?.suggestions?.map { it.name })
        }
    }
}
