package app.caboose.forms

import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.Router
import app.caboose.agent.SavedList
import app.caboose.agent.Tri
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.net.RhModel
import app.caboose.net.Wire

/** Internal model roles for form reading and translation (never literal provider alias names in callers). */
enum class FormModelRole(val key: String, val label: String) {
    ExtractVision("extract_vision", "Extract and vision"),
    TranslateText("translate_text", "Translate text"),
    FastHelper("fast_helper", "Fast helper"),
}

/** Resolved model target for one [FormModelRole] and how it was chosen. */
data class ResolvedFormModel(
    val role: FormModelRole,
    val modelId: String,
    val usedFallback: Boolean,
    val source: String,
)

/**
 * Resolves internal form model roles per provider using:
 * 1. Explicit user mapping for user-created aliases (per server).
 * 2. Known provider defaults (only verified alias entries marked by that provider).
 * 3. Server-declared capability and cost hints (approved owner decision 2, 30 Dec 2026).
 * 4. Fallback to the active chat model when no role matches.
 */
object FormModelRoles {
    private const val MIN_TRANSLATE_CTX = 16_000

    /** Provider alias defaults, matched only when the server declares the entry as its own alias. */
    private val PROVIDER_DEFAULTS: Map<String, Map<FormModelRole, List<String>>> = mapOf(
        "roundhouse" to mapOf(
            FormModelRole.ExtractVision to listOf("vision"),
            FormModelRole.TranslateText to listOf("translate", "fast", "background"),
            FormModelRole.FastHelper to listOf("fast", "background"),
        ),
    )

    fun resolve(
        role: FormModelRole,
        settings: Settings,
        lists: Map<String, SavedList> = Catalog.lists.value,
        needVision: Boolean = false,
        preferChatModel: Boolean = false,
    ): ResolvedFormModel? {
        val chatUse = Jobs.use(settings, ModelJob.Chat, lists) ?: return null
        val chatModel = chatUse.model
        if (chatModel.isBlank()) return null
        val serverId = chatUse.server.id
        val list = lists[serverId]
        val overrides = settings.formRoleOverrides[serverId].orEmpty()
        return resolveFrom(
            role = role,
            chatModel = chatModel,
            list = list,
            overrides = overrides,
            needVision = needVision,
            preferChatModel = preferChatModel,
        )
    }

    /** Pure resolver for unit tests and shared vector checks. */
    fun resolveFrom(
        role: FormModelRole,
        chatModel: String,
        list: SavedList?,
        overrides: Map<String, String> = emptyMap(),
        needVision: Boolean = false,
        preferChatModel: Boolean = false,
    ): ResolvedFormModel {
        if (preferChatModel && !needVision) {
            return ResolvedFormModel(role, chatModel, usedFallback = false, source = "chat")
        }

        val models = if (list == null) emptyList() else list.models.filter { m ->
            !list.closed(m.id) && m.modality == ModelJob.Chat.kind && Wire.spoken(m.wires)
        }

        // 1. Explicit user mapping for user-created aliases.
        val override = overrides[role.key]?.trim().orEmpty()
        if (override.isNotEmpty() && (list == null || list.models.isEmpty() || models.any { it.id == override })) {
            val okVision = !needVision || list == null || Router.vision(override, list) != Tri.No
            if (okVision) {
                return ResolvedFormModel(role, override, usedFallback = false, source = "override")
            }
        }

        // For ExtractVision: keep the chat model when no image is needed or when chat can see.
        if (role == FormModelRole.ExtractVision) {
            if (!needVision) {
                return ResolvedFormModel(role, chatModel, usedFallback = false, source = "chat")
            }
            if (list != null && Router.vision(chatModel, list) == Tri.Yes) {
                return ResolvedFormModel(role, chatModel, usedFallback = false, source = "chat")
            }
            // Non-OCR vision-capable text model declared by the server.
            models.firstOrNull { !it.ocr && it.vision == true }?.let { m ->
                return ResolvedFormModel(role, m.id, usedFallback = false, source = "capability")
            }
            providerDefault(role, list, models, needVision = true)?.let { id ->
                return ResolvedFormModel(role, id, usedFallback = false, source = "provider_default")
            }
            return ResolvedFormModel(role, chatModel, usedFallback = true, source = "chat_fallback")
        }

        // 2. Known provider defaults (only alias entries explicitly marked by the provider).
        providerDefault(role, list, models, needVision = false)?.let { id ->
            return ResolvedFormModel(role, id, usedFallback = false, source = "provider_default")
        }

        // 3. Server-declared cost/capability hint for non-reasoning text translation/helper roles.
        if (role == FormModelRole.TranslateText || role == FormModelRole.FastHelper) {
            costHint(models, role)?.let { m ->
                return ResolvedFormModel(role, m.id, usedFallback = false, source = "cost_hint")
            }
        }

        // 4. Fallback to the active chat model.
        return ResolvedFormModel(role, chatModel, usedFallback = true, source = "chat_fallback")
    }

    private fun providerDefault(
        role: FormModelRole,
        list: SavedList?,
        models: List<RhModel>,
        needVision: Boolean,
    ): String? {
        if (list == null || !list.roundhouse) return null
        val candidates = PROVIDER_DEFAULTS["roundhouse"]?.get(role).orEmpty()
        for (aliasId in candidates) {
            val match = models.firstOrNull { m ->
                m.id == aliasId &&
                    m.alias &&
                    !m.decision &&
                    !m.ocr &&
                    (!needVision || m.vision == true || m.id == "vision")
            }
            if (match != null) return match.id
        }
        return null
    }

    private fun costHint(models: List<RhModel>, role: FormModelRole): RhModel? {
        val eligible = models.filter { m ->
            val p = m.price ?: return@filter false
            !m.decision &&
                !m.ocr &&
                !m.reasoning &&
                (m.ctx == 0 || m.ctx >= MIN_TRANSLATE_CTX || role == FormModelRole.FastHelper) &&
                (p.output ?: p.input) >= 0.0
        }
        return eligible.minWithOrNull(compareBy({ it.price!!.output ?: it.price!!.input }, { it.price!!.input }, { it.id }))
    }
}
