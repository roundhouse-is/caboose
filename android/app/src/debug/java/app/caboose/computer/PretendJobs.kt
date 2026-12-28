package app.caboose.computer

/** The works of a pretend computer, one for each state that a card has, and what comes of a tap on them. All of it is invented. The iPhone app has the same. */
class PretendJobs {
    private val now = System.currentTimeMillis() / 1000
    private val photos = (1..12).map { ComputerPick("f-1", "Lake in summer/Picture $it.jpg") }
    private fun file(name: String, bytes: Long) = ComputerItem(name, name, null, bytes, now)
    private fun moves(ok: String, inside: String? = null) = ComputerWorkState.NeedsOk(ComputerOkCard(ok, ComputerDeed.Move, "photos", ComputerPlace.Folder(ComputerPlaceFolderInner("f-1", inside ?: "Photos 2026", inside)), 48, 5,
        (1..20).map { ComputerOkItem("Picture $it.jpg") }, now + 86_400))
    private fun work(id: String, kind: ComputerWorkKind, place: String, state: ComputerWorkState, tried: ComputerTried? = null) = ComputerWork(id, kind, place, now - 120, null, state, tried)

    val notes = listOf(
        JobNote("pretend-1", work = "w-going", what = job(ComputerJob.SmallerPhotos(ComputerJobSmallerPhotosInner(1600)), photos), loses = listOf("otherPictures", "motion")),
        JobNote("pretend-1", work = "w-asks", what = ComputerWhat.Sort(ComputerWhatSortInner("f-1", "Best", ComputerSortBy.Month)), folder = "Best in Photos 2026"),
        JobNote("pretend-1", work = "w-press", press = PressNote("Renew all", "library.example", "Renews the three books that you have borrowed.")),
        JobNote("pretend-1", work = "w-done", what = job(ComputerJob.SmallerPhotos(ComputerJobSmallerPhotosInner(1600)), photos.take(3)), byRule = true),
        JobNote("pretend-1", work = "w-put", what = ComputerWhat.Put(ComputerWhatPutInner("w-done", "f-1", "")), folder = "Photos 2026"),
        JobNote("pretend-1", work = "w-stopped", what = job(ComputerJob.TurnPhotos(ComputerJobTurnPhotosInner(90)), photos)),
        JobNote("pretend-1", work = "w-failed", what = job(ComputerJob.JoinPdfs(ComputerJobJoinPdfsInner("Letters")), listOf(ComputerPick("f-3", "Rent.pdf"), ComputerPick("f-3", "Müller, Café bill.pdf")))),
    )
    private fun job(job: ComputerJob, from: List<ComputerPick>) = ComputerWhat.Job(ComputerWhatJobInner(job, from))

    @Volatile var works = listOf(
        work("w-going", ComputerWorkKind.Job, "Photos 2026", ComputerWorkState.Going),
        work("w-asks", ComputerWorkKind.Sort, "Photos 2026", moves("o-1", "Best")),
        work("w-press", ComputerWorkKind.Act, "library.example", ComputerWorkState.NeedsOk(ComputerOkCard("o-2", ComputerDeed.Press, "Renew all", ComputerPlace.Website(ComputerPlaceWebsiteInner("library.example", "https://library.example/loans")), 1, null,
            listOf(ComputerOkItem("Renews the three books that you have borrowed.", "2.50 EUR")), now + 300))),
        work("w-done", ComputerWorkKind.Job, "Photos 2026", ComputerWorkState.Ended(ComputerOutcome(listOf(file("Picture 1.jpg", 410_000), file("Picture 2.jpg", 388_000), file("Müller at the lake.jpg", 402_000)), 3, emptyList(), bytesBefore = 14_200_000, leftBehind = listOf("motion")))),
        work("w-put", ComputerWorkKind.Put, "Photos 2026", ComputerWorkState.Ended(ComputerOutcome(emptyList(), 3, emptyList(), undo = "d-1"))),
        work("w-stopped", ComputerWorkKind.Job, "Photos 2026", ComputerWorkState.Stopped(ComputerWorkStateStoppedInner(true, listOf(ComputerOkItem("Picture 1.jpg")), 4, 8))),
        work("w-failed", ComputerWorkKind.Job, "Tax and insurance papers of the whole family", ComputerWorkState.Failed(ComputerFault(ComputerWhy.Damaged)), ComputerTried(2, 0, 1, listOf(ComputerNotDone(ComputerPick("f-3", "Müller, Café bill.pdf"), ComputerWhy.Damaged)))),
    )

