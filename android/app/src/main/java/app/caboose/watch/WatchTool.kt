package app.caboose.watch

import app.caboose.agent.AgentEvent
import app.caboose.agent.Caps
import app.caboose.agent.Catalog
import app.caboose.agent.ContextEngine
import app.caboose.agent.FoundLinks
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolLevels
import app.caboose.data.ModelJob
import app.caboose.folders.Folder
import app.caboose.folders.HealthChats
import app.caboose.shop.ShopLinks
import app.caboose.shop.ShopTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.Instant

/**
 * Standing watch chat tool (`watch`).
 * - Defaults to Asks first via a dedicated client WATCH DRAFT card (0 background checks until tapped).
 * - Honors ADR 0003 Auto mode and Always for this tool by starting immediately with an Undo receipt.
 * - Never offered in Temporary chats (handled by TempChat.offer + ContextEngine.template).
 */
object WatchTool {
    const val NAME = "watch"
    const val LABEL = "watch.add"
    const val GROUP = "Built in"

    val schema = buildJsonObject {
        fun s(desc: String) = buildJsonObject { put("type", "string"); put("description", desc) }
        put("type", "object")
        put("properties", buildJsonObject {
            put("title", s("Short name for the watch, such as Kestrel Winter Build Log or Flight NV 412"))
            put("goal", s("What matters to tell the user about, such as shipping delays or actions needed"))
            put("url", s("Optional web page or blog URL to check directly, copied from the chat or search results"))
            put("query", s("Optional web search query for a topic, flight/game, or external news alongside a URL"))
            put("external_news", buildJsonObject {
                put("type", "boolean")
                put("description", "True only when the user asks to also watch external news beside a URL. Leave false for URL-only watches.")
            })
            put("is_entity", buildJsonObject {
                put("type", "boolean")
                put("description", "True for a flight, game, match, or scheduled event not tracked in mail")
            })
            put("event_start", s("Optional ISO timestamp for when an entity event starts"))
            put("event_end", s("Optional ISO timestamp for when an entity event ends"))
        })
        put("required", JsonArray(listOf(JsonPrimitive("title"), JsonPrimitive("goal"))))
    }

    val lean = buildJsonObject {
        fun s(desc: String) = buildJsonObject { put("type", "string"); put("description", desc) }
        put("type", "object")
        put("properties", buildJsonObject {
            put("title", s("Watch name"))
            put("goal", s("What to report"))
            put("url", s("Page URL"))
            put("query", s("Search query"))
            put("external_news", buildJsonObject { put("type", "boolean") })
            put("is_entity", buildJsonObject { put("type", "boolean") })
        })
        put("required", JsonArray(listOf(JsonPrimitive("title"), JsonPrimitive("goal"))))
    }

