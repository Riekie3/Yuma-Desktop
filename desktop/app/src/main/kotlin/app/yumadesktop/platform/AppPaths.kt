/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.platform

import java.io.File

/**
 * Every file the app writes lives under [root], normally `%APPDATA%\YumaDesktop`.
 * `-Dyuma.dataDir=<folder>` overrides it (tests and check runs); `-Dyuma.browserDir=<folder>`
 * lets a check run use a browser that is already downloaded (task 4.2).
 */
class AppPaths(
    val root: File,
    val kcef: File = File(root, "kcef"),
) {
    val db = File(root, "db")
    val cache = File(root, "cache")
    val logs = File(root, "logs")

    /** Downloaded songs (task 9.2). Created on the first download. */
    val downloads = File(root, "downloads")

    /** The sign-in browser's own data; emptied at every start and close (task 4.1). */
    val kcefProfile = File(root, "kcef-profile")

    /** Signed-in accounts, encrypted (task 4.1). Created on the first sign-in. */
    val accounts = File(root, "accounts")
    val settingsFile = File(root, "settings.preferences_pb")

    fun createDirectories() {
        listOf(root, db, cache, logs, kcef).forEach { dir ->
            if (!dir.isDirectory && !dir.mkdirs()) error("Could not create folder: $dir")
        }
    }

    companion object {
        const val DIR_NAME = "YumaDesktop"

        fun resolve(
            override: String? = System.getProperty("yuma.dataDir"),
            appData: String? = System.getenv("APPDATA"),
            userHome: String = System.getProperty("user.home"),
            browser: String? = System.getProperty("yuma.browserDir"),
        ): AppPaths {
            val root =
                if (!override.isNullOrBlank()) {
                    File(override)
                } else {
                    val base = appData?.takeIf { it.isNotBlank() }?.let(::File) ?: File(userHome, "AppData/Roaming")
                    File(base, DIR_NAME)
                }
            return if (browser.isNullOrBlank()) AppPaths(root) else AppPaths(root, File(browser))
        }
    }
}
