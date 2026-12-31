package io.github.lizhongpin167.nightwave.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class LocalLyricsPickerTest {
    @Test fun localPickerDoesNotRestrictVendorLrcMimeTypes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val request = OpenLocalLyrics.createIntent(context, Unit)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, request.action)
        assertTrue(request.hasCategory(Intent.CATEGORY_OPENABLE))
        assertEquals("*/*", request.type)
        assertFalse(request.hasExtra(Intent.EXTRA_MIME_TYPES))
        assertTrue(request.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertFalse(request.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        val uri = Uri.parse("content://example.invalid/document/song.lrc")
        val result = Intent().setData(uri)
        assertNull(OpenLocalLyrics.parseResult(Activity.RESULT_CANCELED, result))
        assertEquals(uri, OpenLocalLyrics.parseResult(Activity.RESULT_OK, result))
    }
}
