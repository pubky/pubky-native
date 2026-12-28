package app.pubky.discovery

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pubky.R
import app.pubky.home.CaptionStyle
import app.pubky.home.DrawerEdge
import app.pubky.home.LabelStyle
import app.pubky.home.LoadPhase
import app.pubky.home.REFLOW_FONT_SCALE
import app.pubky.home.SideDrawer
import app.pubky.home.SideDrawerContent
import app.pubky.home.TagStyle
import app.pubky.home.shortPubky
import app.pubky.hot.TagButton
import app.pubky.navigation.LocalExternalLinks
import app.pubky.nexus.NexusTag
import app.pubky.nexus.NexusUserDetails
import app.pubky.posttext.PostLink
import app.pubky.posttext.WebUrl
import app.pubky.profile.FollowCircle
import app.pubky.profile.MediumBody
import app.pubky.profile.SectionTitle
import app.pubky.profile.dashedBorder
import app.pubky.profile.shownName
import app.pubky.support.LocalSupport
import app.pubky.ui.Avatar
import app.pubky.ui.PubkyButton
import app.pubky.ui.PubkyButtonSize
import app.pubky.ui.PubkyButtonVariant
import app.pubky.ui.TestTags
import app.pubky.ui.theme.PubkyColors
import app.pubky.ui.theme.Spacing
import java.util.Locale

/**
 * The iPhone app's discovery drawer (`DiscoveryDrawerView` in a trailing `SideDrawer`): Who to follow, Hot tags,
 * Experimental (`https://vibes.pubky.app/`) and Feedback. Reuses [SideDrawer], [Avatar], [FollowCircle], [TagButton]
 * and [LocalSupport].
 *
 * Opening (or recreating open on rotation) calls [DiscoveryViewModel.load]: a fresh cache answers with no request,
 * while a stale cache, a prior failure, or an entry dropped by a follow loads again. Tapping an item closes the drawer
 * and opens its destination at once; once the drawer is closing (by an action, back, scrim, swipe or dismiss), nothing
 * in it acts until it is opened again.
 */
@Composable
internal fun DiscoveryDrawer(
    isOpen: Boolean,
    holder: DiscoveryViewModel,
    openProfile: (PostLink.Profile) -> Unit,
    openTag: ((String) -> Unit)?,
    close: (returnFocus: Boolean) -> Unit,
    onClosed: () -> Unit,
) {
    LaunchedEffect(holder, isOpen) {
        if (isOpen) holder.load()
    }
    val state by holder.state.collectAsStateWithLifecycle()
    val gate = remember { OpeningGate(isOpen) }
    gate.sync(isOpen)
    SideDrawer(
        isOpen = isOpen,
        edge = DrawerEdge.END,
        title = stringResource(R.string.home_discover),
        drawerTag = TestTags.DISCOVERY_DRAWER,
        scrimTag = TestTags.DISCOVERY_SCRIM,
        close = { if (gate.take()) close(true) },
        onClosed = onClosed,
    ) {
        DiscoverySections(state, gate, openProfile, openTag, close = { close(false) })
    }
}

/** The drawer and its scrim without the dialog window, so a test can size it. */
@Composable
internal fun DiscoveryDrawerContent(
    shown: MutableTransitionState<Boolean>,
    state: DiscoveryState,
    openProfile: (PostLink.Profile) -> Unit,
    openTag: ((String) -> Unit)?,
    close: () -> Unit,
) {
    val gate = remember { OpeningGate(shown.targetState) }
    gate.sync(shown.targetState)
    SideDrawerContent(
        shown = shown,
        edge = DrawerEdge.END,
        title = stringResource(R.string.home_discover),
        drawerTag = TestTags.DISCOVERY_DRAWER,
        scrimTag = TestTags.DISCOVERY_SCRIM,
        close = { if (gate.take()) close() },
    ) {
        DiscoverySections(state, gate, openProfile, openTag, close)
    }
}

/**
 * Ensures at most one closing action or dismissal wins per opening of the drawer, and that nothing inside the drawer
 * acts during its 250 ms exit slide: [isOpen] stays true while open (for Follow and blurred-avatar reveal, which do not
 * close the drawer), while [take] closes the gate synchronously until the drawer transitions back to open.
 */
private class OpeningGate(initialOpen: Boolean) {
    private var lastOpen = initialOpen
    var isOpen = initialOpen
        private set

    fun sync(isOpen: Boolean) {
        if (isOpen != lastOpen) {
            lastOpen = isOpen
            this.isOpen = isOpen
        }
    }

    fun take(): Boolean {
        if (!isOpen) return false
        isOpen = false
        return true
    }
}

