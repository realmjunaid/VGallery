package com.vgallery.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.map.AndroidUriMapper
import coil3.request.Options
import com.vgallery.app.data.telegram.teleDriveEntryIdOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.core.app.ApplicationProvider

/**
 * Coil turns every android.net.Uri model into a coil3.Uri before it looks for a fetcher, so the
 * TeleDrive image fetcher has to recognise the mapped type. When it was registered for the
 * Android type it was never asked, and every photo in the TeleDrive viewer stayed blank.
 */
@RunWith(AndroidJUnit4::class)
class TeleDriveImageRoutingTest {

    private fun mapped(uri: String) = AndroidUriMapper().map(
        Uri.parse(uri),
        Options(ApplicationProvider.getApplicationContext()),
    )!!

    @Test
    fun `a teldrive viewer uri survives Coil's mapper with its entry id`() {
        assertEquals("m123", teleDriveEntryIdOf(mapped("teldrive://m123")))
    }

    @Test
    fun `other uris are left to Coil's own fetchers`() {
        assertNull(teleDriveEntryIdOf(mapped("content://media/external/images/1")))
        assertNull(teleDriveEntryIdOf(mapped("file:///sdcard/a.jpg")))
        assertNull(teleDriveEntryIdOf(mapped("teldrive-thumb://m123")))
    }
}
