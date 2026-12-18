package app.caboose.net

import app.caboose.agent.Catalog
import app.caboose.agent.ModelCheck
import app.caboose.agent.SavedList
import app.caboose.agent.ToolProtocol
import app.caboose.data.ModelServer
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

/**
 * Sends a few small fixed requests to one model: a tool it must call, a JSON answer and a photo when the list offers one. It runs only
 * when a person taps the button, never by itself. Each request is separate, so a chat's prompt prefix is untouched.
 */
object ToolCheck {
    private const val TOOL = "probe_value"
    private const val SESSION = "caboose-check"
    private const val PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAFgwJ/lN+7WQAAAABJRU5ErkJggg=="

    private val toolSpec = buildJsonArray {
        addJsonObject {
            put("type", "function")
            putJsonObject("function") {
                put("name", TOOL)
                put("description", "Return the fixed value.")
                putJsonObject("parameters") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("value") { put("type", "string"); put("description", "The fixed value.") }
                    }
                    putJsonArray("required") { add("value") }
                }
            }
        }
    }

    /** A stand-in or real server, one model, and the list that says whether a photo is offered. */
    suspend fun check(server: Rh, model: String, list: SavedList?, now: Long = System.currentTimeMillis()): ModelCheck {
        val tools = toolProbe(server, model)
        val json = jsonProbe(server, model)
        val photo = if (list?.models?.firstOrNull { it.id == model }?.vision == false) ModelCheck.SERVER_NO else photoProbe(server, model)
        return ModelCheck(at = now, tools = tools, json = json, photo = photo)
    }

    private fun user(text: String) = JsonArray(listOf(buildJsonObject { put("role", "user"); put("content", text) }))

    private suspend fun toolProbe(server: Rh, model: String): String {
        var calls: List<ToolCall> = emptyList()
        val text = StringBuilder()
        try {
            server.chat(model, user("Call probe_value with value \"ok\". Do not answer in words."), toolSpec, SESSION, maxTokens = 64) { ev ->
                when (ev) {
                    is ChatEvent.Delta -> text.append(ev.text)
                    is ChatEvent.Calls -> calls = ev.calls
                    else -> {}
                }
            }
        } catch (e: CancellationException) { throw e
        } catch (e: RhException) { return if (e.code in setOf(400, 404, 405, 415, 422)) ModelCheck.REFUSED else ModelCheck.NO
        } catch (_: Exception) { return ModelCheck.NO }
        if (calls.any { it.name == TOOL }) return ModelCheck.YES
        val written = ToolProtocol.calls(text.toString()).orEmpty()
        return if (written.any { it.name == TOOL }) ModelCheck.TEXT else ModelCheck.NO
    }

    private suspend fun jsonProbe(server: Rh, model: String): Boolean {
        val text = StringBuilder()
        return try {
            server.chat(model, user("Answer with only this JSON and nothing else: {\"ok\": true}"), null, SESSION, maxTokens = 32) { ev ->
                if (ev is ChatEvent.Delta) text.append(ev.text)
            }
            val root = runCatching { Json.parseToJsonElement(text.toString().trim()) }.getOrNull() as? JsonObject
            (root?.get("ok") as? JsonPrimitive)?.booleanOrNull == true
        } catch (e: CancellationException) { throw e
        } catch (_: Exception) { false }
    }

    private suspend fun photoProbe(server: Rh, model: String): String {
        val content = buildJsonArray {
            addJsonObject { put("type", "text"); put("text", "Answer with one word: what color is this image?") }
            addJsonObject {
                put("type", "image_url")
                putJsonObject("image_url") { put("url", "data:image/png;base64,$PNG") }
            }
        }
        val messages = JsonArray(listOf(buildJsonObject { put("role", "user"); put("content", content) }))
        val text = StringBuilder()
        return try {
            server.chat(model, messages, null, SESSION, maxTokens = 32) { ev -> if (ev is ChatEvent.Delta) text.append(ev.text) }
            if (text.isNotBlank()) ModelCheck.YES else ModelCheck.NO
        } catch (e: CancellationException) { throw e
        } catch (e: RhException) { if (e.code in setOf(400, 413, 415, 422)) ModelCheck.REFUSED else ModelCheck.NO
        } catch (_: Exception) { ModelCheck.NO }
    }

    /** Keeps the measurement with the server's list, so Caps and app_status read it from one place. */
    suspend fun checkAndStore(server: ModelServer, list: SavedList?, model: String): ModelCheck {
        val result = check(Rh(server), model, list)
        Catalog.recordCheck(server.id, server.url, model, result)
        return result
    }
}
