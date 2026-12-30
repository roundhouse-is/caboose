package app.caboose.forms

import app.caboose.agent.AboutMe
import app.caboose.data.Memory
import app.caboose.folders.FolderCheck
import app.caboose.folders.People
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure phone-side matching from About me, People, and earlier forms.
 * Never invents values, never uses rank or recency to pick between two matching people,
 * never overwrites handwritten/typed/dismissed/locked/signature fields.
 */
object FormMatcher {
    private val BIRTH_FULL = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)

    private val CHILD_ROLES = setOf("daughter", "son", "child", "kind", "tochter", "sohn", "kid", "student", "pupil")

    private val KEY_SYNONYMS: Map<FormKind, List<String>> = mapOf(
        FormKind.Name to listOf("full name", "your name", "name", "parent name", "parent", "guardian", "vollstandiger name"),
        FormKind.ChildName to listOf("child s name", "childs name", "child name", "name des kindes", "daughter", "son", "child"),
        FormKind.BirthDate to listOf("date of birth", "birth date", "birthdate", "birthday", "dob", "geburtsdatum", "born"),
        FormKind.Address to listOf("home address", "address", "anschrift", "adresse", "street address", "wohnanschrift"),
        FormKind.Phone to listOf("phone", "phone number", "mobile", "telephone", "telefon", "telefonnummer", "handy"),
        FormKind.Email to listOf("email", "e mail", "email address", "e mail adresse", "mail"),
    )

    data class Fact(val id: Long, val label: String, val key: String, val value: String, val dateIso: String)

    data class ChildProfile(val id: Long, val name: String, val role: String, val birthDateIso: String, val birthDisplay: String)

    fun matchNote(
        note: FormNote,
        memories: List<Memory>,
        people: People.Book?,
        earlierForms: List<FormNote>,
        today: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
    ): FormNote {
        val hasChildField = note.fields.any { it.kind == FormKind.ChildName }
        val selectedChildId = note.selectedChildId.takeIf { it > 0 }
        val facts = parseFacts(memories, zone)
        val children = extractChildren(people, today, zone)
        val fields = note.fields.map { raw ->
            matchField(
                raw = raw,
                setLanguage = note.setLanguage,
                facts = facts,
                children = children,
                hasChildField = hasChildField,
                selectedChildId = selectedChildId,
                earlierForms = earlierForms,
                today = today,
            )
        }
        return note.copy(fields = fields)
    }

    /** Matches a single field strictly by kind or exact normalized label. */
    fun matchField(
        raw: FormField,
        setLanguage: String,
        facts: List<Fact>,
        children: List<ChildProfile>,
        hasChildField: Boolean,
        selectedChildId: Long?,
        earlierForms: List<FormNote>,
        today: LocalDate,
    ): FormField {
        val f = FormRules.enforcePrivacy(raw)
        if (f.state == FormState.Locked || f.state == FormState.SignByHand) return f
        if (f.blurry) return f.copy(state = FormState.NeedsLook, value = "", sourceKind = FormSourceKind.None, sourceLabel = "")
        if (f.notInPhoto) return f.copy(state = FormState.Unknown, value = "", sourceKind = FormSourceKind.None, sourceLabel = "")
        if (f.handwrittenValue.isNotBlank() || f.state == FormState.AlreadyWritten) {
            return f.copy(state = FormState.AlreadyWritten)
        }
        if (f.typed || f.confirmed) return f

        val dismissed = f.dismissedValues.map(FormRules::normalize).toSet()
        fun allowed(v: String) = v.isNotBlank() && FormRules.normalize(v) !in dismissed

        // 1. People matching for child name and child birth date.
        if (f.kind == FormKind.ChildName) {
            val activeChildren = children.filter { allowed(it.name) }
            val chosen = selectedChildId?.let { id -> activeChildren.firstOrNull { it.id == id } }
            if (chosen != null) {
                return f.copy(
                    state = FormState.Ready,
                    value = chosen.name,
                    sourceKind = FormSourceKind.People,
                    sourceLabel = FormSay.fromPeople(chosen.name, chosen.role),
                    sourceProof = childProof(chosen),
                    sourcePersonId = chosen.id,
                    choices = emptyList(),
                    chooserQuestion = "",
                )
            }
            if (activeChildren.size == 1) {
                val c = activeChildren.single()
                return f.copy(
                    state = FormState.Ready,
                    value = c.name,
                    sourceKind = FormSourceKind.People,
                    sourceLabel = FormSay.fromPeople(c.name, c.role),
                    sourceProof = childProof(c),
                    sourcePersonId = c.id,
                    choices = emptyList(),
                    chooserQuestion = "",
                )
            }
            if (activeChildren.size >= 2) {
                return f.copy(
                    state = FormState.Unknown,
                    value = "",
                    sourceKind = FormSourceKind.None,
                    sourceLabel = "",
                    sourceProof = "",
                    sourcePersonId = 0,
                    chooserQuestion = FormSay.WHICH_CHILD,
                    choices = activeChildren.map { c ->
                        FormCandidate(
                            label = c.name,
                            value = c.name,
                            sourceLabel = FormSay.fromPeople(c.name, c.role),
                            proof = childProof(c),
                            birthDate = c.birthDisplay,
                            personId = c.id,
                        )
                    },
                )
            }
        }

        if (f.kind == FormKind.BirthDate && hasChildField && children.isNotEmpty()) {
            val chosen = selectedChildId?.let { id -> children.firstOrNull { it.id == id } }
                ?: children.singleOrNull()
            if (chosen != null) {
                if (chosen.birthDisplay.isNotBlank() && allowed(chosen.birthDisplay)) {
                    return f.copy(
                        state = FormState.Ready,
                        value = chosen.birthDisplay,
                        sourceKind = FormSourceKind.People,
                        sourceLabel = FormSay.fromPeople(chosen.name, chosen.role),
                        sourceProof = childProof(chosen),
                        sourcePersonId = chosen.id,
                        choices = emptyList(),
                        chooserQuestion = "",
                    )
                }
                return unknown(f)
            }
            val withBirth = children.filter { it.birthDisplay.isNotBlank() && allowed(it.birthDisplay) }
            if (withBirth.size >= 2) {
                return f.copy(
                    state = FormState.Unknown,
                    value = "",
                    sourceKind = FormSourceKind.None,
                    sourceLabel = "",
                    sourceProof = "",
                    chooserQuestion = FormSay.WHICH_CHILD,
                    choices = withBirth.map { c ->
                        FormCandidate(
                            label = c.name,
                            value = c.birthDisplay,
                            sourceLabel = FormSay.fromPeople(c.name, c.role),
                            proof = childProof(c),
                            birthDate = c.birthDisplay,
                            personId = c.id,
                        )
                    },
                )
            }
            return unknown(f)
        }

        // 2. About me exact match (never near/wrong-kind).
        matchAboutMe(f, setLanguage, facts)?.takeIf { allowed(it.value) }?.let { fact ->
            val shownValue = if (f.kind == FormKind.BirthDate) formatBirthValue(fact.value) else fact.value
            if (allowed(shownValue) && fitsKind(f.kind, shownValue)) {
                return f.copy(
                    state = FormState.Ready,
                    value = shownValue,
                    sourceKind = FormSourceKind.AboutMe,
                    sourceLabel = FormSay.fromAboutMe(fact.label),
                    sourceProof = if (fact.dateIso.isNotBlank()) "Added ${FormRules.formatSourceDate(fact.dateIso)}" else "",
                    sourceDate = fact.dateIso,
                    sourceMemoryId = fact.id,
                    choices = emptyList(),
                    chooserQuestion = "",
                )
            }
        }

        // 3. Earlier form answer (amber Check until confirmed or remembered).
        matchEarlierForm(f, setLanguage, earlierForms)?.takeIf { allowed(it.value) && fitsKind(f.kind, it.value) }?.let { hit ->
            val formattedDate = FormRules.formatSourceDate(hit.dateIso)
            return f.copy(
                state = FormState.Check,
                value = hit.value,
                sourceKind = FormSourceKind.EarlierForm,
                sourceLabel = FormSay.fromEarlierForm(formattedDate),
                sourceProof = "From ${hit.formTitle}${if (formattedDate.isNotBlank()) ", $formattedDate" else ""}",
                sourceDate = hit.dateIso,
                choices = emptyList(),
                chooserQuestion = "",
            )
        }

        return unknown(f)
    }

    private fun unknown(f: FormField) = f.copy(
        state = FormState.Unknown,
        value = "",
        sourceKind = FormSourceKind.None,
        sourceLabel = "",
        sourceProof = "",
        sourceDate = "",
        sourceMemoryId = 0,
        sourcePersonId = 0,
        choices = emptyList(),
        chooserQuestion = "",
    )

    private fun childProof(c: ChildProfile): String =
        if (c.birthDisplay.isNotBlank()) "Born ${c.birthDisplay}." else ""

    /** Extracts structured "Label: value" facts from non-never, non-pack About me memories. */
    fun parseFacts(memories: List<Memory>, zone: ZoneId = ZoneId.systemDefault()): List<Fact> =
        memories.asSequence()
            .filter { !it.never && !AboutMe.packs(it) }
            .sortedByDescending { it.createdAt }
            .mapNotNull { m ->
                val raw = m.text.trim()
                val sep = raw.indexOf(':')
                if (sep <= 0 || sep >= raw.lastIndex) return@mapNotNull null
                val label = raw.substring(0, sep).trim()
                val value = raw.substring(sep + 1).trim()
                if (label.isEmpty() || value.isEmpty()) return@mapNotNull null
                val key = FormRules.normalize(label)
                val dateIso = if (m.createdAt > 0) {
                    Instant.ofEpochMilli(m.createdAt).atZone(zone).toLocalDate().toString()
                } else ""
                Fact(id = m.id, label = label, key = key, value = value, dateIso = dateIso)
            }
            .toList()

    /** Finds children from Your people (either close to someone or top-level with a child role). */
    fun extractChildren(people: People.Book?, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): List<ChildProfile> {
        if (people == null) return emptyList()
        val seen = mutableSetOf<Long>()
        val out = mutableListOf<ChildProfile>()
        fun roleWords(p: People.Person) = FormRules.normalize(p.role).split(' ').toSet()
        fun isChild(p: People.Person) = p.named && roleWords(p).any { it in CHILD_ROLES }
        fun add(p: People.Person) {
            if (!seen.add(p.id)) return
            val bVal = p.birthday?.value.orEmpty()
            val (iso, shown) = birthOf(bVal)
            out += ChildProfile(
                id = p.id,
                name = p.name,
                role = p.role,
                birthDateIso = iso,
                birthDisplay = shown,
            )
        }
        people.people.forEach { top ->
            if (isChild(top)) add(top)
            top.close.forEach { close ->
                if (isChild(close)) add(close)
            }
        }
        return out
    }

    private fun birthOf(raw: String): Pair<String, String> {
        if (raw.isBlank() || raw.startsWith("age:") || raw.startsWith("--")) return "" to ""
        val d = FolderCheck.date(raw) ?: return "" to ""
        return d.toString() to d.format(BIRTH_FULL)
    }

    private fun formatBirthValue(raw: String): String {
        val d = FolderCheck.date(raw) ?: return raw
        return d.format(BIRTH_FULL)
    }

    private fun matchAboutMe(f: FormField, setLanguage: String, facts: List<Fact>): Fact? {
        val exactLabels = setOfNotNull(
            FormRules.normalize(f.printedLabel).takeIf { it.isNotEmpty() },
            FormRules.normalize(f.translatedLabel).takeIf { it.isNotEmpty() },
            FormRules.normalize(FormRules.displayLabel(f, setLanguage, false).first).takeIf { it.isNotEmpty() },
        )
        facts.firstOrNull { it.key in exactLabels }?.let { return it }

        val synonyms = KEY_SYNONYMS[f.kind].orEmpty().map(FormRules::normalize).toSet()
        if (synonyms.isNotEmpty()) {
            facts.firstOrNull { it.key in synonyms }?.let { return it }
        }
        return null
    }

    private data class EarlierHit(val value: String, val formTitle: String, val dateIso: String)

    private fun matchEarlierForm(f: FormField, setLanguage: String, earlierForms: List<FormNote>): EarlierHit? {
        val labels = setOfNotNull(
            FormRules.normalize(f.printedLabel).takeIf { it.isNotEmpty() },
            FormRules.normalize(f.translatedLabel).takeIf { it.isNotEmpty() },
            FormRules.normalize(FormRules.displayLabel(f, setLanguage, false).first).takeIf { it.isNotEmpty() },
        )
        val ordered = earlierForms.sortedByDescending { it.createdAt }
        for (form in ordered) {
            val match = form.fields.asSequence()
                .map(FormRules::enforcePrivacy)
                .filter { ef ->
                    ef.state != FormState.Locked &&
                        ef.state != FormState.SignByHand &&
                        ef.value.isNotBlank() &&
                        !ef.blurry &&
                        !ef.notInPhoto
                }
                .firstOrNull { ef ->
                    val efLabels = setOfNotNull(
                        FormRules.normalize(ef.printedLabel).takeIf { it.isNotEmpty() },
                        FormRules.normalize(ef.translatedLabel).takeIf { it.isNotEmpty() },
                        FormRules.normalize(FormRules.displayLabel(ef, form.setLanguage, false).first).takeIf { it.isNotEmpty() },
                    )
                    efLabels.any { it in labels } || (f.kind != FormKind.Text && f.kind != FormKind.Choice && ef.kind == f.kind)
                }
            if (match != null) {
                val dateIso = match.sourceDate.ifBlank {
                    if (form.createdAt > 0) Instant.ofEpochMilli(form.createdAt).atZone(ZoneId.systemDefault()).toLocalDate().toString()
                    else ""
                }
                return EarlierHit(value = match.value, formTitle = form.title, dateIso = dateIso)
            }
        }
        return null
    }

    /** Basic kind sanity check so a phone number is never suggested for an email, birth date, etc. */
    fun fitsKind(kind: FormKind, value: String): Boolean {
        val v = value.trim()
        if (v.isEmpty()) return false
        return when (kind) {
            FormKind.Email -> "@" in v && "." in v.substringAfter("@") && " " !in v
            FormKind.Phone -> v.count(Char::isDigit) >= 6 && v.none { it == '@' }
            FormKind.BirthDate -> v.any(Char::isDigit) && "@" !in v && !v.startsWith("+")
            FormKind.Address -> v.any(Char::isDigit) && v.any(Char::isLetter) && "@" !in v
            FormKind.Name, FormKind.ChildName -> v.any(Char::isLetter) && "@" !in v && !v.all { it.isDigit() || it in "+- ()" }
            else -> true
        }
    }
}
