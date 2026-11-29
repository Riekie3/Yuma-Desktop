/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.search

import app.yumadesktop.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** One results tab for the current query. */
data class TabState(
    val page: ResultPage? = null,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val loadingMore: Boolean = false,
    val moreFailed: Boolean = false,
)

data class SearchState(
    /** What is in the search box. */
    val input: String = "",
    /** Goes up when the app (not typing) changes [input], so the box knows to update itself. */
    val inputRevision: Int = 0,
    /** The search that was run, or empty. */
    val query: String = "",
    val tab: SearchTab = SearchTab.SONGS,
    val tabs: Map<SearchTab, TabState> = emptyMap(),
    val suggestions: List<String> = emptyList(),
) {
    val showResults: Boolean get() = query.isNotEmpty() && input.trim() == query

    val current: TabState get() = tabs[tab] ?: TabState()
}

/**
 * State and actions of the search page. It lives as long as the app, so the page keeps its
 * results when the user goes somewhere else and back.
 */
class SearchController(
    private val source: SearchSource,
    private val history: SearchHistory,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val suggestionDelayMillis: Long = 250,
) {
    private val mutableState = MutableStateFlow(SearchState())
    val state: StateFlow<SearchState> = mutableState.asStateFlow()

    val recent: StateFlow<List<String>> = history.entries.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val mutableFocusPending = MutableStateFlow(false)

    /** True when something (Ctrl+F) asked for the search box to get the cursor. */
    val focusPending: StateFlow<Boolean> = mutableFocusPending.asStateFlow()

    private var suggestionJob: Job? = null

    /** Parent of the requests for the current query; replaced on every new search. */
    private var queryJob: Job = Job()

    fun requestFocus() {
        mutableFocusPending.value = true
    }

    fun focusHandled() {
        mutableFocusPending.value = false
    }

    /** The user typed in the search box. */
    fun onInput(text: String) {
        mutableState.update { it.copy(input = text) }
        suggest(text)
    }

    /** Puts [text] in the box without searching. */
    fun fill(text: String) {
        mutableState.update { it.copy(input = text, inputRevision = it.inputRevision + 1) }
        suggest(text)
    }

    /** Runs a search for [text]. */
    fun submit(text: String = mutableState.value.input) {
        val query = text.trim()
        if (query.isEmpty()) return
        suggestionJob?.cancel()
        queryJob.cancel()
        queryJob = Job(scope.coroutineContext[Job])
        mutableState.update {
            it.copy(
                input = query,
                inputRevision = it.inputRevision + 1,
                query = query,
                tabs = emptyMap(),
                suggestions = emptyList(),
            )
        }
        scope.launch { history.add(query) }
        load(mutableState.value.tab)
    }

    fun selectTab(tab: SearchTab) {
        mutableState.update { it.copy(tab = tab) }
        load(tab)
    }

    /** Tries the current tab again after a failure. */
    fun retry() {
        val state = mutableState.value
        if (state.current.moreFailed) {
            updateTab(state.query, state.tab) { it.copy(moreFailed = false) }
            loadMore()
        } else {
            load(state.tab)
        }
    }

    /** Fetches the next page of the current tab, if there is one. */
    fun loadMore() {
        val state = mutableState.value
        val query = state.query
        val tab = state.tab
        val tabState = state.current
        val page = tabState.page ?: return
        if (page.next.isEmpty() || tabState.loadingMore || tabState.moreFailed) return
        updateTab(query, tab) { it.copy(loadingMore = true) }
        scope.plus(queryJob).launch {
            runRequest({ source.more(page.next) }) { result ->
                updateTab(query, tab) { old ->
                    val more = result.getOrNull() ?: return@updateTab old.copy(loadingMore = false, moreFailed = true)
                    val known = page.items.mapTo(HashSet()) { it.id }
                    val fresh = more.items.filterNot { it.id in known }
                    // A page with nothing new ends the list, so the app cannot ask forever.
                    val next = if (fresh.isEmpty()) emptyList() else more.next
                    old.copy(page = ResultPage(page.items + fresh, next), loadingMore = false)
                }
            }
        }
    }

    fun removeFromHistory(query: String) {
        scope.launch { history.remove(query) }
    }

    fun clearHistory() {
        scope.launch { history.clear() }
    }

    fun close() {
        scope.cancel()
    }

    private fun load(tab: SearchTab) {
        val state = mutableState.value
        val query = state.query
        if (query.isEmpty()) return
        val tabState = state.tabs[tab] ?: TabState()
        if (tabState.loading || tabState.page != null) return
        updateTab(query, tab) { TabState(loading = true) }
        scope.plus(queryJob).launch {
            runRequest({ source.search(query, tab) }) { result ->
                updateTab(query, tab) { TabState(page = result.getOrNull(), failed = result.isFailure) }
            }
        }
    }

    private suspend fun runRequest(
        request: suspend () -> ResultPage,
        apply: (Result<ResultPage>) -> Unit,
    ) {
        val result = runCatching { request() }
        result.exceptionOrNull()?.let { error ->
            if (error is CancellationException) throw error
            Log.w("search", "Search request failed", error)
        }
        apply(result)
    }

    /** Changes a tab, but only while [query] is still the current search. */
    private fun updateTab(
        query: String,
        tab: SearchTab,
        change: (TabState) -> TabState,
    ) {
        mutableState.update { state ->
            if (state.query != query) {
                state
            } else {
                state.copy(tabs = state.tabs + (tab to change(state.tabs[tab] ?: TabState())))
            }
        }
    }

    private fun suggest(text: String) {
        suggestionJob?.cancel()
        val query = text.trim()
        if (query.isEmpty()) {
            mutableState.update { it.copy(suggestions = emptyList()) }
            return
        }
        suggestionJob =
            scope.launch {
                delay(suggestionDelayMillis) // wait until the typing pauses
                val result = runCatching { source.suggestions(query) }
                result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                mutableState.update { state ->
                    if (state.input.trim() != query) state else state.copy(suggestions = result.getOrDefault(emptyList()))
                }
            }
    }
}
