package dev.patrickgold.florisboard.dictate.provider

import kotlin.test.*
import kotlinx.serialization.json.*

class PlanResponsesTest {
    @Test fun subscriptionIsOnlyForText() {
        val preset = assertNotNull(ProviderRegistry.byId(PlanResponses.ID))
        assertTrue(preset.capabilities.chat)
        assertFalse(preset.capabilities.transcription)
        assertFalse(preset.supportsRealtime)
        assertNull(preset.apiKeyUrl)
        assertFalse(preset in ProviderRegistry.presets)
    }

    @Test fun choicesFollowTheAccount() {
        val catalog = PlanResponses.catalog("""{"models":[
          {"visibility":"hide","slug":"not-listed"},
          {"visibility":"list","slug":"b","display_name":"Model B","supported_reasoning_levels":[{"effort":"low"},{"effort":"high"}]},
          {"visibility":"list","slug":"a","supported_reasoning_levels":[]}
        ]}""")
        assertEquals(listOf("b","a"), catalog.map { it.slug })
        assertEquals("Model B", catalog.first().name)
        assertEquals(listOf("low","high"), catalog.first().efforts)
        assertTrue(catalog.last().efforts.isEmpty())
    }

    @Test fun requestUsesResponsesAndSelectedEffort() {
        val request = ChatRequest.ofUser("chosen", "Правка", "medium")
        val body = Json.parseToJsonElement(PlanResponses.body(request)).jsonObject
        assertEquals("chosen", body.getValue("model").jsonPrimitive.content)
        assertEquals("medium", body.getValue("reasoning").jsonObject.getValue("effort").jsonPrimitive.content)
        assertTrue(body.getValue("stream").jsonPrimitive.boolean)
        assertFalse(body.getValue("store").jsonPrimitive.boolean)
        assertEquals("Правка", body.getValue("input").jsonArray.single().jsonObject.getValue("content").jsonPrimitive.content)
        assertFalse("reasoning" in Json.parseToJsonElement(PlanResponses.body(request.copy(reasoningEffort=null))).jsonObject)
    }

    @Test fun incompleteResponsesNeverReplaceDictation() {
        val stream = sequenceOf("""data: {"type":"response.output_text.delta","delta":"один"}""",
            """data: {"type":"response.output_text.delta","delta":" два"}""")
        assertFailsWith<DictateApiException> { PlanResponses.read(stream) }
        assertFailsWith<DictateApiException> { PlanResponses.read(stream + """data: {"type":"response.failed"}""") }
        assertEquals("один два", PlanResponses.read(stream + """data: {"type":"response.completed"}""").text)
    }
}
