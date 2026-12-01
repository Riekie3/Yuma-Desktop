/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.youtube

import app.yumadesktop.account.AccountStore
import app.yumadesktop.account.SignInMethod
import app.yumadesktop.settings.ContentCountryKey
import app.yumadesktop.settings.ContentLanguageKey
import app.yumadesktop.settings.SYSTEM_DEFAULT
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.VisitorDataKey
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AccountInfo
import moe.rukamori.archivetune.innertube.models.YouTubeLocale
import moe.rukamori.archivetune.innertube.network.PlaybackAuthState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Locale

class YouTubeSessionTest {
    @get:Rule
    val temp = TemporaryFolder()

    @After
    fun signedOutAgain() {
        YouTube.authState = PlaybackAuthState()
    }

    /** Answers like YouTube would for a signed-in cookie. Made-up values only. */
    private class FakeAccountApi(
        var info: Result<AccountInfo> =
            Result.success(AccountInfo("Test Listener", "listener@example.com", "@listener", "https://example.com/a.jpg")),
        var channel: String = "fake-channel||fake-user",
    ) : AccountApi {
        var cookieSeen: String? = null

        override suspend fun dataSyncId(): Result<String> {
            cookieSeen = YouTube.authState.cookie
            return Result.success(channel)
        }

        override suspend fun accountInfo() = info
    }

    private val cookie = "SAPISID=fake-sapisid; SID=fake-sid"

    @Test
    fun localeFollowsWindowsWhenSupported() {
        assertEquals(YouTubeLocale("MY", "ms"), contentLocale(Locale.forLanguageTag("ms-MY"), null, null))
        assertEquals(YouTubeLocale("GB", "en"), contentLocale(Locale.forLanguageTag("en-GB"), SYSTEM_DEFAULT, null))
        assertEquals(YouTubeLocale("US", "en"), contentLocale(Locale.forLanguageTag("xx-ZZ"), null, null))
        // Same order as Android: the plain language wins over the full tag when both are listed.
        assertEquals(YouTubeLocale("TW", "zh"), contentLocale(Locale.forLanguageTag("zh-Hant-TW"), null, null))
    }

    @Test
    fun savedSettingsWin() {
        assertEquals(YouTubeLocale("JP", "ja"), contentLocale(Locale.US, "JP", "ja"))
    }

    @Test
    fun appliesSettingsAndFetchesVisitorDataOnce() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
            var fetches = 0
            val session = YouTubeSession(settings, Locale.US) { Result.success("visitor-${++fetches}") }

            session.prepare()
            session.prepare()

            assertEquals(1, fetches)
            assertEquals("visitor-1", YouTube.visitorData)
            assertEquals("visitor-1", settings.get(VisitorDataKey))
            assertEquals(YouTubeLocale("US", "en"), YouTube.locale)

