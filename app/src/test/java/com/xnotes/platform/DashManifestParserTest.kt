package com.xnotes.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DashManifestParserTest {
    @Test
    fun selectsHighestBandwidthVideoAndAudioAndExpandsTemplateTokens() {
        val mpd = """<MPD mediaPresentationDuration="PT4S">
            <Period>
              <AdaptationSet contentType="video" mimeType="video/mp4">
                <Representation id="v-low" bandwidth="100"><SegmentTemplate timescale="1" duration="2" initialization="${'$'}RepresentationID${'$'}-init.mp4" media="${'$'}RepresentationID${'$'}-${'$'}Number%03d${'$'}.m4s"/></Representation>
                <Representation id="v-high" bandwidth="500"><SegmentTemplate timescale="1" duration="2" initialization="${'$'}RepresentationID${'$'}-init.mp4" media="${'$'}RepresentationID${'$'}-${'$'}Number%03d${'$'}.m4s"/></Representation>
              </AdaptationSet>
              <AdaptationSet contentType="audio" mimeType="audio/mp4">
                <Representation id="a1" bandwidth="80"><SegmentTemplate timescale="1" duration="2" initialization="${'$'}RepresentationID${'$'}-init.mp4" media="${'$'}RepresentationID${'$'}-${'$'}Time$.m4s"/></Representation>
              </AdaptationSet>
            </Period>
          </MPD>""".trimIndent()
        val parsed = DashManifestParser.parse(mpd, "https://cdn.example/path/manifest.mpd")
        assertEquals("v-high", parsed.video.representationId)
        assertEquals("https://cdn.example/path/v-high-init.mp4", parsed.video.initialization?.url)
        assertEquals("https://cdn.example/path/v-high-001.m4s", parsed.video.segments.first().url)
        assertEquals("https://cdn.example/path/v-high-002.m4s", parsed.video.segments.last().url)
        assertEquals("https://cdn.example/path/a1-0.m4s", parsed.audio.segments.first().url)
    }

    @Test
    fun expandsTimelineAndSegmentList() {
        val mpd = """<MPD mediaPresentationDuration="PT5S"><Period>
          <AdaptationSet mimeType="video/mp4"><SegmentTemplate media="v-${'$'}Time$.m4s" initialization="v-init.mp4">
            <SegmentTimeline><S t="0" d="2" r="1"/><S t="4" d="1"/></SegmentTimeline>
          </SegmentTemplate><Representation id="v" bandwidth="9"/></AdaptationSet>
          <AdaptationSet mimeType="audio/mp4"><Representation id="a" bandwidth="8"><SegmentList>
            <Initialization sourceURL="a-init.mp4" range="0-99"/><SegmentURL media="a.m4s" mediaRange="100-199"/>
          </SegmentList></Representation></AdaptationSet>
        </Period></MPD>""".trimIndent()
        val parsed = DashManifestParser.parse(mpd, "https://cdn.example/m.mpd")
        assertEquals(3, parsed.video.segments.size)
        assertEquals("https://cdn.example/v-4.m4s", parsed.video.segments.last().url)
        assertEquals(DashByteRange(0, 99), parsed.audio.initialization?.range)
        assertEquals(DashByteRange(100, 199), parsed.audio.segments.single().range)
    }

    @Test
    fun parsesSegmentBaseIndexRangeAndInitializationRange() {
        val mpd = """<MPD mediaPresentationDuration="PT2S"><Period>
          <AdaptationSet mimeType="video/mp4"><Representation id="v" bandwidth="9"><BaseURL>video.mp4</BaseURL>
            <SegmentBase indexRange="100-139"><Initialization range="0-99"/></SegmentBase>
          </Representation></AdaptationSet>
          <AdaptationSet mimeType="audio/mp4"><Representation id="a" bandwidth="8"><SegmentList>
            <SegmentURL media="a.m4s"/>
          </SegmentList></Representation></AdaptationSet>
        </Period></MPD>""".trimIndent()
        val parsed = DashManifestParser.parse(mpd, "https://cdn.example/media/manifest.mpd")
        assertEquals("https://cdn.example/media/video.mp4", parsed.video.baseIndex?.url)
        assertEquals(DashByteRange(100, 139), parsed.video.baseIndex?.indexRange)
        assertEquals(DashByteRange(0, 99), parsed.video.initialization?.range)
    }

    @Test(expected = UnsupportedOperationException::class)
    fun rejectsProtectedContent() {
        DashManifestParser.parse("""<MPD mediaPresentationDuration="PT1S"><Period><ContentProtection schemeIdUri="urn:uuid:test"/></Period></MPD>""", "https://cdn.example/m.mpd")
    }

    @Test fun rejectsUnenumerableDurationTemplate() {
        val error = runCatching {
            DashManifestParser.parse("""<MPD><Period><AdaptationSet mimeType="video/mp4"><Representation id="v" bandwidth="1"><SegmentTemplate media="v-${'$'}Number$.m4s" duration="2"/></Representation></AdaptationSet><AdaptationSet mimeType="audio/mp4"><Representation id="a" bandwidth="1"><SegmentTemplate media="a-${'$'}Number$.m4s" duration="2"/></Representation></AdaptationSet></Period></MPD>""", "https://cdn.example/m.mpd")
        }.exceptionOrNull()
        assertTrue(error is UnsupportedOperationException)
    }
}
