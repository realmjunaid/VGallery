package com.vgallery.app

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import coil3.request.Options
import com.vgallery.app.util.thumbnail.GridImageThumb
import com.vgallery.app.util.thumbnail.GridImageThumbFetcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** A TeleDrive folder cover is a plain file, which MediaStore cannot thumbnail. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GridImageThumbTest {
    @Test
    fun aPlainImageFileGetsAThumbnail() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val file = File(context.cacheDir, "1.thumb")
        file.outputStream().use {
            Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it)
        }
        val fetcher = GridImageThumbFetcher(GridImageThumb(Uri.fromFile(file)), Options(context))
        assertNotNull(fetcher.fetch())
    }
}
