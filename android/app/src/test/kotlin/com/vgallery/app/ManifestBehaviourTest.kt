package com.vgallery.app

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vgallery.app.ui.external.ExternalMedia
import com.vgallery.app.ui.external.externalMediaFrom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ManifestBehaviourTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun cookiesAndHistoryAreNotCopiedToCloudBackup() {
        assertEquals(0, context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }

    private fun handlersFor(uri: String, type: String): List<String> =
        context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_VIEW)
                .addCategory(Intent.CATEGORY_DEFAULT)
                .setDataAndType(Uri.parse(uri), type)
                .setPackage(context.packageName),
            PackageManager.MATCH_DEFAULT_ONLY,
        ).map { it.activityInfo.name }

    @Test
    fun photosAndVideosCanBeOpenedWithVGallery() {
        listOf("image/jpeg", "image/gif", "video/mp4").forEach { type ->
            assertTrue(
                type,
                "com.vgallery.app.ui.external.ViewMediaActivity" in
                    handlersFor("content://media/external/file/1", type),
            )
        }
    }

    @Test
    fun otherFilesAreNotOffered() {
        assertTrue(handlersFor("content://x/1", "application/pdf").isEmpty())
    }

    private fun view(uri: String) = Intent(Intent.ACTION_VIEW, Uri.parse(uri))

    @Test
    fun theRequestedMediaIsRecognised() {
        val uri = Uri.parse("content://x/1")
        assertEquals(ExternalMedia(uri, false), externalMediaFrom(view("content://x/1"), "image/png"))
        assertEquals(ExternalMedia(uri, true), externalMediaFrom(view("content://x/1"), "video/mp4"))
    }

    @Test
    fun anythingElseIsRefused() {
        assertNull(externalMediaFrom(null, "image/png"))
        assertNull(externalMediaFrom(view("content://x/1"), "text/html"))
        assertNull(externalMediaFrom(view("content://x/1"), null))
        assertNull(externalMediaFrom(view("file:///data/data/x.png"), "image/png"))
        assertNull(externalMediaFrom(Intent(Intent.ACTION_SEND), "image/png"))
    }
}