            // A changed setting applies on the next request.
            settings.set(ContentCountryKey, "MY")
            settings.set(ContentLanguageKey, "ms")
            session.prepare()
            assertEquals(YouTubeLocale("MY", "ms"), YouTube.locale)
            settings.close()
        }

    @Test
    fun worksOfflineAndRetriesLater() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "offline.preferences_pb"))
            var online = false
            val session =
                YouTubeSession(settings, Locale.US) {
                    if (online) Result.success("visitor-late") else Result.failure(IOException("offline"))
                }

            session.prepare()
            assertNull(YouTube.visitorData)
            assertNull(settings.get(VisitorDataKey))

            online = true
            session.prepare()
            assertEquals("visitor-late", YouTube.visitorData)
            settings.close()
        }

    @Test
    fun signsInSavesAndComesBackAfterRestart() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "in.preferences_pb"))
            settings.set(VisitorDataKey, "anonymous-visitor")
            val folder = File(temp.root, "accounts")
            val api = FakeAccountApi()
            val session = YouTubeSession(settings, Locale.US, AccountStore(folder), api) { error("no fetch") }
            session.prepare()
            assertEquals(AccountState.SignedOut, session.accountState.value)

            val profile = session.signIn(" $cookie ", SignInMethod.BROWSER, visitorData = "page-visitor")
            assertEquals("Test Listener", profile.name)
            assertEquals(cookie, api.cookieSeen) // YouTube was asked with the new cookie
            assertEquals(cookie, YouTube.authState.cookie)
            assertEquals("page-visitor", YouTube.authState.visitorData)
            assertTrue(YouTube.authState.hasPlaybackLoginContext)
            assertTrue(File(folder, AccountStore.FILE_NAME).isFile)
            val id = session.savedAccounts.value.single().id
            assertEquals(AccountState.SignedIn(id, profile), session.accountState.value)

            // "Restart": a new session reads the saved account, with no visitor lookup.
            YouTube.authState = PlaybackAuthState()
            val restarted = YouTubeSession(settings, Locale.US, AccountStore(folder), api) { error("no fetch") }
            assertEquals(AccountState.Unknown, restarted.accountState.value)
            restarted.prepare()
            assertEquals(AccountState.SignedIn(id, profile), restarted.accountState.value)
            assertEquals(cookie, YouTube.authState.cookie)
            assertEquals("page-visitor", YouTube.authState.visitorData)
            assertTrue(YouTube.authState.hasPlaybackLoginContext)

            restarted.signOut()
            assertEquals(AccountState.SignedOut, restarted.accountState.value)
            assertFalse(File(folder, AccountStore.FILE_NAME).exists())
            assertNull(YouTube.authState.cookie)
            assertNull(YouTube.authState.dataSyncId)
            assertEquals("anonymous-visitor", YouTube.authState.visitorData)
            settings.close()
        }

    @Test
    fun keepsSeveralAccountsAndSwitchesBetweenThem() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "two.preferences_pb"))
            settings.set(VisitorDataKey, "anonymous-visitor")
            val folder = File(temp.root, "accounts")
            val api = FakeAccountApi(channel = "fake-first")
            val session = YouTubeSession(settings, Locale.US, AccountStore(folder), api) { error("no fetch") }
            session.prepare()

            session.signIn("SAPISID=first; SID=1", SignInMethod.BROWSER, visitorData = "visitor-first")
            val first = session.savedAccounts.value.single().id
            api.channel = "fake-second"
            api.info = Result.success(AccountInfo("Second Listener", null, null, null))
            session.signIn("SAPISID=second; SID=2", SignInMethod.PASTED_COOKIE, visitorData = "visitor-second")

            val saved = session.savedAccounts.value
            assertEquals(listOf("Test Listener", "Second Listener"), saved.map { it.profile.name })
            assertEquals(listOf(false, true), saved.map { it.isActive })
            val second = saved.last().id

            session.switchTo(first)
            assertEquals(first, (session.accountState.value as AccountState.SignedIn).id)
            assertEquals("SAPISID=first; SID=1", YouTube.authState.cookie)
            assertEquals("fake-first", YouTube.authState.dataSyncId)
            assertEquals("visitor-first", YouTube.authState.visitorData)
            session.switchTo("no-such-account")
            assertEquals(first, (session.accountState.value as AccountState.SignedIn).id)

            // The choice is still there after a "restart".
            YouTube.authState = PlaybackAuthState()
            val restarted = YouTubeSession(settings, Locale.US, AccountStore(folder), api) { error("no fetch") }
            restarted.prepare()
            assertEquals("SAPISID=first; SID=1", YouTube.authState.cookie)

            // Signing out forgets the account in use only, and uses none.
            restarted.signOut()
            assertEquals(AccountState.SignedOut, restarted.accountState.value)
            assertEquals(listOf(second), restarted.savedAccounts.value.map { it.id })
            assertNull(YouTube.authState.cookie)
            assertEquals("anonymous-visitor", YouTube.authState.visitorData)
            restarted.prepare()
            assertEquals(AccountState.SignedOut, restarted.accountState.value)

            restarted.switchTo(second)
            assertEquals("SAPISID=second; SID=2", YouTube.authState.cookie)
            // Signing in to a saved account again replaces its cookie.
            restarted.signIn("SAPISID=second-new; SID=3", SignInMethod.BROWSER)
            assertEquals(1, restarted.savedAccounts.value.size)

            restarted.remove(second)
            assertEquals(AccountState.SignedOut, restarted.accountState.value)
            assertTrue(restarted.savedAccounts.value.isEmpty())
            assertNull(YouTube.authState.cookie)
            assertFalse(File(folder, AccountStore.FILE_NAME).exists())
            settings.close()
        }

    @Test
    fun failedSignInChangesNothing() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "fail.preferences_pb"))
            settings.set(VisitorDataKey, "anonymous-visitor")
            val folder = File(temp.root, "accounts")
            val api = FakeAccountApi(info = Result.failure(IOException("offline")))
            val session = YouTubeSession(settings, Locale.US, AccountStore(folder), api) { error("no fetch") }
            session.prepare()
            val before = YouTube.authState

            val offline = runCatching { session.signIn(cookie, SignInMethod.PASTED_COOKIE) }.exceptionOrNull()
            assertEquals(SignInException.Reason.NETWORK, (offline as SignInException).reason)
            api.info = Result.failure(IllegalStateException("not logged in"))
            val refused = runCatching { session.signIn(cookie, SignInMethod.PASTED_COOKIE) }.exceptionOrNull()
            assertEquals(SignInException.Reason.REFUSED, (refused as SignInException).reason)
            try {
                session.signIn("SID=only; YSC=x", SignInMethod.PASTED_COOKIE)
                fail("signed in without a sign-in cookie")
            } catch (expected: SignInException) {
                assertEquals(SignInException.Reason.NO_LOGIN_COOKIE, expected.reason)
            }

            assertEquals(before, YouTube.authState)
            assertEquals(AccountState.SignedOut, session.accountState.value)
            assertFalse(File(folder, AccountStore.FILE_NAME).exists())
            settings.close()
        }
}
