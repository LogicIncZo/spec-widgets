package `in`.cashlessconsumer.specwidgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetSpecTest {

    @Test
    fun parsesEveryBlockType() {
        val spec = WidgetSpecParser.parse(
            """
            {"slug":"upi-daily","version":4,"title":"UPI · daily",
             "tap_url":"https://cashlessconsumer.zo.space/payments-hub",
             "updated_at":"2026-12-15T09:12:00+05:30",
             "blocks":[
               {"type":"big","value":"21.3B","label":"txns · Nov"},
               {"type":"line","text":"value in ₹ lakh crore","bold":true},
               {"type":"progress","label":"MDR","value":42,"text":"42%"},
               {"type":"rows","rows":[{"k":"reset","v":"3d 22h"},{"k":"credits","v":"2k/10k"}]},
               {"type":"divider"},
               {"type":"note","text":"source: NPCI"}
             ]}
            """.trimIndent(),
        )
        assertEquals("upi-daily", spec.slug)
        assertEquals(4, spec.version)
        assertEquals("UPI · daily", spec.title)
        assertEquals("https://cashlessconsumer.zo.space/payments-hub", spec.tapUrl)
        assertEquals(7, spec.blocks.size)
        assertTrue(spec.blocks[0] is Block.Big)
        assertTrue((spec.blocks[1] as Block.Line).bold)
        assertEquals(42, (spec.blocks[2] as Block.Progress).pct)
        assertEquals("reset", (spec.blocks[3] as Block.Row).key)
        assertEquals("credits", (spec.blocks[4] as Block.Row).key)
        assertTrue(spec.blocks[5] is Block.Divider)
        assertTrue(spec.blocks[6] is Block.Note)
    }

    @Test
    fun unknownBlockTypesAreSkippedNotFatal() {
        val spec = WidgetSpecParser.parse(
            """{"slug":"w","blocks":[{"type":"sparkline","data":[1,2]},{"type":"big","value":"7"}]}""",
        )
        assertEquals(1, spec.blocks.size)
        assertTrue(spec.blocks[0] is Block.Big)
    }

    @Test
    fun progressIsClampedAndValueOptional() {
        val over = WidgetSpecParser.parse("""{"slug":"w","blocks":[{"type":"progress","label":"x","value":180}]}""")
        val under = WidgetSpecParser.parse("""{"slug":"w","blocks":[{"type":"progress","label":"y","value":-12}]}""")
        val none = WidgetSpecParser.parse("""{"slug":"w","blocks":[{"type":"progress","label":"z"}]}""")
        assertEquals(100, (over.blocks[0] as Block.Progress).pct)
        assertEquals(0, (under.blocks[0] as Block.Progress).pct)
        assertEquals(0, (none.blocks[0] as Block.Progress).pct)
        assertNull((none.blocks[0] as Block.Progress).tone)
    }

    @Test
    fun explicitToneSurvivesAndDefaultIsDropped() {
        val spec = WidgetSpecParser.parse(
            """{"slug":"w","blocks":[
                 {"type":"progress","label":"a","value":10,"tone":"bad"},
                 {"type":"progress","label":"b","value":10,"tone":"nonsense"}]}""",
        )
        assertEquals(Tone.BAD, (spec.blocks[0] as Block.Progress).tone)
        assertNull((spec.blocks[1] as Block.Progress).tone)
    }

    @Test
    fun invalidSlugFallsBackButTitleStillShows() {
        val spec = WidgetSpecParser.parse("""{"slug":"Bad Slug!","title":"Hello"}""", fallbackSlug = "picked")
        assertEquals("picked", spec.slug)
        assertEquals("Hello", spec.title)
    }

    @Test
    fun titleFallsBackToSlugAndCapsLongStrings() {
        assertEquals("w", WidgetSpecParser.parse("""{"slug":"w"}""").title)
        val long = "x".repeat(200)
        val spec = WidgetSpecParser.parse("""{"slug":"w","blocks":[{"type":"line","text":"$long"}]}""")
        val text = (spec.blocks[0] as Block.Line).text
        assertTrue(text.length <= 180)
        assertTrue(text.endsWith("…"))
    }

    @Test
    fun whitespaceIsCollapsed() {
        val spec = WidgetSpecParser.parse("""{"slug":"w","blocks":[{"type":"line","text":"a\n\n  b\tc"}]}""")
        assertEquals("a b c", (spec.blocks[0] as Block.Line).text)
    }

    @Test
    fun tapUrlMustBeHttp() {
        assertNull(WidgetSpecParser.parse("""{"slug":"w","tap_url":"javascript:alert(1)"}""").tapUrl)
        assertEquals("http://x", WidgetSpecParser.parse("""{"slug":"w","tap_url":"http://x"}""").tapUrl)
    }

    @Test
    fun blockCountIsBounded() {
        val rows = (1..60).joinToString(",") { """{"k":"k$it","v":"v$it"}""" }
        val spec = WidgetSpecParser.parse("""{"slug":"w","blocks":[{"type":"rows","rows":[$rows]}]}""")
        assertEquals(WidgetSpecParser.MAX_BLOCKS, spec.blocks.size)
    }

    @Test
    fun emptySpecRendersNothingAndDoesNotThrow() {
        assertEquals(0, WidgetSpecParser.parse("""{"slug":"w"}""").blocks.size)
        assertEquals(0, WidgetSpecParser.parse("""{"slug":"w","blocks":[]}""").blocks.size)
    }

    @Test
    fun brokenJsonIsRejectedByTryParse() {
        assertNull(WidgetSpecParser.tryParse("not json"))
        assertNull(WidgetSpecParser.tryParse(""))
        assertEquals("w", WidgetSpecParser.tryParse("""{"slug":"w"}""")?.slug)
    }
}
