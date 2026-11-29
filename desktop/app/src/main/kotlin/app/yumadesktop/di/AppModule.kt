/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.di

import app.yumadesktop.platform.AppPaths
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.youtube.YouTubeSession
import org.koin.core.module.Module
import org.koin.dsl.module

/** All Koin modules of the app. Later tasks add their own modules here. */
fun appModules(paths: AppPaths): List<Module> =
    listOf(
        platformModule(paths),
        youTubeModule(),
    )

private fun platformModule(paths: AppPaths) =
    module {
        single { paths }
        single { SettingsStore(get<AppPaths>().settingsFile) }
    }

private fun youTubeModule() =
    module {
        single { YouTubeSession(get()) }
    }
