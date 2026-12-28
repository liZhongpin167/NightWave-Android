package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.data.MusicFiles
import org.junit.Assert.*
import org.junit.Test

class MusicFilesTest {
    @Test fun recordingsAreNotSongs() {
        listOf("Recordings/Call/1.mp3","Music/录音/1.wav","Sounds/Voice Recorder/1.aac",
            "Music/通话录音.amr","Tencent/MicroMsg/voice2/audio.mp3","CallRecord/01.m4a",
            "Alarms/morning.mp3","SoundRecorder/001.wav").forEach { assertTrue(it,MusicFiles.excluded(it)) }
        listOf("Music/NightWave/Artist/Intro.wav","Music/Voice of the Sea.flac","Music/Records/Midnight.m4a")
            .forEach { assertFalse(it,MusicFiles.excluded(it)) }
    }
    @Test fun folderAndTagNames() {
        assertEquals("Music/NightWave",MusicFiles.folder)
        assertEquals("未知",MusicFiles.safe(".."))
        assertEquals("AC_DC",MusicFiles.safe("AC/DC"))
        assertTrue(MusicFiles.safe("a".repeat(90)).length<=48)
    }
}
