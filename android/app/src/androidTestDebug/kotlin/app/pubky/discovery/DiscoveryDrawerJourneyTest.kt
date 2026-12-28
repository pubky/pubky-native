package app.pubky.discovery

import android.view.KeyEvent
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pubky.AppContainer
import app.pubky.R
import app.pubky.compose.ComposerDraftStore
import app.pubky.debug.ScriptedWrites
import app.pubky.debug.SyntheticHot
import app.pubky.debug.SyntheticNexus
import app.pubky.debug.syntheticHomeFeed
import app.pubky.home.LoadPhase
import app.pubky.home.assertShownWhole
import app.pubky.moderation.LocalProtections
import app.pubky.navigation.ExternalLinks
import app.pubky.navigation.LocalExternalLinks
import app.pubky.navigation.PubkyApp
import app.pubky.nexus.DiscoveryPage
import app.pubky.nexus.LocalFirstRead
import app.pubky.nexus.NexusHotTag
import app.pubky.nexus.NexusUserDetails
import app.pubky.pictures.LocalPictures
import app.pubky.social.LocalFollows
import app.pubky.support.LocalSupport
import app.pubky.support.SupportTags
import app.pubky.ui.TestTags
import app.pubky.ui.tapInPlace
import app.pubky.ui.theme.PubkyTheme
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Home's discovery drawer on the debug build's synthetic Nexus: iOS's `DiscoveryDrawerView` as a reader uses it. */
@RunWith(AndroidJUnit4::class)
class DiscoveryDrawerJourneyTest {
    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val cacheRoot = File(context.cacheDir, "discovery-drawer-${UUID.randomUUID()}")
    private val nexus = SyntheticNexus(
        latencyMillis = 0,
        script = SyntheticNexus.Script(newPostsPerRefresh = 0, failOlderPages = emptySet()),
        withProtected = true,
    )
    private val writes = ScriptedWrites(latencyMillis = 0)
    private val scope = MainScope()
    private val container by lazy {
        AppContainer(
            syntheticHomeFeed(
                cacheRoot,
                nexus,
                login = writes.login,
                composers = writes.composers(ComposerDraftStore(File(cacheRoot, "drafts")), scope),
            ),
        )
    }

    private val cy = SyntheticNexus.CY
    private val dee = SyntheticNexus.DEE
    private val gil = SyntheticNexus.GIL

    @After
    fun cleanUp() {
        instrumentation.setInTouchMode(true)
        scope.cancel()
        cacheRoot.deleteRecursively()
    }

