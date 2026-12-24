package com.panzane.iptv

import com.panzane.iptv.cast.CastLog
import org.junit.Assert.assertEquals
import org.junit.Test

class CastLogTest {
    @Test
    fun credentialsAreRedacted() {
        assertEquals("http://host:8080/live/***/***/123.m3u8", CastLog.redact("http://host:8080/live/user/pass/123.m3u8"))
        assertEquals("http://host/***/***/123", CastLog.redact("http://host/user/pass/123"))
        assertEquals("http://host/***.php?***", CastLog.redact("http://u:p@host/get.php?username=user&password=pass"))
        assertEquals("<res>http://host/***/***/1.ts</res>", CastLog.redactAll("<res>http://host/user/pass/1.ts</res>"))
    }
}
