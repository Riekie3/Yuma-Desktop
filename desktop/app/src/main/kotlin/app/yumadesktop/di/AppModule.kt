/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.di

import app.yumadesktop.platform.AppPaths
import app.yumadesktop.player.MpvPlayerEngine
import app.yumadesktop.player.PlayerEngine
import app.yumadesktop.search.SearchController
import app.yumadesktop.search.SearchHistory
import app.yumadesktop.search.SearchSource
import app.yumadesktop.search.YouTubeSearchSource
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.stream.StreamResolver
import app.yumadesktop.ui.images.createImageLoader
import app.yumadesktop.youtube.YouTubeSession
import org.koin.core.module.Module
import org.koin.core.module.dsl.onClose
import org.koin.core.module.dsl.withOptions
import org.koin.dsl.module

/** All Koin modules of the app. Later tasks add their own modules here. */
fun appModules(paths: AppPaths): List<Module> =
    listOf(
        platformModule(paths),
        youTubeModule(),
        searchModule(),
        playerModule(),
        streamModule(),
    )

private fun platformModule(paths: AppPaths) =
    module {
        single { paths }
        single { SettingsStore(get<AppPaths>().settingsFile) }
        single { createImageLoader(get<AppPaths>().cache) }
    }

private fun youTubeModule() =
    module {
        single { YouTubeSession(get()) }
    }

private fun searchModule() =
    module {
        single<SearchSource> { YouTubeSearchSource(get()) }
        single { SearchHistory(get()) }
        single { SearchController(get(), get()) }
    }

/** Created on first use (loading libmpv takes a moment); closed when Koin stops. */
private fun playerModule() =
    module {
        single<PlayerEngine> { MpvPlayerEngine.create() } withOptions { onClose { it?.close() } }
    }

private fun streamModule() =
    module {
        single { StreamResolver(get(), get<AppPaths>().cache) }
    }
