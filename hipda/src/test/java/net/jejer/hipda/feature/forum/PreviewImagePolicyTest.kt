package net.jejer.hipda.feature.forum

import net.jejer.hipda.data.threaddetail.ThreadPreviewDigest
import net.jejer.hipda.data.threaddetail.extractDigestThumbImages
import net.jejer.hipda.parser.threaddetail.ContentBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PreviewImagePolicyTest {
    private val images = extractDigestThumbImages(
        listOf(
            ContentBlock.Image("https://example.com/1.jpg", null, 0L),
            ContentBlock.Image("https://example.com/2.jpg", "https://example.com/2-small.jpg", 0L),
            ContentBlock.Image("", "https://example.com/3-small.jpg", 0L),
            ContentBlock.Image("https://example.com/4.jpg", "https://example.com/4-small.jpg", 0L),
        ),
        maxCount = Int.MAX_VALUE,
    )

    @Test
    fun thumbnailModeSkipsOriginalsAndDisablesFallbackWithoutChangingGallery() {
        val previews = autoPreviewImages(images, allowFull = false)
        assertEquals(images.drop(1).map { it.thumbUrl }, previews.map { it.thumbUrl })
        previews.forEach { assertNull(it.fallbackUrl) }
        assertEquals("https://example.com/2.jpg", previews.first().viewerUrl)
        assertEquals(4, images.size)
        assertEquals(images[1].viewerUrl, images[1].fallbackUrl)
    }

    @Test
    fun warmOnlyTheFirstRealThumbnailNearCenterWhenNoPreviewIsShown() {
        val digest = ThreadPreviewDigest("1", "", images)
        assertEquals(images[1].thumbUrl, warmThumbnail(2, digest, expanded = false, metered = false))
        assertNull(warmThumbnail(3, digest, expanded = false, metered = false))
        assertNull(warmThumbnail(0, digest, expanded = true, metered = false))
        assertNull(warmThumbnail(0, digest, expanded = false, metered = true))
        assertNull(warmThumbnail(0, digest.copy(thumbImages = images.take(1)), false, false))
    }

    @Test
    fun highQualityModeKeepsOriginalsAndLimitsAutomaticPreviews() {
        assertEquals(images.take(3), autoPreviewImages(images, allowFull = true))
        assertEquals(0, autoPreviewImages(images.take(1), allowFull = false).size)
    }
}
