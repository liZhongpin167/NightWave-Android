package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.data.RemoteSourceInput
import io.github.lizhongpin167.nightwave.data.Source
import io.github.lizhongpin167.nightwave.data.SourceKind
import io.github.lizhongpin167.nightwave.data.matches
import org.junit.Assert.*
import org.junit.Test

class RemoteSourceInputTest {
    @Test fun acceptsBareAddressesAndKeepsExplicitHttpTls() {
        assertEquals("http://192.168.1.10:5005/music",
            RemoteSourceInput("NAS", SourceKind.WEBDAV, "192.168.1.10:5005/music", "").connection().endpoint)
        assertEquals("https://nas.local/dav",
            RemoteSourceInput("NAS", SourceKind.WEBDAV, "https://nas.local/dav/", "").connection().endpoint)
        val ftp = RemoteSourceInput("NAS", SourceKind.FTP, "192.168.1.10:2121/music", "").connection()
        assertEquals("ftp://192.168.1.10", ftp.endpoint)
        assertEquals(2121, ftp.port)
        assertEquals("/music", ftp.root)
    }

    @Test fun acceptsSmbHostAndShareSeparatelyOrTogether() {
        val separate = RemoteSourceInput("NAS", SourceKind.SMB, "nas.local", "", root = "FLAC",
            share = "My Music").connection()
        assertEquals("smb://nas.local/My%20Music", separate.endpoint)
        assertEquals("FLAC", separate.root)
        val combined = RemoteSourceInput("NAS", SourceKind.SMB, "smb://nas.local/Music/FLAC", "").connection()
        assertEquals("smb://nas.local/Music", combined.endpoint)
        assertEquals("FLAC", combined.root)
    }

    @Test fun renamingAndChangingDirectoryKeepsTheConnectionIdentity() {
        val old = Source("nas", "旧名字", "FTP", "ftp://nas.local", "user", "/old")
        val updated = RemoteSourceInput("新名字", SourceKind.FTP, "nas.local", "user", "/new")
        assertTrue(updated.connection().matches(old, updated.kind, updated.username))
        assertFalse(updated.connection().matches(old, SourceKind.FTPS, updated.username))
        assertFalse(updated.connection().matches(old, updated.kind, "another-account"))
        val otherHost = updated.copy(address = "other.local").connection()
        assertFalse(otherHost.matches(old, updated.kind, updated.username))
    }

    @Test fun rejectsUnsupportedSchemesMissingSharesAndInvalidPorts() {
        val ftp = RemoteSourceInput("NAS", SourceKind.FTP, "nas.local", "")
        assertThrows(IllegalArgumentException::class.java) { ftp.copy(address = "https://nas.local").connection() }
        assertThrows(IllegalArgumentException::class.java) { ftp.copy(address = "nas.local:65536").connection() }
        assertThrows(IllegalArgumentException::class.java) { ftp.copy(kind = SourceKind.SMB).connection() }
    }
}