    val def = ToolDef(
        NAME,
        LABEL,
        "Keep an eye on a web page, blog, feed, news topic, flight, game, or event over time, and notify when something grounded changes. " +
            "Never say you cannot watch pages when web search or web reading is available: call this tool to draft a WATCH card (or start with Undo in auto mode). " +
            "For a URL-only request, leave external_news false and query empty. For a page plus external news, pass url and external_news true in one call. " +
            "For flights or games, set is_entity true and never promise live gate or baggage-belt alerts. For product prices, use shop with action watch.",
        schema,
        "read",
        "ask",
        GROUP,
        lean = lean,
    ) { a, env -> run(a, env) }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
    private fun JsonObject.flag(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true
    private fun parseIso(raw: String): Long =
        if (raw.isBlank()) 0L else runCatching { Instant.parse(raw).toEpochMilli() }.getOrDefault(0L)

    suspend fun run(a: JsonObject, env: ToolEnv): String {
        if (env.temporary) return WatchStart.TEMP_CHAT_REFUSAL
        if (!env.attended || env.alone) return "Cannot start a watch during a background run."
        val title = a.str("title").ifBlank { a.str("query") }.take(120)
        val goal = a.str("goal").ifBlank { "Important updates or actions needed" }.take(400)
        val rawUrl = a.str("url")
        val found = FoundLinks.inChat(env)
        val checkedUrl = if (rawUrl.isEmpty()) "" else ShopLinks.given(rawUrl, found)?.url.orEmpty()
        if (rawUrl.isNotEmpty() && checkedUrl.isEmpty()) {
            return "Nothing was drafted: no message, web search, or page read in this chat gave $rawUrl. Read or search for it first, or pass a topic query instead."
        }
        val query = a.str("query").take(WatchLimits.MAX_QUERY_CHARS)
        val chatFolderId = HealthChats.folderId(env.ctx, env.chat)
        val isHealthChat = chatFolderId > 0L && env.db.folders().one(chatFolderId)?.kind == Folder.HEALTH
        val folderId = if (isHealthChat) chatFolderId else 0L
        val effectiveQuery = if (isHealthChat && checkedUrl.isNotEmpty()) "" else query
        val includeExternal = if (isHealthChat) false else a.flag("external_news")
        val isEntity = a.flag("is_entity")
        if (checkedUrl.isEmpty() && query.isEmpty() && title.isEmpty()) {
            return "Nothing was drafted: ask the user what page, topic, or event to watch."
        }

        val settings = env.prefs.value
        val chatServer = settings.pick(ModelJob.Chat).server
        val modelsLoaded = Catalog.lists.value[chatServer]?.models?.isNotEmpty() == true
        val caps = Caps.of(settings)
        val webReadOn = settings.toolOn["web_fetch"] != false && settings.toolPerm["web_fetch"] != "off"
        val webSearchOn = ShopTool.searchOn(env.ctx) && settings.toolOn["web_search"] != false && settings.toolPerm["web_search"] != "off"
        val capsAllowsWeb = caps.tools && (webReadOn || webSearchOn)
        val activeCount = env.db.watches().activeNonPriceCount()
        val tracker = WatchUiRules.findExistingTracker(title, checkedUrl, env.db.folders().keptOnce())
        val autoMode = settings.autoMode
        val toolAlways = ToolLevels.of(settings, def) == "auto"

        val plan = WatchStart.plan(
            WatchStart.Request(
                title = title,
                goal = goal,
                url = checkedUrl,
                query = effectiveQuery,
                isEntity = isEntity,
                includeExternalNews = includeExternal,
                origin = WatchStart.Origin.CHAT,
                autoMode = autoMode,
                toolAlways = toolAlways,
                temporaryChat = env.temporary,
                activeNonPriceCount = activeCount,
                capsAllowsWeb = capsAllowsWeb,
                modelsLoaded = modelsLoaded,
                existingFolderTracker = tracker,
            )
        )
        return when (plan) {
            is WatchStart.Plan.TempChatProse -> plan.message
            is WatchStart.Plan.LinkExistingTracker -> "${plan.message} Open that folder instead of starting a second watch."
            is WatchStart.Plan.BlockedByCapability -> plan.blocker
            is WatchStart.Plan.CapReached -> "You already have ${plan.limit} active watches. Pause or stop one in All watches to add another."
            is WatchStart.Plan.Ready -> {
                val now = System.currentTimeMillis()
                val watchId = WatchDesk.create(
                    ctx = env.ctx,
                    title = title,
                    goal = goal,
                    plan = plan,
                    chatId = env.chat.ifBlank { null },
                    folderId = folderId,
                    eventStartAt = parseIso(a.str("event_start")),
                    eventEndAt = parseIso(a.str("event_end")),
                    now = now,
                ) ?: return "You already have ${WatchLimits.MAX_ACTIVE_NON_PRICE} active watches. Pause or stop one in All watches to add another."

                val officialUrl = plan.sources.firstOrNull { it.slot == WatchSourceSlot.OFFICIAL }?.url.orEmpty()
                val extQuery = plan.sources.firstOrNull { it.slot == WatchSourceSlot.EXTERNAL }?.query.orEmpty()
                val note = WatchDraftNote(
                    watchId = watchId,
                    title = title,
                    goal = goal,
                    kind = plan.kind,
                    officialUrl = officialUrl,
                    externalEnabled = plan.externalEnabled,
                    query = extQuery,
                    state = if (plan.startPollingImmediately) "watching" else WatchState.DRAFT,
                    autoMode = autoMode && plan.startPollingImmediately,
                    toolAlways = toolAlways && !autoMode && plan.startPollingImmediately,
                    at = now,
                )
                env.show(AgentEvent.WatchDraft(note))
                if (plan.startPollingImmediately) {
                    env.acted()
                    ContextEngine.scope.launch(Dispatchers.IO) {
                        runCatching {
                            WatchDesk.engine(env.ctx).checkWatch(watchId, now = System.currentTimeMillis(), isUserVisit = true)
                            WatchNotifier.deliver(env.ctx)
                        }
                    }
                }
                val disclaimer = if (plan.kind == WatchType.ENTITY) " ${WatchEntity.promiseDisclaimer(isIos = false)}" else ""
                val how = if (plan.startPollingImmediately) {
                    "Started watching \"$title\" (${if (autoMode) "auto mode" else "always allowed"}) with an Undo receipt card.$disclaimer"
                } else {
                    "Prepared a watch draft card for \"$title\". No background checks run until the user taps Start watching.$disclaimer"
                }
                how
            }
        }
    }
}
