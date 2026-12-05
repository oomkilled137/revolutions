package dev.revolutions.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

/** The cases the web app's port is checked against too (web/src/lib/tricks.test.ts). */
class TrickFixturesTest {
    private val fixtures = Json.parseToJsonElement(
        javaClass.getResource("/trick-fixtures.json")!!.readText(),
    ).jsonObject

    private fun cases(name: String) = fixtures[name]!!.jsonArray.map { it.jsonArray }

    @Test fun normalize() = cases("normalize").forEach { (input, want) ->
        assertEquals(want.jsonPrimitive.content, TrickNamer.normalize(input.jsonPrimitive.content), input.toString())
    }

    @Test fun styleOf() = cases("styleOf").forEach { (input, want) ->
        assertEquals(want.jsonPrimitive.content, TrickNamer.styleOf(input.jsonPrimitive.content), input.toString())
    }

    @Test fun displayName() = cases("displayName").forEach { (input, want) ->
        assertEquals(want.jsonPrimitive.content, TrickGrouping.displayName((input as JsonArray).map { it.jsonPrimitive.content }), input.toString())
    }
}
