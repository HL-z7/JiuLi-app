package com.hlz7.jiuli.ui

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PanelConfigTest {
    @Test fun configRoundTripKeepsNestedValuesAndArrays() {
        val data = JSONObject("""{"enabled":true,"nested":{"count":42,"list":[1,2,{"value":"x"}],"nothing":null},"empty":{}}""")
        assertEquals(canonicalConfig(data), canonicalConfig(expandConfig(flattenConfig(data))))
        assertTrue(flattenConfig(data).get("nested.list") is JSONArray)
    }
    @Test fun comparisonIgnoresObjectKeyOrder() {
        assertEquals(canonicalConfig(JSONObject("""{"a":1,"b":{"x":2,"y":3}}""")),
            canonicalConfig(JSONObject("""{"b":{"y":3,"x":2},"a":1}""")))
    }
    @Test fun configRejectsPrototypeKeys() {
        assertThrows(IllegalArgumentException::class.java) { flattenConfig(JSONObject("""{"__proto__":{"bad":true}}""")) }
    }
    @Test fun incompleteArrayAndNumberEditsCannotBecomeStrings() {
        assertThrows(Exception::class.java) { parseConfigField(JSONArray("[1]"), "[") }
        assertThrows(IllegalStateException::class.java) { parseConfigField(4, "") }
        assertThrows(IllegalStateException::class.java) { parseConfigField(4, "NaN") }
        assertTrue(parseConfigField(JSONArray("[1]"), "[1,2]") is JSONArray)
        assertTrue(parseConfigField(4, "12") is Number)
    }
}
