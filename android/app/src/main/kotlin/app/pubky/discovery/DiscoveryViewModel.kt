package app.pubky.discovery

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.pubky.home.LoadPhase
import app.pubky.home.unlessLoading
import app.pubky.nexus.DiscoveryPage
import app.pubky.nexus.LocalFirstRead
import app.pubky.nexus.NexusException
import app.pubky.nexus.NexusReader
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What Home's discovery drawer shows: people to follow, hot tags and the load phase. */
@Immutable
data class DiscoveryState(
    val page: DiscoveryPage? = null,
    val phase: LoadPhase = LoadPhase.Idle,
) {
    override fun toString(): String = "DiscoveryState($phase, loaded=${page != null})"
}

/**
 * Backing model for Home's discovery (trailing) drawer: the iPhone app's `DiscoveryModel`.
 *
 * - Local first (`cachedDiscovery`): a fresh cache answers immediately with no request; a stale cache shows while
 *   refreshing in the background; a miss shows the loading state when nothing is shown yet.
 * - No second request while one is already running ([loadJob]).
 * - A failure with nothing shown enters [LoadPhase.Failed] (retrying on the next [load]); a failure while a page is
 *   already shown keeps that page.
 * - One holder belongs to one account ([reader]): once the login ends or the cache moves on, nothing is shown, stored,
 *   or told as a failure.
 */
class DiscoveryViewModel(private val reader: NexusReader) : ViewModel() {
    private val mutableState = MutableStateFlow(DiscoveryState())
    val state: StateFlow<DiscoveryState> = mutableState.asStateFlow()

    private var loadJob: Job? = null

    /** Loads or refreshes the drawer's page; does nothing while a load is already running. */
    fun load() {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch { performLoad() }
    }

    private suspend fun performLoad() {
        val before = state.value.phase
        try {
            when (val cached = reader.read { repository, _ -> repository.cachedDiscovery(reader.viewer) }) {
                is LocalFirstRead.Fresh -> {
                    mutableState.update { it.copy(page = cached.value, phase = LoadPhase.Loaded) }
                    return
                }
                is LocalFirstRead.Stale -> {
                    mutableState.update { it.copy(page = cached.value, phase = LoadPhase.Loaded) }
                }
                LocalFirstRead.Miss -> {
                    mutableState.update { if (it.page == null) it.copy(phase = LoadPhase.Loading) else it }
                }
            }
            val fetched = reader.read { repository, epoch -> repository.fetchDiscovery(reader.viewer, epoch) }
            currentCoroutineContext().ensureActive()
            mutableState.update { it.copy(page = fetched, phase = LoadPhase.Loaded) }
        } catch (error: NexusException) {
            currentCoroutineContext().ensureActive()
            if (error is NexusException.Cancelled) {
                mutableState.update { if (it.phase == LoadPhase.Loading) it.copy(phase = before.unlessLoading()) else it }
                return
            }
            mutableState.update { if (it.page == null) it.copy(phase = LoadPhase.Failed(error)) else it }
        }
    }

    companion object {
        fun factory(reader: NexusReader): ViewModelProvider.Factory =
            viewModelFactory { initializer { DiscoveryViewModel(reader) } }
    }
}
