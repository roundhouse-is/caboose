package app.caboose.computer

/** Which contract number both sides use, or who has to update first. */
sealed interface CommonContract {
    data class Use(val number: Int) : CommonContract
    data class Update(val who: ComputerWhy) : CommonContract
}

/** What the contract asks of the phone beside its types. The iPhone app has the same rules, held by the vectors in `computer/`. */
object ContractRules {
    /** What this app speaks. */
    val SPEAKS = ComputerVersions(oldest = 1, newest = 3)

    private const val LETTERS = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"

    /** The 12 letters and digits of a code as somebody typed it, or null. Only a to z are made large: a sharp s would become two letters. */
    fun typedCode(typed: String): String? = typed.filterNot { it.isWhitespace() || it == '-' }
        .map { if (it in 'a'..'z') it - 32 else it }.joinToString("")
        .takeIf { code -> code.length == 12 && code.all { it in LETTERS } }

    /** The highest number that both speak. */
    fun common(phone: ComputerVersions, computer: ComputerVersions): CommonContract = when {
        phone.newest < computer.oldest -> CommonContract.Update(ComputerWhy.UpdatePhone)
        computer.newest < phone.oldest -> CommonContract.Update(ComputerWhy.UpdateComputer)
        else -> CommonContract.Use(minOf(phone.newest, computer.newest))
    }

    /**
     * False when an AI was switched off, and [state] shows that it is on again. The page asks this for each piece of news that the person has not
     * seen. An older state cannot say it, and a missing one neither. For the computer's own AI the state has a word of its own, whoever answers
     * in the meantime. A service that is on stands among the services.
     */
    fun isStillNews(news: ComputerNumbered, state: ComputerState?): Boolean {
        val off = (news.news as? ComputerNews.SwitchedOff)?.content ?: return true
        if (state == null || state.news < news.n) return true
        if (off.service != null) return state.services.none { it.service == off.service }
        return state.ai.ownIsSwitchedOff
    }

    /** What the phone signs when the person picked a file. Null when an id has another form: it could move a mark to another place. */
    fun pickText(computer: ComputerId, list: ComputerId, file: ComputerId) =
        if (listOf(computer, list, file).all(RequestId::fits)) "caboose-pick-1|$computer|$list|$file" else null

    /** Where an answer or a file is fetched, below the number of the contract. Null when the id has another form and could lead elsewhere. */
    fun answerPath(request: ComputerId) = if (RequestId.fits(request)) "answer/$request" else null
    fun parcelPath(parcel: ComputerId) = if (RequestId.fits(parcel)) "parcel/$parcel" else null
}

/** The computer's own AI is switched off for this phone, whoever answers in the meantime. */
internal val ComputerAi.ownIsSwitchedOff get() = computerSwitchedOff == true
