package app.caboose.ui

/** How long a step took, as "1.4 s". Null when that is too short to be worth a word. */
internal fun took(ms: Long): String? = if (ms < 100) null else "%.1f s".format(java.util.Locale.ROOT, ms / 1000f)
