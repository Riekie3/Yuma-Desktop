/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.online

import app.yumadesktop.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Something being fetched. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>

    data class Failed(
        val error: Throwable,
    ) : Load<Nothing>

    data class Ready<T>(
        val value: T,
    ) : Load<T>
}

/** The value once it is there, else null. */
val <T> Load<T>.valueOrNull: T? get() = (this as? Load.Ready)?.value

/** One page's data: fetched once, kept, retried on request, and grown by [extend]. */
class PageLoader<T>(
    private val scope: CoroutineScope,
    private val name: String,
    private val fetch: suspend () -> T,
) {
    private val mutableState = MutableStateFlow<Load<T>>(Load.Loading)
    val state: StateFlow<Load<T>> = mutableState.asStateFlow()

    private val mutableExtending = MutableStateFlow(false)

    /** True while [extend] fetches more. */
    val extending: StateFlow<Boolean> = mutableExtending.asStateFlow()

    private var job: Job? = null
    private var more: Job? = null

    init {
        load()
    }

    /** Fetches again, unless a fetch is under way. */
    fun load() {
        if (job?.isActive == true) return
        more?.cancel()
        mutableState.value = Load.Loading
        job =
            scope.launch {
                mutableState.value =
                    try {
                        Load.Ready(fetch())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("pages", "Could not load $name: ${e.javaClass.simpleName}: ${e.message?.take(160)}")
                        Load.Failed(e)
                    }
            }
    }

    /**
     * Replaces the value with what [step] makes of it, for example by adding the next part of
     * a long list. Ignored while another step runs; a failed step leaves the value as it was.
     */
    fun extend(step: suspend (T) -> T) {
        if (more?.isActive == true) return
        val current = mutableState.value.valueOrNull ?: return
        mutableExtending.value = true
        more =
            scope.launch {
                try {
                    val next = step(current)
                    mutableState.update { if (it.valueOrNull === current) Load.Ready(next) else it }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("pages", "Could not load more of $name: ${e.javaClass.simpleName}: ${e.message?.take(160)}")
                } finally {
                    mutableExtending.value = false
                }
            }
    }
}

/**
 * The pages looked at lately, so that going back does not fetch them again. The oldest are
 * forgotten after [capacity]; [clear] drops all (another account sees other pages).
 */
class OnlinePages(
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val capacity: Int = 30,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val pages =
        object : LinkedHashMap<String, PageLoader<*>>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PageLoader<*>>?): Boolean = size > capacity
        }

    /** The loader of the page [key], made (and started) the first time. */
    @Suppress("UNCHECKED_CAST")
    @Synchronized
    fun <T> page(
        key: String,
        fetch: suspend () -> T,
    ): PageLoader<T> = pages.getOrPut(key) { PageLoader(scope, key.substringBefore(':'), fetch) } as PageLoader<T>

    @Synchronized
    fun clear() = pages.clear()

    /** Forgets every page when [account] changes; its first value is where it starts. */
    fun clearOn(account: Flow<Any?>) {
        scope.launch { account.distinctUntilChanged().drop(1).collect { clear() } }
    }

    override fun close() = scope.cancel()
}