@Composable
private fun DiscoverySections(
    state: DiscoveryState,
    gate: OpeningGate,
    openProfile: (PostLink.Profile) -> Unit,
    openTag: ((String) -> Unit)?,
    close: () -> Unit,
) {
    val start = remember { FocusRequester() }
    LaunchedEffect(start) { start.requestFocus() }
    val large = LocalDensity.current.fontScale >= REFLOW_FONT_SCALE
    val external = LocalExternalLinks.current
    val support = LocalSupport.current
    fun act(action: () -> Unit) {
        if (!gate.take()) return
        close()
        action()
    }

    // 1. Who to follow
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s2), modifier = Modifier.padding(horizontal = SIDE)) {
        SectionTitle(
            text = stringResource(R.string.discovery_who_to_follow),
            modifier = Modifier
                .testTag(TestTags.discoverySection("whoToFollow"))
                .focusRequester(start)
                .focusable(),
        )
        when (state.phase) {
            LoadPhase.Idle, LoadPhase.Loading -> Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.s2).testTag(TestTags.DISCOVERY_LOADING),
            ) {
                CircularProgressIndicator(color = PubkyColors.MutedForeground)
            }
            is LoadPhase.Failed -> Text(
                text = stringResource(R.string.discovery_suggestions_failed),
                style = CaptionStyle,
                color = PubkyColors.MutedForeground,
                modifier = Modifier.testTag(TestTags.DISCOVERY_ERROR).semantics { liveRegion = LiveRegionMode.Polite },
            )
            LoadPhase.Loaded -> {
                for (user in state.page?.suggestions.orEmpty()) {
                    DiscoveryUserRow(user, large, isOpen = { gate.isOpen }) {
                        act { openProfile(PostLink.Profile(user.id)) }
                    }
                }
            }
        }
    }

    // 2. Hot tags
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s2), modifier = Modifier.padding(horizontal = SIDE)) {
        SectionTitle(
            text = stringResource(R.string.discovery_hot_tags),
            modifier = Modifier.testTag(TestTags.discoverySection("hotTags")),
        )
        Column(horizontalAlignment = Alignment.Start) {
            for (tag in state.page?.hotTags.orEmpty()) {
                TagButton(
                    tag = NexusTag(tag.label, emptyList(), tag.taggedCount),
                    testTag = TestTags.discoveryTag(tag.label),
                    open = openTag?.let { open ->
                        {
                            act { open(tag.label) }
                        }
                    },
                )
            }
        }
    }

    // 3. Experimental
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s2), modifier = Modifier.padding(horizontal = SIDE)) {
        SectionTitle(
            text = stringResource(R.string.discovery_experimental),
            modifier = Modifier.testTag(TestTags.discoverySection("experimental")),
        )
        Text(
            text = stringResource(R.string.discovery_experimental_subtitle),
            style = MediumBody,
            color = PubkyColors.SecondaryForeground,
        )
        PubkyButton(
            text = stringResource(R.string.discovery_vibes_button),
            onClick = {
                act { external.open(VIBES_URL) }
            },
            variant = PubkyButtonVariant.Outline,
            size = PubkyButtonSize.Small,
            fullWidth = false,
            icon = R.drawable.ic_wand_sparkles,
            maxLines = if (large) Int.MAX_VALUE else 2,
            modifier = Modifier.testTag(TestTags.DISCOVERY_VIBES),
        )
    }

    // 4. Feedback (shown where the viewer can send feedback, matching Settings ▸ Help)
    if (support != null) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.s2), modifier = Modifier.padding(horizontal = SIDE)) {
            SectionTitle(
                text = stringResource(R.string.discovery_feedback),
                modifier = Modifier.testTag(TestTags.discoverySection("feedback")),
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(Spacing.s4),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(TestTags.DISCOVERY_FEEDBACK)
                    .dashedBorder(PubkyColors.Input)
                    .clip(FeedbackCardShape)
                    .clickable(role = Role.Button) {
                        act { support.openFeedback() }
                    }
                    .padding(Spacing.s6),
            ) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(R.drawable.ic_inbox),
                        contentDescription = null,
                        tint = PubkyColors.MutedForeground,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.discovery_feedback_prompt),
                    style = MediumBody,
                    color = PubkyColors.MutedForeground,
                )
            }
        }
    }
}

/**
 * iOS `UserRow`: 32 dp avatar, bold name, uppercase short pubky and [FollowCircle]. At large font sizes the follow
 * button steps onto its own line so the name keeps its width and wraps whole.
 */
@Composable
private fun DiscoveryUserRow(user: NexusUserDetails, large: Boolean, isOpen: () -> Boolean, openProfile: () -> Unit) {
    if (large) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.s1), modifier = Modifier.fillMaxWidth()) {
            PersonRowButton(user, large = true, isOpen = isOpen, openProfile = openProfile, modifier = Modifier.fillMaxWidth())
            FollowCircle(pubky = user.id, nexusFollowing = false, canAct = isOpen)
        }
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.s2),
            modifier = Modifier.fillMaxWidth(),
        ) {
            PersonRowButton(user, large = false, isOpen = isOpen, openProfile = openProfile, modifier = Modifier.weight(1f))
            FollowCircle(pubky = user.id, nexusFollowing = false, canAct = isOpen)
        }
    }
}

@Composable
private fun PersonRowButton(user: NexusUserDetails, large: Boolean, isOpen: () -> Boolean, openProfile: () -> Unit, modifier: Modifier) {
    val name = shownName(user)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s2),
        modifier = modifier
            .testTag(TestTags.discoverySuggestion(user.id))
            .semantics(mergeDescendants = true) {}
            .heightIn(min = 48.dp)
            .clip(FeedbackCardShape)
            .clickable(onClickLabel = stringResource(R.string.post_a11y_open_profile, name), role = Role.Button, onClick = openProfile),
    ) {
        Avatar(name = user.name.trim().ifEmpty { null }, size = 32.dp, user = user, canReveal = isOpen)
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                style = TagStyle,
                color = PubkyColors.Foreground,
                maxLines = if (large) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = shortPubky(user.id).uppercase(Locale.ROOT),
                style = LabelStyle,
                color = PubkyColors.MutedForeground,
                maxLines = if (large) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

private val SIDE = Spacing.s6
private val FeedbackCardShape = RoundedCornerShape(8.dp)
private val VIBES_URL = checkNotNull(WebUrl.parse("https://vibes.pubky.app/"))
