package `in`.cashlessconsumer.specwidgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Inputs declared in a spec become fields on the config screen and query params on refresh. */
class WidgetInputsTest {

    @Test
    fun parsesInputSpecsAndSkipsBadKeys() {
        val spec = WidgetSpecParser.parse(
            """
            {
              "slug": "bus-stop",
              "title": "Bus stop",
              "inputs": [
                {"key": "stop", "label": "Stop", "type": "text", "hint": "e.g. Guindy", "required": true},
                {"key": "routes", "label": "Routes", "type": "list"},
                {"key": "limit", "label": "Rows", "type": "choice", "options": ["2", "3"], "default": "3"},
                {"key": "night", "label": "Night mode", "type": "toggle", "default": "true"},
                {"key": "Bad Key!", "label": "nope"},
                {"key": "weird", "type": "not-a-type"}
              ],
              "blocks": [{"type": "line", "text": "ok"}]
            }
            """.trimIndent(),
        )
        assertEquals(5, spec.inputs.size)
        val stop = spec.inputs[0]
        assertEquals("stop", stop.key)
        assertEquals("Stop", stop.label)
        assertEquals("e.g. Guindy", stop.hint)
        assertTrue(stop.required)
        val routes = spec.inputs[1]
        assertTrue(routes.isList)
        assertEquals(listOf("2", "3"), spec.inputs[2].options)
        assertEquals("3", spec.inputs[2].default)
        assertEquals("toggle", spec.inputs[3].type)
        assertEquals("text", spec.inputs[4].type)
    }

    @Test
    fun buildsRepeatedQueryParamsFromStoredInputs() {
        val json = """
            {"stop":["Guindy"],"routes":["21G","27 B"],"limit":["3"]}
        """.trimIndent()
        val q = WidgetApi.queryFromInputs(json)
        assertEquals(setOf("stop=Guindy", "routes=21G", "routes=27+B", "limit=3"), q.split("&").toSet())
    }

    @Test
    fun blankAndInvalidInputsGiveEmptyQuery() {
        assertEquals("", WidgetApi.queryFromInputs(null))
        assertEquals("", WidgetApi.queryFromInputs(""))
        assertEquals("", WidgetApi.queryFromInputs("not json"))
        assertEquals("", WidgetApi.queryFromInputs("{\"stop\":[\"  \"]}"))
    }
}
