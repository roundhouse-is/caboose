package app.caboose.computer

import android.content.Context
import app.caboose.agent.Caps
import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.Meaning
import app.caboose.agent.SavedList
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.data.withoutComputers
import app.caboose.speech.EarCan
import app.caboose.speech.PhoneEar
import app.caboose.speech.PhoneVoice
import app.caboose.speech.SystemEar
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.util.Locale

/** What this phone tells the computers that it is connected to, see [ComputerIntroduce]. Null is a field that is left out: the phone does not know. */
data class PhoneSays(val lacks: List<String>? = null, val ownVoice: Boolean? = null, val language: String? = null)

/** For what no service is set up on this phone. The iPhone app has the same rule, held by `computer/lacks.json`. */
object PhoneLacks {
    const val CHAT = "chat"; const val PHOTOS = "photos"; const val HEARING = "hearing"; const val SPEAKING = "speaking"; const val DECISIONS = "decisions"; const val SEARCH = "search"
    val ALL = listOf(CHAT, PHOTOS, HEARING, SPEAKING, DECISIONS, SEARCH)

    /**
     * [services] has one row for each service: whether it does a job, and no entry when nobody knows yet. [shared] has one for each connected
     * computer: the jobs that a service added there does, and null while it is being asked. A job that only somebody unknown may do is not
     * called lacking, and then nothing is said at all, because the list is always the whole one.
     */
    fun of(services: List<Map<String, Boolean>>, shared: List<Set<String>?>): List<String>? {
        val open = ALL.filter { job -> services.none { it[job] == true } && shared.none { it != null && job in it } }
        return open.takeUnless { l -> l.isNotEmpty() && (null in shared || l.any { job -> services.any { job !in it } }) }
    }

    /** What each service of this phone does. A connected computer is none, and the chats are looked at as if they had stayed where they were before it. */
    fun services(settings: Settings, lists: Map<String, SavedList>): List<Map<String, Boolean>> {
        val s = settings.withoutComputers()
        return s.servers.map { sv ->
            val list = lists[sv.id]; val chats = s.of(ModelJob.Chat).id == sv.id
            fun does(job: ModelJob): Boolean? = when {
                sv.typedFor(job).isNotEmpty() -> true
                !sv.does(job) -> false
                // Only a server that has the job is asked for its list. What another one could do counts when it is known.
                list == null -> if (s.of(job).id == sv.id) null else false
                // One that has no list, or whose list came empty, is there for the chats all the same.
                job == ModelJob.Chat && list.unlisted -> true
                else -> list.forJob(job).isNotEmpty() || s.of(job).id == sv.id && job != ModelJob.Chat && Jobs.use(s, job, lists) != null
            }
            // Caboose reads photos and searches by meaning only at the server of the chats, and searches at no paid service.
            val photos = if (!chats) false else if (list == null) null else Caps.of(s, lists, phone = false, ear = EarCan.No, system = false).vision
            val search = if (!chats || sv.service != null) false else if (list == null) null else Meaning.models(list).isNotEmpty()
            listOf(CHAT to does(ModelJob.Chat), PHOTOS to photos, HEARING to does(ModelJob.Stt), SPEAKING to does(ModelJob.Tts), DECISIONS to does(ModelJob.Decisions), SEARCH to search)
                .mapNotNull { (job, yes) -> yes?.let { job to it } }.toMap()
        }
    }

    /** The jobs that a service added at this computer does for this phone. Null while it is being asked. One that is away has said nothing, and is not waited for. */
    fun shared(view: ComputerDesk.View): Set<String>? {
        if (view.computer?.access != ComputerStanding.In) return emptySet()
        val state = view.computer.state ?: return if (view.reach == ComputerDesk.Reach.Asking || view.reach == ComputerDesk.Reach.Here) null else emptySet()
        val by = state.ai.run { listOf(CHAT to answers, PHOTOS to photos, HEARING to voice, SPEAKING to aloud, DECISIONS to decisions, SEARCH to search) }
        val done = by.filter { it.second is ComputerDoer.Service }.map { it.first }.toSet()
        // One that does not answer now is still there, also while the computer answers in its place.
        return if ((state.services - WhoAnswers.refused(state).toSet()).isEmpty()) done else done + CHAT
    }

    /** The language of the person as a tag: the [setting], else that of the [phone]. */
    fun language(setting: String, phone: String): String? = setting.trim().ifEmpty { phone }.replace('_', '-').ifEmpty { null }

    /** What the phone says now, and again each time that it is something else. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun says(ctx: Context): Flow<PhoneSays> {
        val store = ComputerStore.get(ctx)
        // A book that cannot be read now changes when it can.
        val shared = store.changes.map { runCatching { store.book.computers.map { it.id } }.getOrDefault(emptyList()) }.distinctUntilChanged().flatMapLatest { ids ->
            if (ids.isEmpty()) flowOf(emptyList()) else combine(ids.map { ComputerDesk.of(ctx, it).view }) { all -> all.map(::shared) }
        }
        val own = combine(PhoneVoice.voices, PhoneEar.state, SystemEar.availableFlow) { voices, ear, system -> voices.isNotEmpty() || ear.can == EarCan.Hear || ear.can == EarCan.No && system }
        return combine(Prefs.get(ctx).flow, Catalog.lists, shared, own) { s, lists, there, voice ->
            PhoneSays(of(services(s, lists), there), voice, language(s.language, Locale.getDefault().stripExtensions().toLanguageTag()))
        }.distinctUntilChanged()
    }
}
