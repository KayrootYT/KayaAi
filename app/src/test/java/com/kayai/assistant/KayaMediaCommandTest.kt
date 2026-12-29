package com.kayai.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class KayaMediaCommandTest {
    @Test
    fun compoundYoutubeOpenAndPlayUsesDefaultSongQuery() {
        assertEquals("", PhoneControl.songQueryFromCompoundCommand("youtube kholo aur gana"))
        assertEquals("", PhoneControl.songQueryFromCompoundCommand("youtube open karo or song"))
    }

    @Test
    fun compoundYoutubeOpenAndPlayKeepsSongName() {
        assertEquals("arijit singh ka", PhoneControl.songQueryFromCompoundCommand("youtube kholo aur arijit singh ka gana"))
        assertEquals("lofi beats", PhoneControl.songQueryFromCompoundCommand("youtube open karke lofi beats play"))
    }
}
