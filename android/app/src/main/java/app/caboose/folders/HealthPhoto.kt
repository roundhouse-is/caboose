package app.caboose.folders

/**
 * Medicines read from a paper of a health folder, as entries that wait for the person. A number read from a picture counts only when
 * the phone's own reading of the same picture holds it too; else its field stays empty and is marked to check. Pure.
 */
object HealthPhoto {
    const val STRENGTH = "strength"
    const val PER_DAY = "per_day"
    const val PACK = "pack"

    private val number = Regex("\\d+(?:[.,]\\d+)?|[½¼¾⅓⅔]")

    private fun numbers(s: String): List<String> = number.findAll(s).map { it.value.replace(',', '.') }.toList()

    /** Whether every number of [value] stands in [phone] as a number of its own, a decimal comma equal to a point. */
    fun agrees(value: String, phone: String): Boolean {
        val have = numbers(phone).toSet()
        return numbers(value).all { it in have }
    }

    /**
     * The medicine entries of [read], from the paper [paperId] of [folderId]. [phone] is the phone's own reading of the picture the words
     * came from: null when the words are the paper's own and need no second reading, empty when the phone read nothing. [links] gives
     * the links of one medicine.
     */
    fun medicines(read: HealthRead.Read, folderId: Long, paperId: Long, at: Long, phone: String?, links: (HealthRead.ReadMedicine) -> List<MedLink> = { emptyList() }): List<FolderEntry> =
        read.medicines.map { med ->
            val perDay = med.perDay?.stripTrailingZeros()?.toPlainString().orEmpty()
            val unsure = LinkedHashMap<String, String>()
            fun kept(field: String, value: String, said: String = value): String =
                if (phone == null || value.isEmpty() || agrees(said, phone)) value else { unsure[field] = said; "" }
            val strength = kept(STRENGTH, med.strength)
            val day = kept(PER_DAY, perDay, med.doseWords.ifEmpty { perDay })
            val pack = kept(PACK, med.pack.orEmpty())
            val plan = HealthOrders.encodeInfo(MedicineInfo(
                per_day = day, as_needed = med.asNeeded, pack = pack, stage = "order", links = links(med),
                prescriber = read.prescriber, written = read.date?.toString().orEmpty(), unsure = unsure,
                course = med.course.ifBlank { if (med.asNeeded) HealthOrders.COURSE_AS_NEEDED else HealthOrders.COURSE_SHORT_TERM },
                duration_days = med.durationDays?.toString().orEmpty(),
                end_date = med.endDate?.toString().orEmpty(),
                duration_quote = med.durationQuote,
            ))
            FolderEntry(folderId = folderId, kind = "medicine", value = med.name, words = strength, quote = med.quote,
                source = FolderEntry.MAIL, sourceId = paperId, at = at, doubt = FolderEntry.AWAITS, plan = plan)
        }
}
