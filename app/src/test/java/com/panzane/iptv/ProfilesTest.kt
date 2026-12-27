package com.panzane.iptv

import com.panzane.iptv.data.Profile
import com.panzane.iptv.data.profilesFromJson
import com.panzane.iptv.data.toJson
import com.panzane.iptv.ui.AVATARS
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfilesTest {
    @Test fun keptAsJson() {
        val all = listOf(Profile(0, "Moi", 3), Profile(4, "Zoé \"Z\" \\ 👧", 11))
        assertEquals(all, profilesFromJson(all.toJson()))
    }

    @Test fun avatars() {
        assertEquals(12, AVATARS.size)
        assertEquals(6, AVATARS.count { it.feminine })
        assertEquals(12, AVATARS.map { it.description }.distinct().size)
    }
}