    /** A page to sign in, and the same after the password. What was typed into it is told to nobody but a test. */
    @Volatile var secret: String? = null
    private fun page() = ComputerWebPage("p-1", "Town library", "https://library.example/login", if (secret == null) "Sign in to see your loans." else "Your loans: The Lighthouse, Winter Birds.", false, listOf(
        ComputerWebThing(1, ComputerThingKind.Field, "Library card", value = "Anna"), ComputerWebThing(2, ComputerThingKind.Password, "Password"), ComputerWebThing(3, ComputerThingKind.Button, "Sign in"), ComputerWebThing(4, ComputerThingKind.Tick, "Stay signed in", on = false)), false, false)

    private fun set(work: ComputerWork): ComputerWork { works = works.filter { it.work != work.work } + work; return work }
    private fun set(id: String, state: ComputerWorkState): ComputerCallResult {
        val work = works.firstOrNull { it.work == id } ?: return ComputerCallResult.Fault(ComputerFault(ComputerWhy.NotFound))
        set(work.copy(state = state)); return ComputerCallResult.Done
    }
    /** Null when it is about something else. */
    fun call(call: ComputerCall): ComputerCallResult? = when (call) {
        is ComputerCall.OpenWebsite, ComputerCall.LookAtPage -> ComputerCallResult.WebPage(page())
        is ComputerCall.ActOnPage -> when (val step = call.content.step) {
            is ComputerStep.Secret -> if (call.content.yes != ComputerSaidYes.Person) ComputerCallResult.Fault(ComputerFault(ComputerWhy.NotAllowed)) else { secret = step.content.text; ComputerCallResult.WebPage(page()) }
            is ComputerStep.Press -> ComputerCallResult.Work(works.first { it.work == "w-press" })
            else -> ComputerCallResult.WebPage(page())
        }
        is ComputerCall.Start -> ComputerCallResult.Work(set(work(call.content.work, ComputerWorkKind.Job, "Photos 2026", if (call.content.what is ComputerWhat.Sort) moves(RequestId.new()) else ComputerWorkState.Going)))
        is ComputerCall.Allow -> if (call.content.rule && call.content.work == "w-press") ComputerCallResult.Fault(ComputerFault(ComputerWhy.NotAllowed))
            else set(call.content.work, if (call.content.yes) ComputerWorkState.Ended(ComputerOutcome(emptyList(), 48, emptyList(), moved = 48, folders = 5, undo = "d-2")) else ComputerWorkState.Stopped(ComputerWorkStateStoppedInner(false, emptyList(), 0, 48)))
        is ComputerCall.Stop -> set(call.content.work, ComputerWorkState.Stopped(ComputerWorkStateStoppedInner(false, listOf(ComputerOkItem("Picture 1.jpg")), 7, 5)))
        is ComputerCall.Undo -> ComputerCallResult.Done
        is ComputerCall.ShowList -> if ((works.firstOrNull { it.work == call.content.work }?.state as? ComputerWorkState.NeedsOk) == null) ComputerCallResult.Tried(ComputerTried(1, 1, 0, emptyList()))
            else ComputerCallResult.Moves(ComputerMoves((1..8).map { ComputerMove("Picture $it.jpg", "June/Picture $it.jpg") }, 48, "o-1:8", (works.first { it.work == call.content.work }.state as ComputerWorkState.NeedsOk).content.ok))
        is ComputerCall.LookInto -> ComputerCallResult.Fault(ComputerFault(ComputerWhy.CallNotKnown))
        else -> null
    }
}
