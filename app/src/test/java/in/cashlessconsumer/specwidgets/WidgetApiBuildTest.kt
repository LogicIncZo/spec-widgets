package `in`.cashlessconsumer.specwidgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetApiBuildTest {

    @Test
    fun parsesBuildResponse() {
        val raw = """{"ok":true,"slug":"gym-tracker","version":1,"model":"kilo/deepseek/deepseek-v4.1-flash-1214","spec":{"slug":"gym-tracker","title":"Gym","blocks":[{"type":"big","value":"2 / 4","label":"workouts"}]}}"""
        val built = WidgetApi.parseBuild(raw)
        assertEquals("gym-tracker", built?.slug)
        assertEquals("kilo/deepseek/deepseek-v4.1-flash-1214", built?.model)
        assertEquals("Gym", Drafts.parse(built!!.specJson, "x")?.title)
    }

    @Test
    fun rejectsResponseWithoutSpec() {
        assertNull(WidgetApi.parseBuild("""{"ok":false,"error":"model failed"}"""))
        assertNull(WidgetApi.parseBuild("not json"))
    }
}
