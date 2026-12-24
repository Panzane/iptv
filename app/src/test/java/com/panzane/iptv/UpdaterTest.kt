package com.panzane.iptv

import com.panzane.iptv.data.Release
import com.panzane.iptv.data.isNewer
import com.panzane.iptv.data.parseRelease
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test
    fun `compares versions number by number`() {
        assertTrue(isNewer("0.3.1", "0.3.0"))
        assertTrue(isNewer("0.10.0", "0.9.1"))
        assertTrue(isNewer("1.0", "0.9.9"))
        assertFalse(isNewer("0.3.0", "0.3.0"))
        assertFalse(isNewer("0.3", "0.3.0"))
        assertFalse(isNewer("0.2.9", "0.3.0"))
    }

    @Test
    fun `reads the APK of a GitHub release`() {
        val json = """{"tag_name":"v0.4.0","assets":[
            {"name":"notes.txt","size":3,"browser_download_url":"https://example.com/notes.txt"},
            {"name":"app.apk","size":42,"digest":"sha256:ABCD","browser_download_url":"https://example.com/app.apk"}]}"""
        assertEquals(Release("0.4.0", "https://example.com/app.apk", 42, "abcd"), parseRelease(json))
    }

    @Test
    fun `accepts a release without checksum or without APK`() {
        val apk = """{"name":"a.apk","size":1,"digest":null,"browser_download_url":"https://example.com/a.apk"}"""
        assertNull(parseRelease("""{"tag_name":"v1.0.0","assets":[$apk]}""")!!.sha256)
        assertNull(parseRelease("""{"tag_name":"v1.0.0","assets":[]}"""))
    }
}