    @Test
    fun opensShowsSuggestionsAndHotTagsOpensProfileAndTagFollowsAndUpdatesProfileCountAndOpensVibesAndFeedback() {
        compose.setContent { PubkyTheme { PubkyApp(container = container) } }
        waitFor { exists(TestTags.HOME_LIST) }

        openDrawer()
        waitFor { exists(TestTags.discoverySuggestion(cy.id)) }
        // All four sections in iOS's order.
        compose.onNodeWithTag(TestTags.discoverySection("whoToFollow")).assertIsDisplayed()
        compose.onNodeWithTag(TestTags.discoverySuggestion(cy.id)).assertIsDisplayed()
        compose.onNodeWithTag(TestTags.discoverySuggestion(dee.id)).assertIsDisplayed()
        compose.onNodeWithTag(TestTags.discoverySuggestion(gil.id)).assertIsDisplayed()
        // Flagged user's avatar is blurred by moderation rules.
        waitFor {
            compose.onAllNodes(hasTestTag(TestTags.AVATAR_BLURRED) and hasAnyAncestor(hasTestTag(TestTags.discoverySuggestion(gil.id))), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        val firstTag = SyntheticHot.LABELS.first()
        compose.onNodeWithTag(TestTags.discoverySection("hotTags")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(TestTags.discoveryTag(firstTag)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(TestTags.discoverySection("experimental")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(TestTags.DISCOVERY_VIBES).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(TestTags.discoverySection("feedback")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(TestTags.DISCOVERY_FEEDBACK).performScrollTo().assertIsDisplayed()

        // Open a profile before following to populate the profile cache and read Cy's follower count.
        compose.onNodeWithTag(TestTags.discoverySuggestion(cy.id)).performScrollTo().performClick()
        waitFor { !exists(TestTags.DISCOVERY_DRAWER) && exists(TestTags.SCREEN_USER_PROFILE) }
        waitFor { profileName() == cy.name }
        val followersBefore = compose.onNodeWithTag(TestTags.PROFILE_FOLLOWERS).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        compose.onNodeWithTag(TestTags.PROFILE_BACK).performClick()
        waitFor { exists(TestTags.SCREEN_HOME) }

        // Open drawer, follow Cy -> button updates immediately, cache is invalidated; after Nexus indexes it, profile shows Following and incremented follower count.
        openDrawer()
        waitFor { exists(TestTags.followButton(cy.id)) }
        compose.onNodeWithTag(TestTags.followButton(cy.id)).assertIsNotSelected().performClick()
        waitFor { isFollowing(cy.id) && isEnabled(cy.id) }
        assertEquals(1, writes.sent.size)
        val repository = checkNotNull(container.feed(context)).reader.repository
        waitFor { runBlocking { repository.cachedUser(cy.id, SyntheticNexus.VIEWER.id) == LocalFirstRead.Miss } }
        nexus.indexFollow(cy.id, true)

        compose.onNodeWithTag(TestTags.discoverySuggestion(cy.id)).performScrollTo().performClick()
        waitFor { !exists(TestTags.DISCOVERY_DRAWER) && exists(TestTags.SCREEN_USER_PROFILE) }
        waitFor { profileName() == cy.name }
        compose.onNodeWithTag(TestTags.followButton(cy.id)).performScrollTo().assertIsSelected()
        val followersAfter = compose.onNodeWithTag(TestTags.PROFILE_FOLLOWERS).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertTrue("follower count rose from $followersBefore to $followersAfter", followersAfter != followersBefore && followersAfter.startsWith("2"))
        compose.onNodeWithTag(TestTags.PROFILE_BACK).performClick()
        waitFor { exists(TestTags.SCREEN_HOME) }

        // Open a hot tag -> closes drawer and opens Search filtered to that tag.
        openDrawer()
        compose.onNodeWithTag(TestTags.discoveryTag(firstTag)).performScrollTo().performClick()
        waitFor { !exists(TestTags.DISCOVERY_DRAWER) && exists(TestTags.SCREEN_SEARCH) }
        waitFor { exists(TestTags.searchTag(firstTag)) }
        compose.onNodeWithTag(TestTags.SEARCH_BACK).performClick()
        waitFor { exists(TestTags.SCREEN_HOME) }

        // Experimental link -> closes drawer and opens "Leave Pubky?" for vibes.pubky.app.
        openDrawer()
        compose.onNodeWithTag(TestTags.DISCOVERY_VIBES).performScrollTo().performClick()
        waitFor { !exists(TestTags.DISCOVERY_DRAWER) && exists(TestTags.LEAVE) }
        compose.onNodeWithTag(TestTags.LEAVE_ADDRESS).assertTextContains("https://vibes.pubky.app/")
        compose.onNodeWithTag(TestTags.LEAVE_CANCEL).performClick()
        waitFor { !exists(TestTags.LEAVE) }

        // Feedback card -> closes drawer and opens the existing feedback form.
        openDrawer()
        compose.onNodeWithTag(TestTags.DISCOVERY_FEEDBACK).performScrollTo().performClick()
        waitFor { !exists(TestTags.DISCOVERY_DRAWER) && exists(SupportTags.FEEDBACK) }
        // Feedback focuses its text field, so the keyboard can shift Cancel as it slides in.
        compose.tapInPlace(SupportTags.FEEDBACK_CANCEL)
        waitFor { !exists(SupportTags.FEEDBACK) && exists(TestTags.SCREEN_HOME) }
    }

    /**
     * Once the drawer starts sliding shut (from an action or from scrim/back/swipe), nothing in it acts during the exit
     * (navigation, Follow, blurred-avatar reveal, or a second close flipping returnFocus) until reopened; two follows in
     * a row in an open drawer both work without closing it.
     */
    @Test
    fun secondTapDuringExitOpensNothingUntilReopened() {
        val feed = checkNotNull(container.feed(context))
        val composers = checkNotNull(feed.composers)
        val follows = composers.follows
        val support = checkNotNull(composers.support)
        val holder = DiscoveryViewModel(feed.reader)
        var isOpen by mutableStateOf(true)
        val closeCalls = mutableListOf<Boolean>()
        val openedProfiles = mutableListOf<String>()
        val openedTags = mutableListOf<String>()
        var openedVibes = 0
        val external = ExternalLinks(asks = { false }, ask = {}, browse = { openedVibes += 1 })
        compose.setContent {
            PubkyTheme {
                CompositionLocalProvider(
                    LocalPictures provides feed.pictures,
                    LocalProtections provides feed.protections,
                    LocalFollows provides follows,
                    LocalExternalLinks provides external,
                    LocalSupport provides support,
                ) {
                    DiscoveryDrawer(
                        isOpen = isOpen,
                        holder = holder,
                        openProfile = { openedProfiles += it.pubky },
                        openTag = { openedTags += it },
                        close = { returnFocus ->
                            closeCalls += returnFocus
                            isOpen = false
                        },
                        onClosed = {},
                    )
                }
            }
        }
        val blurredGil = hasTestTag(TestTags.AVATAR_BLURRED) and hasAnyAncestor(hasTestTag(TestTags.discoverySuggestion(gil.id)))
        waitFor { exists(TestTags.discoverySuggestion(cy.id)) && compose.onAllNodes(blurredGil, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()

        // Two follows in a row in the open drawer both write and leave the drawer open.
        compose.onNodeWithTag(TestTags.followButton(cy.id)).performClick()
        waitFor { isFollowing(cy.id) && isEnabled(cy.id) && writes.sent.size == 1 }
        compose.onNodeWithTag(TestTags.followButton(dee.id)).performClick()
        waitFor { isFollowing(dee.id) && isEnabled(dee.id) && writes.sent.size == 2 }
        assertTrue("following leaves the drawer open", exists(TestTags.DISCOVERY_DRAWER))
        assertTrue(closeCalls.isEmpty())

        try {
            // Pause the clock so the 250 ms exit stays on screen after the first tap.
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag(TestTags.discoverySuggestion(cy.id)).performClick()
            compose.mainClock.advanceTimeBy(64)
            assertTrue("drawer is still sliding out", exists(TestTags.DISCOVERY_DRAWER))
            // Double tap, another row, a tag, the link, Feedback, Follow, blurred-avatar reveal and scrim while closing must all do nothing.
            compose.onNodeWithTag(TestTags.discoverySuggestion(cy.id)).performClick()
            compose.onNodeWithTag(TestTags.discoverySuggestion(dee.id)).performClick()
            compose.onNodeWithTag(TestTags.discoveryTag(SyntheticHot.LABELS.first())).performClick()
            compose.onNodeWithTag(TestTags.DISCOVERY_VIBES).performSemanticsAction(SemanticsActions.OnClick)
            compose.onNodeWithTag(TestTags.DISCOVERY_FEEDBACK).performSemanticsAction(SemanticsActions.OnClick)
            compose.onNodeWithTag(TestTags.followButton(gil.id)).performClick()
            compose.onNodeWithTag(TestTags.followButton(gil.id)).performSemanticsAction(SemanticsActions.OnClick)
            compose.onNode(blurredGil, useUnmergedTree = true).performClick()
            compose.onNodeWithTag(TestTags.DISCOVERY_SCRIM).performTouchInput { click(Offset(8.dp.toPx(), centerY)) }
            assertEquals(listOf(cy.id), openedProfiles)
            assertTrue(openedTags.isEmpty())
            assertEquals(0, openedVibes)
            assertEquals(null, support.feedback)
            assertFalse(follows.isFollowing(gil.id, nexus = false))
            assertEquals(2, writes.sent.size)
            assertTrue("blurred avatar stays blurred during exit", feed.protections.isAvatarBlurred(gil.id))
            assertEquals("scrim tap during exit does not flip returnFocus", listOf(false), closeCalls)

            compose.mainClock.advanceTimeBy(500)
            compose.mainClock.autoAdvance = true
            waitFor { !exists(TestTags.DISCOVERY_DRAWER) }

            // Closing by scrim also blocks taps, Follow and avatar reveal during the exit.
            compose.runOnUiThread { isOpen = true }
            waitFor { exists(TestTags.discoverySuggestion(dee.id)) }
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag(TestTags.DISCOVERY_SCRIM).performTouchInput { click(Offset(8.dp.toPx(), centerY)) }
            compose.mainClock.advanceTimeBy(64)
            assertTrue("drawer is still sliding out", exists(TestTags.DISCOVERY_DRAWER))
            compose.onNodeWithTag(TestTags.discoverySuggestion(dee.id)).performClick()
            compose.onNodeWithTag(TestTags.discoveryTag(SyntheticHot.LABELS.first())).performClick()
            compose.onNodeWithTag(TestTags.DISCOVERY_VIBES).performSemanticsAction(SemanticsActions.OnClick)
            compose.onNodeWithTag(TestTags.DISCOVERY_FEEDBACK).performSemanticsAction(SemanticsActions.OnClick)
            compose.onNodeWithTag(TestTags.followButton(gil.id)).performClick()
            compose.onNode(blurredGil, useUnmergedTree = true).performClick()
            assertEquals(listOf(cy.id), openedProfiles)
            assertTrue(openedTags.isEmpty())
            assertEquals(0, openedVibes)
            assertEquals(null, support.feedback)
            assertFalse(follows.isFollowing(gil.id, nexus = false))
            assertEquals(2, writes.sent.size)
            assertTrue("blurred avatar stays blurred during scrim exit", feed.protections.isAvatarBlurred(gil.id))
            assertEquals(listOf(false, true), closeCalls)

            compose.mainClock.advanceTimeBy(500)
            compose.mainClock.autoAdvance = true
            waitFor { !exists(TestTags.DISCOVERY_DRAWER) }

            // Reopening allows Follow, blurred-avatar reveal and actions again.
            compose.runOnUiThread { isOpen = true }
            waitFor { exists(TestTags.discoverySuggestion(gil.id)) }
            compose.waitForIdle()
            compose.onNodeWithTag(TestTags.followButton(gil.id)).performClick()
            waitFor { isFollowing(gil.id) && isEnabled(gil.id) && writes.sent.size == 3 }
            compose.onNode(blurredGil, useUnmergedTree = true).performClick()
            waitFor { !feed.protections.isAvatarBlurred(gil.id) }
            compose.onNodeWithTag(TestTags.discoverySuggestion(dee.id)).performClick()
            assertEquals(listOf(cy.id, dee.id), openedProfiles)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun failedLoadLeavesRestOfDrawerAndHomeUsableAndReopeningRetries() {
        nexus.script.suggestionsToFail.set(1)
        compose.setContent { PubkyTheme { PubkyApp(container = container) } }
        waitFor { exists(TestTags.HOME_LIST) }

        openDrawer()
        waitFor { exists(TestTags.DISCOVERY_ERROR) }
        compose.onNodeWithTag(TestTags.DISCOVERY_ERROR).assertIsDisplayed()
        // Rest of the drawer stays usable.
        compose.onNodeWithTag(TestTags.DISCOVERY_VIBES).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(TestTags.DISCOVERY_FEEDBACK).performScrollTo().assertIsDisplayed()

        // Close with system back; Home is still usable.
        pressBack()
        waitFor { !exists(TestTags.DISCOVERY_DRAWER) }
        compose.onNodeWithTag(TestTags.HOME_LIST).assertIsDisplayed()

        // Reopen -> retries automatically and loads suggestions and hot tags.
        openDrawer()
        waitFor { exists(TestTags.discoverySuggestion(cy.id)) }
        assertFalse(exists(TestTags.DISCOVERY_ERROR))
        compose.onNodeWithTag(TestTags.discoveryTag(SyntheticHot.LABELS.first())).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun rotationWithDrawerOpenKeepsItOpenWithoutExtraRequests() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { PubkyTheme { PubkyApp(container = container) } }
        waitFor { exists(TestTags.HOME_LIST) }
        openDrawer()
        waitFor { exists(TestTags.discoverySuggestion(cy.id)) }
        val requests = nexus.requests.size

        restoration.emulateSavedInstanceStateRestore()
        waitFor { exists(TestTags.DISCOVERY_DRAWER) && exists(TestTags.discoverySuggestion(cy.id)) }
        assertEquals(requests, nexus.requests.size)

        // Tap the scrim beside the trailing drawer (on the left side) to close.
        compose.onNodeWithTag(TestTags.DISCOVERY_SCRIM).performTouchInput { click(Offset(8.dp.toPx(), centerY)) }
        waitFor { !exists(TestTags.DISCOVERY_DRAWER) }
    }

    @Test
    fun swipeTowardsTrailingEdgeClosesOnlyPastAThirdOfItsWidth() = swipesAcrossAThird(fontScale = 1f, width = 256.dp)

    @Test
    fun swipeTowardsTrailingEdgeClosesWiderDrawerOnlyPastAThirdOfItsWidth() = swipesAcrossAThird(fontScale = 2f, width = 360.dp)

    private fun swipesAcrossAThird(fontScale: Float, width: Dp) {
        var closed = 0
        val open = MutableTransitionState(true)
        val state = sampleLoadedState()
        compose.setContent {
            val sized = DeviceConfigurationOverride.ForcedSize(DpSize(640.dp, 640.dp)) then DeviceConfigurationOverride.FontScale(fontScale)
            DeviceConfigurationOverride(sized) {
                PubkyTheme {
                    DiscoveryDrawerContent(open, state, openProfile = {}, openTag = {}, close = { closed += 1 })
                }
            }
        }
        val drawer = compose.onNodeWithTag(TestTags.DISCOVERY_DRAWER).assertWidthIsEqualTo(width)
        val rightEdge = drawer.getUnclippedBoundsInRoot().right
        fun swipeRight(distance: Dp) {
            drawer.performTouchInput {
                down(center)
                moveBy(Offset(viewConfiguration.touchSlop + distance.toPx(), 0f))
                up()
            }
            compose.waitForIdle()
        }

        swipeRight(width / 3 - 4.dp)
        assertEquals("just short of a third", 0, compose.runOnIdle { closed })
        assertEquals(rightEdge.value, drawer.getUnclippedBoundsInRoot().right.value, 0.5f)
        swipeRight(width / 3 + 4.dp)
        assertEquals("just past it", 1, compose.runOnIdle { closed })
    }

    @Test
    fun talkBackNamesHeadingsTargetsAndFocusReturnWork() {
        lateinit var input: InputModeManager
        instrumentation.setInTouchMode(false)
        compose.setContent {
            input = LocalInputModeManager.current
            PubkyTheme { PubkyApp(container = container) }
        }
        waitFor { exists(TestTags.HOME_LIST) }
        waitFor { compose.runOnIdle { input.inputMode } == InputMode.Keyboard }

        val button = compose.onNodeWithTag(TestTags.HOME_DISCOVERY_BUTTON)
        button.assertContentDescriptionEquals(context.getString(R.string.home_discover))
            .assertTouchHeightIsEqualTo(48.dp).assertTouchWidthIsEqualTo(48.dp)
        val config = button.fetchSemanticsNode().config
        assertEquals(Role.Button, config[SemanticsProperties.Role])
        assertEquals(context.getString(R.string.home_discover_open), config[SemanticsActions.OnClick].label)

        button.performSemanticsAction(SemanticsActions.OnClick)
        waitFor { exists(TestTags.DISCOVERY_DRAWER) && exists(TestTags.discoverySuggestion(cy.id)) }
        compose.waitForIdle()

        compose.onNodeWithTag(TestTags.discoverySection("whoToFollow")).assertIsFocused()
        for (section in listOf("whoToFollow", "hotTags", "experimental", "feedback")) {
            val heading = compose.onNodeWithTag(TestTags.discoverySection(section)).performScrollTo().fetchSemanticsNode().config
            assertTrue(section, SemanticsProperties.Heading in heading)
        }
        val person = compose.onNodeWithTag(TestTags.discoverySuggestion(cy.id)).performScrollTo()
        assertEquals(Role.Button, person.fetchSemanticsNode().config[SemanticsProperties.Role])
        assertEquals(context.getString(R.string.post_a11y_open_profile, cy.name), person.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        person.assertHeightIsAtLeast(48.dp)

        compose.onNodeWithTag(TestTags.DISCOVERY_DRAWER).performSemanticsAction(SemanticsActions.Dismiss)
        waitFor { !exists(TestTags.DISCOVERY_DRAWER) }
        compose.waitForIdle()
        button.assertIsFocused()
    }

    @Test
    fun narrowScreenAtTwiceTheFontSizeDrawsEveryTextWholeAndKeeps48dpTargets() {
        val open = MutableTransitionState(true)
        val feed = checkNotNull(container.feed(context))
        val state = sampleLoadedState()
        compose.setContent {
            val narrowAndLarge = DeviceConfigurationOverride.ForcedSize(DpSize(320.dp, 640.dp)) then
                DeviceConfigurationOverride.FontScale(2f)
            DeviceConfigurationOverride(narrowAndLarge) {
                PubkyTheme {
                    CompositionLocalProvider(
                        LocalFollows provides feed.composers?.follows,
                        LocalSupport provides feed.composers?.support,
                    ) {
                        DiscoveryDrawerContent(open, state, openProfile = {}, openTag = {}, close = {})
                    }
                }
            }
        }
        compose.waitForIdle()

        // Scroll through the drawer so every section is laid out and check targets >= 48 dp.
        val interactiveTags = listOf(
            TestTags.discoverySuggestion(cy.id),
            TestTags.followButton(cy.id),
            TestTags.discoveryTag("synthetic"),
            TestTags.DISCOVERY_VIBES,
            TestTags.DISCOVERY_FEEDBACK,
        )
        for (tag in interactiveTags) {
            val node = compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            val bounds = node.fetchSemanticsNode().touchBoundsInRoot
            val least = with(compose.density) { 48.dp.toPx() } - 1f
            assertTrue("$tag touch bounds too small: $bounds", bounds.width >= least && bounds.height >= least)
        }

        // Every visible text inside the drawer (not hidden short pubkys) is shown whole without clipping or ellipsis.
        val texts = compose.onAllNodes(hasAnyAncestor(hasTestTag(TestTags.DISCOVERY_DRAWER)), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .mapNotNull { it.config.getOrElseNullable(SemanticsActions.GetTextLayoutResult) { null }?.action }
        assertTrue("found drawer texts", texts.size >= 8)
        for (layoutOf in texts) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.runOnUiThread { layoutOf(layouts) }
            assertShownWhole(layouts.single())
        }
    }

    /** Benchmark / read-only build (`composers = null`): drawer works without Follow buttons or Feedback. */
    @Test
    fun withoutAWayToWriteShowsSuggestionsTagsAndExperimentalWithoutFollowOrFeedback() {
        compose.setContent { PubkyTheme { PubkyApp(container.feed(context), composers = null) } }
        waitFor { exists(TestTags.HOME_LIST) }

        openDrawer()
        waitFor { exists(TestTags.discoverySuggestion(cy.id)) }
        assertFalse(exists(TestTags.followButton(cy.id)))
        assertFalse(exists(TestTags.DISCOVERY_FEEDBACK))
        compose.onNodeWithTag(TestTags.discoveryTag(SyntheticHot.LABELS.first())).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(TestTags.DISCOVERY_VIBES).performScrollTo().assertIsDisplayed()
    }

    // Helpers

    private fun sampleLoadedState(): DiscoveryState = DiscoveryState(
        page = DiscoveryPage(
            suggestions = listOf(
                NexusUserDetails(id = cy.id, name = cy.name, indexedAt = 1L),
                NexusUserDetails(id = dee.id, name = dee.name, indexedAt = 1L),
            ),
            hotTags = listOf(
                NexusHotTag("synthetic", emptyList(), 453L, 5L),
                NexusHotTag("fixtures", emptyList(), 443L, 4L),
                NexusHotTag("long-read", emptyList(), 433L, 3L),
            ),
        ),
        phase = LoadPhase.Loaded,
    )

    private fun openDrawer() {
        compose.onNodeWithTag(TestTags.HOME_DISCOVERY_BUTTON).performClick()
        waitFor { exists(TestTags.DISCOVERY_DRAWER) }
        compose.waitForIdle()
    }

    private fun profileName(): String? = compose.onAllNodesWithTag(TestTags.PROFILE_NAME).fetchSemanticsNodes()
        .singleOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.single()?.text

    private fun isFollowing(pubky: String) = compose.onNodeWithTag(TestTags.followButton(pubky)).fetchSemanticsNode().config[SemanticsProperties.Selected]

    private fun isEnabled(pubky: String) = SemanticsProperties.Disabled !in compose.onNodeWithTag(TestTags.followButton(pubky)).fetchSemanticsNode().config

    private fun pressBack() = instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)

    private fun exists(tag: String): Boolean = compose.onAllNodesWithTag(tag).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private fun waitFor(condition: () -> Boolean) = compose.waitUntil(timeoutMillis = 10_000L, condition = condition)
}
