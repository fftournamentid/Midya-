package com.example

import com.example.domain.FormatUtils
import com.example.domain.UrlValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun blocklistRejectsSocialAndStreamingDomains() {
        val blocked = listOf(
            "https://youtube.com/watch?v=123",
            "https://m.youtube.com/watch?v=123",
            "https://youtu.be/abc",
            "https://rr1---sn.googlevideo.com/videoplayback",
            "https://i.ytimg.com/vi/abc/hqdefault.jpg",
            "https://www.facebook.com/video/1",
            "https://fb.watch/xyz",
            "https://video.fbcdn.net/v/file.mp4",
            "https://www.instagram.com/reel/123",
            "https://scontent.cdninstagram.com/v/file.mp4",
            "https://www.pinterest.com/pin/123",
            "https://in.pinterest.com/pin/123",
            "https://pinterest.co.uk/pin/123",
            "https://i.pinimg.com/originals/a.mp4",
            "https://www.tiktok.com/@user/video/1",
            "https://v16.tiktokcdn.com/video.mp4",
            "https://x.com/user/status/1",
            "https://mobile.twitter.com/user/status/1",
            "https://video.twimg.com/ext_tw_video/1.mp4"
        )
        blocked.forEach { url ->
            assertTrue("Expected blocked: $url", UrlValidator.isBlockedUrl(url))
        }
    }

    @Test
    fun directMediaUrlsAreAllowed() {
        val allowed = listOf(
            "https://cdn.example.org/media/sample_1080p.mp4",
            "https://files.myserver.net/audio/song_320kbps.mp3",
            "http://192.168.1.10/videos/clip.mkv"
        )
        allowed.forEach { url ->
            assertFalse("Expected allowed: $url", UrlValidator.isBlockedUrl(url))
            assertTrue("Expected supported ext: $url", UrlValidator.hasSupportedMediaExtension(url))
        }
    }

    @Test
    fun extractFirstUrlFromSharedText() {
        val shared = "Check this clip: https://files.example.org/demo.mp4?token=1 (1080p)"
        assertEquals("https://files.example.org/demo.mp4?token=1", UrlValidator.extractFirstUrl(shared))
    }

    @Test
    fun formatBytesSupportsTenGigabytesAndLarger() {
        val tenGb = 10L * 1024L * 1024L * 1024L
        assertEquals("10.00 GB", FormatUtils.formatBytes(tenGb))
    }
}
