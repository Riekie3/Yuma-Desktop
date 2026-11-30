/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoginCookiesTest {
    @Test
    fun mergesLikeAndroid() {
        val merged =
            mergeYouTubeCookies(
                listOf(
                    "SAPISID=a; YSC=one",
                    null,
                    " YSC=two ;PREF=x; broken; =nothing",
                ),
            )
        // A later value replaces an earlier one, in the first one's place.
        assertEquals("SAPISID=a; YSC=two; PREF=x", merged)
        assertNull(mergeYouTubeCookies(listOf(null, "", " ; ")))
    }

    @Test
    fun readsThePagesOwnYouTubeAddressFirst() {
        assertEquals(
            listOf("https://music.youtube.com", "https://www.youtube.com", "https://youtube.com"),
            youTubeCookieUrls("https://music.youtube.com/watch?v=x"),
        )
        assertEquals(
            listOf("https://m.youtube.com") + YOUTUBE_COOKIE_URLS,
            youTubeCookieUrls("https://m.youtube.com/"),
        )
        assertEquals(YOUTUBE_COOKIE_URLS, youTubeCookieUrls("https://accounts.google.com/signin"))
        assertEquals(YOUTUBE_COOKIE_URLS, youTubeCookieUrls("https://notyoutube.com/"))
        assertEquals(YOUTUBE_COOKIE_URLS, youTubeCookieUrls(null))
    }

    @Test
    fun cleansPastedCookies() {
        assertEquals("SAPISID=a; SID=b", cleanPastedCookie("Cookie: SAPISID=a; SID=b"))
        assertEquals("SAPISID=a; SID=b", cleanPastedCookie("  \"SAPISID=a;\r\n SID=b\"  "))
        assertEquals("__Secure-3PAPISID=c", cleanPastedCookie("__Secure-3PAPISID=c"))
        // No sign-in cookie in it.
        assertNull(cleanPastedCookie("SID=b; YSC=x"))
        assertNull(cleanPastedCookie("hello"))
        assertNull(cleanPastedCookie(""))
    }

    @Test
    fun readsPageSettingsFromTheHtml() {
        val html =
            """<script>ytcfg.set({"VISITOR_DATA":"Cgtfake%3D%3D","DATASYNC_ID":"fake-channel||fake-user",""" +
                """"OTHER":1});</script><script>var x = {'DATASYNC_ID': 'second'}</script>"""
        assertEquals("Cgtfake%3D%3D", pageSetting(html, "VISITOR_DATA"))
        assertEquals("fake-channel||fake-user", pageSetting(html, "DATASYNC_ID"))
        assertNull(pageSetting(html, "PO_TOKEN"))
        // Signed out, the page has an empty id.
        assertNull(pageSetting(""""DATASYNC_ID":"||"""", "DATASYNC_ID"))
        assertNull(pageSetting(""""DATASYNC_ID":"""", "DATASYNC_ID"))
    }

    @Test
    fun logsCookieNamesOnly() {
        assertEquals("SAPISID, SID, YSC", cookieNames("YSC=x; SAPISID=secret-a; SID=secret-b"))
    }
}
