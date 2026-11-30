/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.account

import app.yumadesktop.platform.Dpapi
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
        assertNull(store.load())

        store.save(account)
        val file = File(folder, AccountStore.FILE_NAME)
        val raw = String(file.readBytes(), Charsets.ISO_8859_1)
        // Neither the cookie nor the name is readable in the file.
        listOf("fake-sapisid-value", "fake-sid-value", "Test Listener", "listener@example.com").forEach {
            assertFalse("'$it' is in the file", raw.contains(it))
        }
        assertEquals(account, AccountStore(folder).load())

        store.delete()
        assertFalse(file.exists())
        assertNull(store.load())
    }

    @Test
    fun unreadableFileIsSetAsideAndCountsAsSignedOut() {
        val folder = temp.newFolder("accounts")
        val file = File(folder, AccountStore.FILE_NAME)
        file.writeText("YUMA-ACCOUNT-1\nnot encrypted data")
        val store = AccountStore(folder)
        assertNull(store.load())
        assertFalse(file.exists())
        assertTrue(File(folder, "${AccountStore.FILE_NAME}.unreadable").exists())

        file.writeText("something else entirely")
        assertNull(store.load())
    }

    @Test
    fun textNeverShowsTheCookie() {
        assertFalse(account.toString().contains("fake-sapisid-value"))
        assertFalse(CapturedSignIn(account.cookie, null, null).toString().contains("fake-sapisid-value"))
    }
}
