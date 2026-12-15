package `in`.cashlessconsumer.specwidgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftsTest {

    @Test
    fun slugifyMakesValidSlugs() {
        assertEquals("glm-quota", Drafts.slugify("GLM Quota!"))
        assertEquals("widget", Drafts.slugify("   "))
        assertTrue(Drafts.slugify("hello-world-").endsWith("d"))
        assertTrue(Drafts.validSlug(Drafts.slugify("A".repeat(80))))
    }

    @Test
    fun jsonRoundTripPreservesBlocksAndRows() {
        val json = Drafts.toJson(
            Draft(
                slug = "glm-quota",
                title = "GLM · plan",
                tapUrl = "https://example.com/usage",
                blocks = mutableListOf(
                    DraftBlock(type = "big", value = "72%", label = "used"),
                    DraftBlock(type = "line", text = "resets in 4h", tone = Tone.MUTED, bold = true),
                    DraftBlock(type = "progress", label = "weekly", pct = "72", text = "72%", tone = Tone.WARN),
                    DraftBlock(type = "rows", rowsText = "daily = 12% | good\nweekly = 40%"),
                    DraftBlock(type = "divider"),
                    DraftBlock(type = "note", text = "source: cli", tone = Tone.MUTED),
                ),
            ),
        )
        val parsed = Drafts.parse(json, "fallback")
        assertNotNull(parsed)
        parsed!!
        assertEquals("glm-quota", parsed.slug)
        assertEquals("GLM · plan", parsed.title)
        assertEquals("https://example.com/usage", parsed.tapUrl)
        assertEquals(6, parsed.blocks.size)
        assertEquals("72%", parsed.blocks[0].value)
        assertTrue(parsed.blocks[1].bold)
        assertEquals(Tone.WARN, parsed.blocks[2].tone)
        assertEquals("daily = 12% | good\nweekly = 40%", parsed.blocks[3].rowsText)
        assertEquals("divider", parsed.blocks[4].type)
        assertEquals("source: cli", parsed.blocks[5].text)

        val spec = WidgetSpecParser.parse(Drafts.toJson(parsed), "glm-quota")
        assertEquals("glm-quota", spec.slug)
        assertEquals(7, spec.blocks.size) // rows expands to two rows
        assertEquals(Tone.GOOD, (spec.blocks[3] as Block.Row).tone)
    }

    @Test
    fun rejectsEmptyAndOversizedInputs() {
        val cases = listOf(
            Draft(slug = "bad slug", blocks = mutableListOf(DraftBlock(type = "divider"))),
            Draft(slug = "x", blocks = mutableListOf(DraftBlock(type = "big", value = ""))),
            Draft(slug = "x", blocks = mutableListOf(DraftBlock(type = "rows", rowsText = "no equals sign"))),
            Draft(slug = "x", blocks = mutableListOf()),
        )
        for (c in cases) {
            val rejected = try {
                Drafts.toJson(c)
                false
            } catch (e: IllegalArgumentException) {
                true
            }
            assertTrue("expected rejection for $c", rejected)
        }
    }

    @Test
    fun capsMatchParser() {
        val json = Drafts.toJson(
            Draft(
                slug = "caps",
                title = "x".repeat(100),
                blocks = mutableListOf(
                    DraftBlock(type = "big", value = "y".repeat(100)),
                    DraftBlock(type = "progress", label = "p", pct = "180"),
                ),
            ),
        )
        val spec = WidgetSpecParser.parse(json, "caps")
        assertTrue(spec.title.length <= 60)
        assertTrue((spec.blocks[0] as Block.Big).value.length <= 24)
        assertEquals(100, (spec.blocks[1] as Block.Progress).pct)
    }

    @Test
    fun parseRejectsGarbageAndAcceptsPartial() {
        assertNull(Drafts.parse("not json"))
        val partial = Drafts.parse("""{"title":"Hi","blocks":[{"type":"sparkline"},{"type":"big","value":"7"}]}""", "w")
        assertNotNull(partial)
        assertEquals("Hi", partial!!.title)
        assertEquals(1, partial.blocks.size)
    }
}
