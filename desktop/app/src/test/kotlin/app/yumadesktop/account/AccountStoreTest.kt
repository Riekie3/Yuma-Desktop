/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.account

import app.yumadesktop.platform.Dpapi
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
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

class AccountStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    // Made-up values only; nothing here is a real cookie.
    private val account =
        YouTubeAccount(
            cookie = "SAPISID=fake-sapisid-value; SID=fake-sid-value",
            visitorData = "fake-visitor",
            dataSyncId = "fake-channel||fake-user",
            name = "Test Listener",
            email = "listener@example.com",
            channelHandle = "@listener",
            thumbnailUrl = "https://example.com/avatar.jpg",
            method = SignInMethod.PASTED_COOKIE,
            signedInAtMs = 1_000,
        )

    @Test
    fun windowsEncryptionRoundTrip() {
        val plain = "secret text".toByteArray()
        val sealed = Dpapi.protect(plain, "extra".toByteArray())
        assertFalse(String(sealed, Charsets.ISO_8859_1).contains("secret text"))
        assertArrayEquals(plain, Dpapi.unprotect(sealed, "extra".toByteArray()))
        try {
            Dpapi.unprotect(sealed, "other".toByteArray())
            fail("opened with the wrong extra")
        } catch (expected: IOException) {
        }
    }

    @Test
    fun savesEncryptedAndReadsBack() {
        val folder = File(temp.root, "accounts")
        val store = AccountStore(folder)
        assertEquals(AccountBook(), store.load())

        val book = AccountBook().signedIn(account)
        store.save(book)
        val file = File(folder, AccountStore.FILE_NAME)
        val raw = String(file.readBytes(), Charsets.ISO_8859_1)
        // Neither the cookie nor the name is readable in the file.
        listOf("fake-sapisid-value", "fake-sid-value", "Test Listener", "listener@example.com").forEach {
            assertFalse("'$it' is in the file", raw.contains(it))
        }
        assertEquals(book, AccountStore(folder).load())

        // No accounts left: no file.
        store.save(book.without(account.id))
        assertFalse(file.exists())
        assertEquals(AccountBook(), store.load())
    }

    @Test
    fun keepsSeveralAccountsAndWhichOneIsUsed() {
        val second = account.copy(cookie = "SAPISID=fake-second", dataSyncId = "fake-second", name = "Second", ytmSync = false)
        val both = AccountBook().signedIn(account).signedIn(second)
        assertEquals(listOf(account, second), both.accounts)
        assertEquals(second, both.active)
        assertTrue(account.id != second.id)

        // Signing in again replaces the account where it is.
        val again = both.signedIn(account.copy(name = "Renamed"))
        assertEquals(listOf("Renamed", "Second"), again.accounts.map { it.name })
        assertEquals("Renamed", again.active?.name)

        val signedOut = both.without(second.id)
        assertEquals(listOf(account), signedOut.accounts)
        assertNull(signedOut.active)
        // Removing another account keeps the one in use.
        assertEquals(second, both.without(account.id).active)

        val store = AccountStore(File(temp.root, "several"))
        store.save(both)
        assertEquals(both, store.load())
        assertFalse(both.toString().contains("fake-sapisid-value"))
    }

    @Test
    fun readsTheOneAccountFileOfTask41() {
        val folder = temp.newFolder("old")
        val sealed = DpapiBox.seal(Json.encodeToString(YouTubeAccount.serializer(), account).toByteArray())
        File(folder, AccountStore.FILE_NAME).writeBytes("YUMA-ACCOUNT-1\n".toByteArray() + sealed)

        val store = AccountStore(folder)
        val book = store.load()
        assertEquals(listOf(account), book.accounts)
        assertEquals(account, book.active)
        // The next save writes the new format, which reads the same.
        store.save(book)
        assertEquals(book, store.load())
    }

    @Test
    fun unreadableFileIsSetAsideAndCountsAsSignedOut() {
        val folder = temp.newFolder("accounts")
        val file = File(folder, AccountStore.FILE_NAME)
        file.writeText("YUMA-ACCOUNT-1\nnot encrypted data")
        val store = AccountStore(folder)
        assertEquals(AccountBook(), store.load())
        assertFalse(file.exists())
        assertTrue(File(folder, "${AccountStore.FILE_NAME}.unreadable").exists())

        file.writeText("something else entirely")
        assertEquals(AccountBook(), store.load())
    }

    @Test
    fun textNeverShowsTheCookie() {
        assertFalse(account.toString().contains("fake-sapisid-value"))
        assertFalse(CapturedSignIn(account.cookie, null, null).toString().contains("fake-sapisid-value"))
    }
}
