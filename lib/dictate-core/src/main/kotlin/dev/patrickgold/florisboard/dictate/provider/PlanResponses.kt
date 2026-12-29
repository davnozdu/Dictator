package dev.patrickgold.florisboard.dictate.provider

import kotlinx.serialization.json.*

/** The ChatGPT plan endpoint speaks Responses, not Chat Completions. */
object PlanResponses {
    const val ID = "chatgpt-plan"
    const val SCOPE = "chatgpt.tokens.use.direct"
    const val RESOURCE = "https://api.openai.com/v1"
    data class Model(val slug: String, val name: String, val efforts: List<String>)

    fun catalog(body: String): List<Model> =
        Json.parseToJsonElement(body).jsonObject["models"]?.jsonArray.orEmpty().mapNotNull { item ->
            val m = item.jsonObject
            if (m["visibility"]?.jsonPrimitive?.content != "list") return@mapNotNull null
            val slug = m["slug"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val levels = (m["supported_reasoning_levels"] ?: m["supported_reasoning_efforts"]) as? JsonArray
            val efforts = levels?.mapNotNull {
                (if (it is JsonObject) it["effort"] else it)?.jsonPrimitive?.contentOrNull
            } ?: ModelCatalog.spec("openai", slug)?.reasoning?.values ?: listOf("low", "medium", "high")
            Model(slug, m["display_name"]?.jsonPrimitive?.contentOrNull ?: slug, efforts.distinct())
        }.distinctBy { it.slug }

    fun body(request: ChatRequest) = buildJsonObject {
        put("model", request.model)
        put("store", false)
        put("stream", true)
        putJsonArray("input") {
            for (message in request.messages) addJsonObject {
                put("role", if (message.role == ChatRole.SYSTEM) "developer" else message.role.wire)
                put("content", message.content)
            }
        }
        request.reasoningEffort?.takeIf { it.isNotBlank() }?.let { putJsonObject("reasoning") { put("effort", it) } }
    }.toString()

    /** Never commit a truncated edit after a broken stream. */
    fun read(lines: Sequence<String>): ChatResult {
        val text = StringBuilder()
        for (line in lines) {
            if (!line.startsWith("data:")) continue
            val data = line.removePrefix("data:").trim()
            if (data == "[DONE]") break
            val event = Json.parseToJsonElement(data).jsonObject
            when (event["type"]?.jsonPrimitive?.content) {
                "response.output_text.delta" -> text.append(event.getValue("delta").jsonPrimitive.content)
                "response.completed" -> {
                    if (text.isBlank()) throw DictateApiException(DictateApiException.Kind.UNKNOWN,
                        "ChatGPT returned no text", isEmptyAnswer = true)
                    return ChatResult(text.toString(), null)
                }
                "response.failed", "response.incomplete", "error" -> break
            }
        }
        throw DictateApiException(DictateApiException.Kind.UNKNOWN, "ChatGPT response incomplete")
    }
}
