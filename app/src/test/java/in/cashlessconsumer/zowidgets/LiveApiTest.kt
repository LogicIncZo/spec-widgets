package `in`.cashlessconsumer.zowidgets

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * End-to-end check against a running Zo space: the app's own HTTP client, real JSON.
 * Skipped unless ZO_WIDGET_TEST_URL is set, e.g.
 *   ZO_WIDGET_TEST_URL=http://localhost:3099 ZO_WIDGET_TEST_TOKEN=$(cat specs/.token) ./gradlew test
 */
class LiveApiTest {

    @Test
    fun listAndFetchAgainstSpace() {
        val base = System.getenv("ZO_WIDGET_TEST_URL").orEmpty()
        assumeTrue("ZO_WIDGET_TEST_URL not set", base.isNotBlank())
        val token = System.getenv("ZO_WIDGET_TEST_TOKEN").orEmpty()

        val entries = WidgetApi.list(base, token)
        assertTrue("expected at least one widget from $base", entries.isNotEmpty())

        val slug = entries.first().slug
        val spec = WidgetSpecParser.tryParse(WidgetApi.fetchRaw(base, token, slug), slug)
        assertTrue("spec for $slug did not parse", spec != null)
        assertTrue("spec for $slug has no blocks", spec!!.blocks.isNotEmpty())
    }

    @Test
    fun wrongTokenIsRejected() {
        val base = System.getenv("ZO_WIDGET_TEST_URL").orEmpty()
        assumeTrue("ZO_WIDGET_TEST_URL not set", base.isNotBlank())
        val rejected = try {
            WidgetApi.list(base, "definitely-not-the-token")
            false
        } catch (e: Exception) {
            true
        }
        assertTrue("a wrong token must not return the widget list", rejected)
    }
}
