package app.caboose.net

import app.caboose.data.Address
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer

/** What a person is told before a key or a sign-in, and where the key is made. */
class KeyPlan(
    /** How it is paid and where it stops. */ val cost: List<String>,
    /** Who gets the messages, in the service's own terms. */ val data: List<String>,
    /** How to get to the keys from the front page of [site]. */ val site: String, val way: String,
    /** The page itself. Blank for one that also sells credit: only [ServicePages] may have that address. */ val page: String = "",
)

/**
 * A service whose address Caboose knows, so that nobody has to type it. A server is one of these when its address says so, however it was
 * added. Its models, what they can do and their prices come from the service. [auto] is the one name kept here: the service's own word for
 * "pick one for me".
 */
class Service(
    val id: String, val name: String, private val real: String,
    /** Where it differs from the usual places, by job key or [ModelServer.EDITS]. */ val paths: Map<String, String> = emptyMap(),
    val list: String = "/v1/models",
    val auto: String = "",
    /** A second list that says which image models cannot draw from words, see [needPicture]. */ val pictures: String = "",
    /** The jobs whose place its documentation gives. Null when its list says what it does. */ val jobs: Set<ModelJob>? = null,
    /** Its list answers without a key, so it does not show whether a key is good. */ val openList: Boolean = false,
    val plan: KeyPlan? = null,
    /** A page that says whether a key is good, and answers 403 to a key without the plan. Blank when [openList] needs another way. */ val usage: String = "",
    /** The header in which it wants one stable id per chat, sent on every request. Without it the service refuses before it reads the key. */ val session: String = "",
    /** It answers 403 for a model that only its own app may use, so a 403 to a chat closes that model and says nothing about the key. */ val closes: Boolean = false,
) {
    /** The address of the server, without `/v1`. */
    val api: String get() = ServiceBuild.base.let { if (it.isBlank()) real else "$it/$id" }
    fun does(job: ModelJob) = jobs == null || job in jobs

    companion object {
        val OpenRouter = Service("openrouter", "OpenRouter", "https://openrouter.ai/api",
            paths = mapOf(ModelJob.Images.key to "/v1/images", ModelServer.EDITS to "/v1/images"),
            // Without the question the list leaves out every model that does not write text.
            list = "/v1/models?output_modalities=all", auto = "openrouter/auto", pictures = "/v1/images/models", jobs = ModelJob.entries.toSet() - ModelJob.Decisions, openList = true)

        /** Plans people already pay for, reached with a key, in the order they are shown. */
        val plans = listOf(
            Service("mammouth", "Mammouth", "https://api.mammouth.ai", auto = "mammouth-recommended", jobs = setOf(ModelJob.Chat, ModelJob.Images), plan = KeyPlan(
                cost = listOf("A Mammouth plan includes a small credit for other apps each month. It is separate from what you can use in the Mammouth app.",
                    "Caboose can send several requests for one message, so the credit can run out. There is also a limit for every three hours. When you reach it, wait or raise it at Mammouth.",
                    "You can set a monthly limit where you make the key."),
                data = listOf("Your messages go to Mammouth in France, and from there to the company that runs the model.", "Mammouth says nobody trains on them, and that these companies keep them for 30 days at most."),
                site = "mammouth.ai", way = "Settings, then API")),
            Service("opencode-go", "OpenCode Go", "https://opencode.ai/inference/go", jobs = setOf(ModelJob.Chat), openList = true, usage = "/v1/usage", session = "x-opencode-session", closes = true,
                paths = mapOf(ModelJob.Chat.key to "/openai/v1/chat/completions", ModelServer.RESPONSES to "/openai/v1/responses"), plan = KeyPlan(
                cost = listOf("OpenCode Go is a monthly plan for open models, from 10 dollars.",
                    "It has a limit for every five hours, every week and every month. Caboose can send several requests for one message. When you reach a limit, wait, or turn on Use balance at OpenCode."),
                data = listOf("Your messages go to OpenCode, and from there to the company that runs the model, in Europe or the US.",
                    "Depending on the model, they are kept from 0 to 55 days. By default no model may train on them."),
                site = "opencode.ai", way = "Console, then Account, then Personal API keys, in the workspace that has Go")),
            Service("mistral", "Mistral", "https://api.mistral.ai", jobs = setOf(ModelJob.Chat, ModelJob.Stt, ModelJob.Tts), plan = KeyPlan(
                cost = listOf("You need a Mistral account with API access. The Pro and Team plans include a monthly allowance.", "You can set a spending limit in Mistral's admin pages."),
                data = listOf("Your messages go to Mistral. Whether it may learn from them depends on a switch in your Mistral account."),
                site = "console.mistral.ai", way = "API Keys", page = "https://console.mistral.ai/api-keys")),
            Service("gemini", "Gemini", "https://generativelanguage.googleapis.com", list = "$GEMINI/models", jobs = setOf(ModelJob.Chat, ModelJob.Images),
                paths = mapOf(ModelJob.Chat.key to "$GEMINI/chat/completions", ModelJob.Images.key to "$GEMINI/images/generations"), plan = KeyPlan(
                cost = listOf("A key from Google AI Studio works for free up to a limit. After that you pay for what you use.", "Google AI Pro and Ultra include a monthly credit, which you claim in AI Studio."),
                data = listOf("Your messages go to Google.", "With free use, people at Google may read them and Google may learn from them, except in the European Economic Area, Switzerland and the United Kingdom. With paid use they do not."),
                site = "aistudio.google.com", way = "Get API key", page = "https://aistudio.google.com/apikey")),
            Service("ollama", "Ollama Cloud", "https://ollama.com", jobs = setOf(ModelJob.Chat), openList = true, plan = KeyPlan(
                cost = listOf("Uses your Ollama account. The Pro and Max plans include more use.", "This is for Ollama's own servers. For Ollama on your computer, go back and choose your own computer."),
                data = listOf("Your messages go to Ollama. It says it does not store them or train on them."),
                site = "ollama.com", way = "Settings, then Keys", page = "https://ollama.com/settings/keys")),
        )
        val all = listOf(OpenRouter) + plans

        /**
         * A ChatGPT plan, see [ChatGpt]. The same address also serves people with a key of their own, so the address does not say it: the server
         * was signed in to, [ModelServer.login].
         */
        val ChatGpt = Service("chatgpt", "ChatGPT plan", "https://api.openai.com", jobs = setOf(ModelJob.Chat), paths = mapOf(ModelJob.Chat.key to ResponsesBody.PATH))

        fun at(url: String): Service? = if (url.isBlank()) null else all.firstOrNull { Address.same(url, it.api) }
        fun of(id: String): Service? = (all + ChatGpt).firstOrNull { it.id == id }
    }
}

private const val GEMINI = "/v1beta/openai"
