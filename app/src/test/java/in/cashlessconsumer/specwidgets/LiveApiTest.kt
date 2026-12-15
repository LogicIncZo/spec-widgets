package `in`.cashlessconsumer.specwidgets

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * End-to-end check against a running widget-spec server: the app's own HTTP client, real JSON.
 * Skipped unless WIDGET_TEST_URL is set, e.g.
 *   WIDGET_TEST_URL=http://127.0.0.1:8787 WIDGET_TEST_TOKEN=$(cat specs/.token) ./gradlew test
 */
class LiveApiTest {

    @Test
    fun listAndFetchAgainstSpace() {
        val base = System.getenv("WIDGET_TEST_URL").orEmpty()
        assumeTrue("WIDGET_TEST_URL not set", base.isNotBlank())
        val token = System.getenv("WIDGET_TEST_TOKEN").orEmpty()

        val entries = WidgetApi.list(base, token)
        assertTrue("expected at least one widget from $base", entries.isNotEmpty())

        val slug = entries.first().slug
        val spec = WidgetSpecParser.tryParse(WidgetApi.fetchRaw(base, token, slug), slug)
        assertTrue("spec for $slug did not parse", spec != null)
        assertTrue("spec for $slug has no blocks", spec!!.blocks.isNotEmpty())
    }

    @Test
    fun wrongTokenIsRejected() {
        val base = System.getenv("WIDGET_TEST_URL").orEmpty()
        assumeTrue("WIDGET_TEST_URL not set", base.isNotBlank())
        val rejected = try {
            WidgetApi.list(base, "definitely-not-the-token")
            false
        } catch (e: Exception) {
            true
        }
        assertTrue("a wrong token must not return the widget list", rejected)
    }
}
