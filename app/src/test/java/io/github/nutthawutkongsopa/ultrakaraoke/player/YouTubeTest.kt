package io.github.nutthawutkongsopa.ultrakaraoke.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeTest {
    @Test
    fun picksOneQuality() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:URI="https://a/low",TYPE=AUDIO,GROUP-ID="233",NAME="Default",DEFAULT=YES
            #EXT-X-MEDIA:URI="https://a/dub",TYPE=AUDIO,GROUP-ID="234",NAME="English",DEFAULT=NO
            #EXT-X-MEDIA:URI="https://a/high",TYPE=AUDIO,GROUP-ID="234",NAME="Thai",DEFAULT=YES
            #EXT-X-STREAM-INF:BANDWIDTH=100,CODECS="avc1.4D4015,mp4a.40.5",RESOLUTION=426x240,AUDIO="233"
            https://v/240
            #EXT-X-STREAM-INF:BANDWIDTH=900,CODECS="avc1.4D401F,mp4a.40.2",RESOLUTION=1920x1080,AUDIO="234"
            https://v/1080
            #EXT-X-STREAM-INF:BANDWIDTH=9000,CODECS="avc1.4D401F,mp4a.40.2",RESOLUTION=3840x2160,AUDIO="234"
            https://v/2160
            #EXT-X-STREAM-INF:BANDWIDTH=950,CODECS="vp09.00.31.08,mp4a.40.2",RESOLUTION=1920x1080,AUDIO="234"
            https://v/vp9
        """.trimIndent()
        val got = YouTube.pick(master)!!
        assertEquals(listOf("https://v/1080", "https://a/high"), listOf(got.getString("video"), got.getString("audio")))
        assertNull(YouTube.pick("#EXTM3U"))
    }
}
