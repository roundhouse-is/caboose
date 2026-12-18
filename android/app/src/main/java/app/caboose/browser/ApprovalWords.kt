package app.caboose.browser

/** Builds plain-language approval cards for browser clicks, naming the site and quoting non-secret form values. */
object ApprovalWords {
    private val secretName = Regex(
        "(?i)(passw|pass.?phrase|\\bpwd\\b|passcode|\\botp\\b|one.?time|verification|\\b2fa\\b|two.?factor|" +
            "security.?code|\\bpin([ _-]?code)?\\b|\\bcvv\\b|\\bcvc\\b|card.?(num|no\\b)|credit.?card|debit.?card|" +
            "\\biban\\b|cc-num|cc-csc|cc-exp|expir(y|ation))"
    )
    private val determiners = listOf("the ", "your ", "my ", "a ", "an ")

    fun isSecret(f: FormField): Boolean {
        if (f.secret) return true
        val type = f.type.lowercase()
        if (type == "password") return true
        if (PageTurns.secret("input", type, f.name, f.label, f.ac) != null) return true
        if (Secrets.of(f.label + " " + Secrets.words(f.name), false, dates = true) != null) return true
        return secretName.containsMatchIn(f.name + " " + f.label + " " + f.ac)
    }

    fun card(
        act: Act,
        host: String,
        buttonLabel: String,
        form: Boolean,
        fields: List<FormField> = emptyList(),
        formText: String = "",
    ): Approval {
        val site = cleanOneLine(host).replace(Regex(":\\d+$"), "").trimEnd('.')
        val onSite = if (site.isNotEmpty()) " on $site" else ""
        val btn = clip(cleanOneLine(buttonLabel), 60)
        val hasSecret = fields.any(::isSecret)
        val visible = if (form) fields.filter { !isSecret(it) && cleanOneLine(it.value).isNotEmpty() } else emptyList()

        val contentLines: List<String> = when {
            visible.size == 1 -> {
                val f = visible[0]
                listOf(formatSingleField(cleanLabel(f.label, f.name), f.value))
            }
            visible.size > 1 -> {
                val shown = visible.take(4).map { formatMultiField(cleanLabel(it.label, it.name), it.value) }
                val extra = visible.size - shown.size
                if (extra > 0) shown + "And $extra more field${if (extra == 1) "" else "s"}." else shown
            }
            form && !hasSecret -> formSummary(formText, fields, btn)?.let { listOf(it) } ?: emptyList()
            else -> emptyList()
        }

        val hasContent = contentLines.isNotEmpty()
        val press = if (btn.isNotEmpty()) listOf("Press \"$btn\".") else emptyList()
        val (question, body) = when (act) {
            Act.Send -> (if (hasContent) "Send this$onSite?" to contentLines else "Send$onSite?" to press)
            Act.Buy -> (if (hasContent) "Buy this$onSite?" to contentLines else "Buy$onSite?" to press)
            Act.Post -> (if (hasContent) "Post this$onSite?" to contentLines else "Post$onSite?" to press)
            Act.Delete -> (if (hasContent) "Delete this$onSite?" to contentLines else "Delete$onSite?" to press)
            Act.Submit -> {
                if (hasContent) "Change this$onSite?" to contentLines
                else (if (btn.isNotEmpty()) "Press \"$btn\"$onSite?" else "Change this$onSite?") to emptyList()
            }
            Act.Unsure -> {
                val q = if (btn.isNotEmpty()) "Press \"$btn\"$onSite?" else "Press this button$onSite?"
                q to contentLines
            }
        }
        val consequence = if (act == Act.Submit && !form) "This may make a change on the site." else act.consequence
        return Approval(act.tag + " - NEEDS YOUR OK", site, listOf(question) + body, consequence, act, true, question)
    }

    private fun formSummary(formText: String, fields: List<FormField>, btn: String): String? {
        val skip = buildSet {
            if (btn.isNotEmpty()) add(btn.lowercase())
            for (f in fields) {
                val raw = cleanOneLine(f.label).trimEnd(':', '*', ' ').lowercase()
                if (raw.isNotEmpty()) add(raw)
                val cleaned = cleanLabel(f.label, f.name).lowercase()
                if (cleaned.isNotEmpty()) add(cleaned)
            }
        }
        val parts = PageText.clean(formText).split(Regex("\\r?\\n"))
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotEmpty() && it.trimEnd(':', '*', ' ').lowercase() !in skip }
        if (parts.isEmpty()) return null
        return clip(parts.joinToString(" · "), 140)
    }

    private fun cleanLabel(rawLabel: String, rawName: String): String {
        val l = cleanOneLine(rawLabel).trimEnd(':', '*', ' ')
        if (l.isNotEmpty()) {
            val ident = ' ' !in l && (l.contains('_') || l.contains('-') || Regex("[a-z][A-Z]").containsMatchIn(l))
            return if (ident) Secrets.words(l) else l
        }
        val n = cleanOneLine(rawName)
        return if (n.isNotEmpty()) Secrets.words(n) else ""
    }

    private fun formatSingleField(label: String, value: String): String {
        val v = clip(cleanOneLine(value), 140)
        if (label.isBlank()) return "\"$v\""
        val low = label.lowercase()
        val head = when {
            determiners.any { low.startsWith(it) } -> label.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            label.length >= 2 && label.all { !it.isLetter() || it.isUpperCase() } -> "The $label"
            else -> "The " + label.replaceFirstChar { it.lowercase() }
        }
        return "$head: \"$v\""
    }

    private fun formatMultiField(label: String, value: String): String {
        val v = clip(cleanOneLine(value), 120)
        if (label.isBlank()) return "\"$v\""
        val head = label.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        return "$head: \"$v\""
    }

    private fun cleanOneLine(s: String): String = PageText.clean(s).replace(Regex("\\s+"), " ").trim()

    private fun clip(s: String, max: Int): String {
        if (s.length <= max) return s
        return s.take((max - 3).coerceAtLeast(1)).trimEnd() + "..."
    }
}
