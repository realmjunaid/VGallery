package com.vgallery.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vgallery.app.data.download.GalleryAlbumCrawler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GalleryAlbumTest {

    private val post = "https://pawchive.pw/patreon/user/1/post/2"

    private fun thumb(path: String, name: String) =
        """<a class="fileThumb" href="https://n3.pawchive.pw/data/$path?f=$name" download="$name"><img src="https://img.pawchive.pw/thumbnail/data/$path"></a>"""

    @Test
    fun everyOriginalOfAPostIsFoundAndItsArchiveIsNot() {
        assertTrue(GalleryAlbumCrawler.isGalleryAlbumUrl(post))
        val html = """<a class="post__attachment-link" href="https://n4.pawchive.pw/data/2bd/68/bd68.zip?f=all.zip" download="all.zip">""" +
            thumb("2f8/c8/f8c8.jpg", "01 복사.jpg") + thumb("286/7d/867d.png", "12.png")
        assertEquals(
            listOf("01 복사.jpg", "12.png"),
            GalleryAlbumCrawler.extractPawchiveFiles(html, post).map { it.second },
        )
    }

    /** The folders are pieces of a hash, so "ad" there is not an advert. */
    @Test
    fun aFileInAFolderNamedAdIsKept() {
        val html = thumb("2f8/ad/f8ad.jpg", "1.jpg") + thumb("ad1/c8/d1c8.jpg", "2.jpg")
        assertEquals(2, GalleryAlbumCrawler.extractPawchiveFiles(html, post).size)
    }
}
