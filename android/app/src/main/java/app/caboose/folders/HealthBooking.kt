package app.caboose.folders

import java.time.LocalDate

/** Round 2e: fixed words for Book, by region and insurance, and the appointment helpers. Pure. */
object HealthBooking {
    const val DEFAULT_NAME = "[your name]"

    private val templates = mapOf(
        "de_public" to "Guten Tag, mein Name ist {name}. Ich bin gesetzlich versichert und habe eine Überweisung zur {kind}. Haben Sie einen Termin für neue Patienten?",
        "de_private" to "Guten Tag, mein Name ist {name}. Ich bin privat versichert und habe eine Überweisung zur {kind}. Haben Sie einen Termin für neue Patienten?",
        "de_self_pay" to "Guten Tag, mein Name ist {name}. Ich zahle selbst und habe eine Überweisung zur {kind}. Haben Sie einen Termin für neue Patienten?",
        "en_public" to "Hello, my name is {name}. I have public insurance and a referral from my GP for {kind}. Do you have an appointment for new patients?",
        "en_nhs" to "Hello, my name is {name}. I have NHS cover and a referral from my GP for {kind}. Do you have an appointment for new patients?",
        "en_private" to "Hello, my name is {name}. I have private insurance and a referral from my GP for {kind}. Do you have an appointment for new patients?",
        "en_self_pay" to "Hello, my name is {name}. I am self-paying and have a referral from my GP for {kind}. Do you have an appointment for new patients?",
        "en_none" to "Hello, my name is {name}. I have a referral from my GP for {kind}. Do you have an appointment for new patients?",
        "online" to "New patient, referral from my GP{insurance}",
        "online_public" to ", public insurance",
        "online_nhs" to ", NHS",
        "online_private" to ", private insurance",
        "online_self_pay" to ", self-pay",
        "reason_de" to "Grund: {reason}",
        "reason_en" to "Reason for referral: {reason}",
        "mail_subject" to "Appointment request",
        "mail_subject_de" to "Terminanfrage",
    )

    private val deKinds = mapOf(
        "gp" to "Hausarzt", "dermatologist" to "Dermatologie", "eye_doctor" to "Augenheilkunde", "dentist" to "Zahnmedizin",
        "gynaecologist" to "Gynäkologie", "psychotherapist" to "Psychotherapie", "cardiologist" to "Kardiologie",
        "orthopaedist" to "Orthopädie", "ent_doctor" to "HNO-Heilkunde", "paediatrician" to "Kinderheilkunde",
    )
    private val enKinds = mapOf(
        "gp" to "a GP", "dermatologist" to "a dermatologist", "eye_doctor" to "an eye doctor", "dentist" to "a dentist",
        "gynaecologist" to "a gynaecologist", "psychotherapist" to "a psychotherapist", "cardiologist" to "a cardiologist",
        "orthopaedist" to "an orthopaedist", "ent_doctor" to "an ENT doctor", "paediatrician" to "a paediatrician",
    )

    fun template(key: String): String = templates[key].orEmpty()

    fun defaultName(name: String): String = name.trim().ifEmpty { DEFAULT_NAME }

    fun hasPlaceholder(text: String): Boolean = text.contains(DEFAULT_NAME)

    fun kindWord(lang: String, kind: String, custom: String): String {
        val key = kind.trim().lowercase()
        val own = custom.trim()
        if (key == "other") return own
        val map = if (lang == "de") deKinds else enKinds
        return map[key] ?: own.ifEmpty { kind.trim() }
    }

    data class Words(val primary: String, val secondary: String?, val online: String, val mailSubject: String) {
        fun lines(): List<String> = listOfNotNull(primary, secondary)
        fun copyText(): String = lines().joinToString("\n\n")
    }

    data class MailDraft(val to: String, val subject: String, val body: String)

    private fun fill(key: String, name: String, kind: String, reason: String?, lang: String): String {
        var out = template(key).replace("{name}", name).replace("{kind}", kind)
        if (!reason.isNullOrBlank()) {
            val line = if (lang == "de") template("reason_de") else template("reason_en")
            out += "\n\n" + line.replace("{reason}", reason.trim())
        }
        return out
    }

    fun words(
        region: String,
        insurance: String,
        kind: String,
        custom: String,
        name: String,
        reason: String,
        addReason: Boolean,
    ): Words {
        val reg = region.trim().uppercase()
        val ins = insurance.trim().lowercase()
        val de = reg == "DE"
        val shownName = defaultName(name)
        val reasonText = reason.trim().takeIf { addReason && it.isNotEmpty() }
        val deKind = kindWord("de", kind, custom)
        val enKind = kindWord("en", kind, custom)
        val enTemplate = if (reg == "GB" && ins == "nhs") "en_nhs" else "en_${ins}".takeIf { it in templates } ?: "en_none"
        val primary = if (de) {
            val key = "de_${ins}".takeIf { it in templates } ?: "de_public"
            fill(key, shownName, deKind, reasonText, "de")
        } else {
            fill(enTemplate, shownName, enKind, reasonText, "en")
        }
        val secondary = if (de) fill(enTemplate, shownName, enKind, reasonText, "en") else null
        val online = template("online").replace("{insurance}", template("online_$ins"))
        val subject = if (de) template("mail_subject_de") else template("mail_subject")
        return Words(primary, secondary, online, subject)
    }

    fun mailSubjectLine(words: Words): String =
        if (words.secondary != null) "${words.mailSubject} (${template("mail_subject")})" else words.mailSubject

    fun mailDraft(to: String, words: Words): MailDraft =
        MailDraft(to.trim(), words.mailSubject, words.primary)

    fun groupCode(code: String): String {
        val c = code.trim()
        return if (c.length == 12 && c.all { it.isDigit() }) c.chunked(4).joinToString(" ") else c
    }

    fun can116117(region: String, insurance: String, code: String): Boolean {
        val c = code.trim()
        return region.trim().equals("DE", true) && insurance.trim().equals("public", true) && c.length == 12 && c.all { it.isDigit() }
    }

    fun appointmentValue(day: LocalDate, time: String): String {
        val t = time.trim()
        return if (t.isEmpty()) day.toString() else "${day}T$t"
    }
}
