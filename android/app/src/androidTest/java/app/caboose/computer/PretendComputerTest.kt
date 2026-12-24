package app.caboose.computer

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Test
import java.io.File
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** The talks with the pretend computers, see [PretendTalk]. On a device, because the key for a picked file and the lines are those of Android. The iPhone app has the same talks. */
class PretendComputerTest {
    private fun talk(name: String, contract: Int = 3, talk: PretendTalk.() -> Unit) = PretendTalk(name, contract).run { talk(); ends() }
    private fun <T> later(f: () -> T): CompletableFuture<T> = CompletableFuture.supplyAsync(f)
    private fun <T> CompletableFuture<T>.now(): T = get(30, TimeUnit.SECONDS)
    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private val done = ComputerCallResult.Done

    @Test fun connecting() = talk("connect") {
        val code = code()
        expect("connect with a wrong letter", Refusal.Code.TypeAgain, meet((if (code[0] == 'A') "B" else "A") + code.drop(1)))
        expect("connect with the code", null, meet(code))
        expect("the words to compare", 3, met.words.size)
        expect("the code once more", Refusal.Code.LookForNew, meet(code))
        expect("hello before the yes", ComputerStanding.Waiting, hello().standing)
        book = book.meets(met.computer, "p-1", typed = true).connected(met.computer, "p-1", hello(), now)
        expect("computers before the yes", 0, book.computers.size)
        val waits = later { hello(wait = 30) }
        intends("yes")
        val hello = waits.now()
        expect("hello after the yes", ComputerStanding.In, hello.standing)
        expect("the common contract", CommonContract.Use(3), ContractRules.common(ContractRules.SPEAKS, hello.contract))
        expect("what it can", setOf(ComputerCan.Chat, ComputerCan.Folders, ComputerCan.Fetch, ComputerCan.Jobs, ComputerCan.Sort, ComputerCan.LookInto), ComputerCan.read(hello.can))
        book = book.connected(met.computer, "p-1", hello, now)
        expect("computers before the words were compared", 0, book.computers.size)
        book = book.theyMatch(met.computer, "p-1", now)
        expect("computers after both", 1, book.computers.size)
        expect("introduce, with what the phone lacks", done, introduces())
        expect("who answers", ComputerDoer.Computer, state().ai.answers)
        val live = Live()
        live.until("getting ready") { Unit.takeIf { stands() is Standing.GettingReady } }
        val waiting = later { ask("q-1") }
        soon("the question") { arrived("q-1").takeIf { it > 0 } }
        expect("the same question while it waits", Refusal.Repeat.Wait, ask("q-1").refusal?.repeat)
        happens("timePasses", "seconds" to 7200)
        live.until(Standing.Ready)
        waiting.now().let { expect("the question that waited", listOf(true, true, "computer"), listOf(it.whole, it.text.isNotBlank(), it.by)) }

        expect("pause for me", done, call(ComputerCall.PauseForMe(ComputerCallPauseForMeInner(true))))
        live.until(Standing.Paused(null))
        ask("q-2").let { expect("a question during the pause", listOf(503, ComputerWhy.Paused), listOf(it.status, it.refusal?.why)) }
        expect("did it come", Refusal.Repeat.SendAgain, takeUp("q-2").refusal?.repeat)
        expect("go on", done, call(ComputerCall.PauseForMe(ComputerCallPauseForMeInner(false))))
        live.until(Standing.Ready)
        expect("the same question afterwards", true, ask("q-2").whole)

        happens("lineBreaks"); live.untilItEnds()
        expect("a broken line", true, stands(false) is Standing.Away)
        expect("hello without a line", true, runCatching { hello() }.exceptionOrNull() is IOException)
        happens("lineIsBack")
        book = book.hears(met.computer, soon("the line") { runCatching { hello() }.getOrNull() }, now)
        val again = Live(); again.until(Standing.Ready)

        intends("removePhone", "phone" to met.phone); intends("yes"); again.untilItEnds()
        val until = (hello().standing as? ComputerStanding.Removed)?.content?.until
        expect("removed at the computer", Standing.Removed(until), stands())
        expect("a question of a removed phone", ComputerWhy.Removed, ask("q-6").refusal?.why)
        intends("putBack", "phone" to met.phone)
        val back = Live(); back.until(Standing.Ready)
        expect("put back", ComputerStanding.In, hello().standing)
        expect("disconnect", done, call(ComputerCall.Disconnect))
        back.until(Standing.Removed(null))
        expect("hello afterwards", ComputerStanding.Unknown, hello().standing)
    }

    @Test fun answersWithoutTheLine() = talk("answers") {
        connects(); pace(holds = false)
        val whole = ask("q-0")
        expect("a whole answer", true, whole.whole)
        val size = whole.bytes.size
        for ((n, cut) in listOf(0, 1, 200, size / 2, size - 1, size).withIndex()) {
            cutAfter(cut)
            val part = ask("c-$n")
            val all = part + takeUp("c-$n", part.bytes.size)
            expect("cut after $cut bytes and taken up", listOf(cut, true, "computer", 1), listOf(part.bytes.size, all.bytes.contentEquals(whole.bytes), all.by, arrived("c-$n")))
        }
        expect("taken up from each 97th byte", 0, (0..size step 97).count { from -> !takeUp("c-5", from).bytes.contentEquals(whole.bytes.copyOfRange(from, size)) })
        takeUp("c-5", size).let { expect("nothing is missing", listOf(200, 0), listOf(it.status, it.bytes.size)) }
        expect("more than there is", ComputerWhy.Changed, takeUp("c-5", size + 1).refusal?.why)
        expect("asked again", Refusal.Repeat.Tell, ask("c-5").refusal?.repeat)
        expect("the sixth last one", Refusal.Repeat.Tell, takeUp("c-0").refusal?.repeat)
        expect("the phone has it all", 204, drop("c-5"))
        expect("taken up after that", Refusal.Repeat.Tell, takeUp("c-5").refusal?.repeat)
        expect("one that never came", Refusal.Repeat.SendAgain, takeUp("c-9").refusal?.repeat)

        // While it still grows.
        pace(holds = true); cutAfter(100)
        val begun = ask("g-1")
        expect("the same while it grows", Refusal.Repeat.Wait, ask("g-1").refusal?.repeat)
        pace(holds = false)
        expect("taken up while it grew", true, (begun + takeUp("g-1", begun.bytes.size)).bytes.contentEquals(whole.bytes))
        cutAfter(200)
        expect("cut without the wish to keep it", false, ask("n-1", keep = false).whole)
        expect("taken up", Refusal.Repeat.Tell, takeUp("n-1").refusal?.repeat)

        // Stop, on the phone and at the computer.
        pace(holds = true)
        var open = later { ask("s-1") }; soon("the question") { arrived("s-1").takeIf { it > 0 } }
        expect("Stop on the phone", 204, drop("s-1"))
        expect("the answer that was stopped", false, open.now().whole)
        expect("taken up after Stop", Refusal.Repeat.Tell, takeUp("s-1").refusal?.repeat)
        open = later { ask("s-2") }; stopThere()
        open.now().let { got -> expect("stopped at the computer", ComputerWhy.StoppedThere, got.refusal?.why ?: takeUp("s-2", got.bytes.size).refusal?.why) }
    }

    @Test fun sideCalls() = talk("side") {
        meet(code()); intends("yes"); paired(hello(30)); introduces()
        for (purpose in listOf("small", "warm")) ask("e-$purpose", purpose = purpose).let { expect("$purpose while the AI gets ready", listOf(503, ComputerWhy.GettingReady), listOf(it.status, it.refusal?.why)) }
        happens("timePasses", "seconds" to 7200); intends("no")
        val live = Live(); live.until(Standing.Ready)
        ask("t-1", purpose = "small").let { expect("a title", listOf(200, true, true), listOf(it.status, it.whole, "title" in it.text.lowercase())) }
        expect("read ahead", 200, ask("t-2", purpose = "warm").status)
        expect("a planned task", true, ask("t-3", purpose = "task").whole)
        pace(holds = true)
        val works = later { ask("t-4") }; soon("the question") { arrived("t-4").takeIf { it > 0 } }
        val warm = later { ask("t-5", purpose = "warm") }
        live.until("the turn of the reading ahead") { live.turns.firstOrNull { it.request == "t-5" } }
        val waits = later { ask("t-6") }
        warm.now().let { expect("read ahead when a question has to wait", listOf(429, ComputerWhy.TooMany), listOf(it.status, it.refusal?.why)) }
        pace(holds = false)
        expect("the two questions", listOf(true, true), listOf(works.now().whole, waits.now().whole))
        expect("an id in capitals", 400, ask("T-7").status)
    }

    @Test fun folders() = talk("folders") {
        connects()
        val live = Live()
        expect("add a folder", ComputerCallResult.AtTheComputer, call(ComputerCall.AddFolder))
        // The page of the new phone is still open there. One thing after the other.
        intends("yes"); stepIs("confirm"); intends("yes")
        val folder = live.until("the folder") { known().state?.folders?.firstOrNull() }
        expect("the folder", listOf("House papers", 214), listOf(folder.name, folder.files))
        fun page(find: String?, after: String?) = (call(ComputerCall.List(ComputerList(folder.folder, "", find, after))) as ComputerCallResult.Page).content
        val first = page("bill", null)
        val rest = page("bill", first.more)
        expect("bills, two pages", listOf(200, 11, null, 211), listOf(first.items.size, rest.items.size, rest.more, (first.items + rest.items).map { it.path }.toSet().size))
        fun open(path: String, folder: String) = call(ComputerCall.Open(ComputerCallOpenInner(folder, path)))
        fun parcel(id: String, range: String? = null) = got(inside("$contract/${ContractRules.parcelPath(id)}").apply { range?.let { header("Range", "bytes=$it") } })
        val parcel = (open("Meter readings.txt", folder.folder) as ComputerCallResult.Parcel).content
        val bytes = parcel(parcel.parcel).bytes
        expect("a file", listOf(parcel.bytes, parcel.sha256), listOf(bytes.size.toLong(), sha256(bytes)))
        expect("the same file in two parts", parcel.sha256, sha256(parcel(parcel.parcel, "0-99").bytes + parcel(parcel.parcel, "100-").bytes))
        expect("the phone has it", 204, got(inside("$contract/${ContractRules.parcelPath(parcel.parcel)}").delete()).status)
        expect("the parcel after that", 404, parcel(parcel.parcel).status)
        val zip = (open("2025", folder.folder) as ComputerCallResult.Parcel).content
        parcel(zip.parcel).bytes.let { expect("a folder as a zip", listOf("2025.zip", zip.sha256), listOf(zip.name, sha256(it))) }
        for (path in listOf("../a", "/etc/hosts", "No such.pdf")) expect("open $path", ComputerWhy.NotFound, why(open(path, folder.folder)))

        for (n in 0..200) folders("fileIsAdded", "folder" to "own", "path" to "Open/%03d.txt".format(n), "bytes" to 100)
        for (n in 0..200) folders("fileIsHeld", "path" to "Open/%03d.txt".format(n), "yes" to true)
        (call(ComputerCall.EmptyOwnFolder) as? ComputerCallResult.Page)?.content.let { expect("empty the own folder, 201 are held", listOf(200, true), listOf(it?.items?.size, it?.more != null)) }
        for (n in 0..199) folders("fileIsHeld", "path" to "Open/%03d.txt".format(n), "yes" to false)
        fun delete() = call(ComputerCall.DeleteOwn(ComputerCallDeleteOwnInner(listOf("Open"))))
        (delete() as? ComputerCallResult.Page)?.content.let { expect("delete them, one is held", listOf("Open/200.txt"), it?.items?.map { i -> i.path }) }
        folders("fileIsHeld", "path" to "Open/200.txt", "yes" to false)
        expect("delete the rest", done, delete())
        expect("remove the folder", done, call(ComputerCall.RemoveFolder(ComputerCallRemoveFolderInner(folder.folder))))
        live.until("no folder") { Unit.takeIf { known().state?.folders?.isEmpty() == true } }
        expect("its zip", 404, parcel(zip.parcel).status)
    }

    /** The key is one of the Android Keystore. It has no lock here, because the emulator has none. */
    @Test fun fetching() = talk("fetch") {
        fun key(name: String) = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").run {
            initialize(KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_SIGN).setDigests(KeyProperties.DIGEST_SHA256).setKeySize(256).build()); generateKeyPair()
        }
        val keys = listOf("talk-pick", "talk-other").map(::key)
        try {
            connects()
            expect("introduce the key", done, introduces(Base64.getEncoder().encodeToString(keys[0].public.encoded)))
            val live = Live()
            fun find(vararg words: String) = call(ComputerCall.Find(ComputerFind(words.toList())))
            val found = (find("contract") as ComputerCallResult.Found).content
            expect("find the contract", listOf("Rent increase.pdf", "Rental contract 2024.pdf"), found.files.map { it.name })
            fun proof(file: String, key: Int = 0) = Signature.getInstance("SHA256withECDSA").run {
                initSign(keys[key].private); update(ContractRules.pickText(met.computer, found.list, file)!!.toByteArray()); Base64.getEncoder().encodeToString(sign())
            }
            fun take(file: String, proof: String, list: String = found.list) = call(ComputerCall.Take(ComputerTake(list, file, proof)))
            val (file, other) = found.files.map { it.file }
            expect("a signature for another file", ComputerWhy.PickNotProved, why(take(file, proof(other))))
            expect("a signature of another key", ComputerWhy.PickNotProved, why(take(file, proof(file, 1))))
            expect("no signature", ComputerWhy.PickNotProved, why(take(file, "")))
            expect("a list that never was", ComputerWhy.Expired, why(take(file, proof(file), "l-1-999")))
            val signed = proof(file)
            val parcel = (take(file, signed) as? ComputerCallResult.Parcel)?.content
            expect("the picked file", "Rent increase.pdf", parcel?.name)
            fun bytes() = got(inside("$contract/${parcel?.let { ContractRules.parcelPath(it.parcel) }}"))
            expect("its bytes", parcel?.sha256, sha256(bytes().bytes))
            expect("the same signature again", ComputerWhy.PickNotProved, why(take(file, signed)))
            intends("setFetch", "phone" to met.phone, "on" to false)
            live.until("no fetching") { Unit.takeIf { (known().state?.you?.may as? ComputerMay.OwnThings)?.content?.fetch == false } }
            expect("the file after fetching was switched off", 404, bytes().status)
            expect("find after that", ComputerWhy.NotAllowed, why(find("contract")))
        } finally { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.run { deleteEntry("talk-pick"); deleteEntry("talk-other") } }
    }

    private val sort = ComputerWhat.Sort(ComputerWhatSortInner("f-1", ComputerSortBy.Day))
    private fun PretendTalk.hasPhotos(count: Int) { connects(); pace(holds = false); folders("folderIsAdded", "name" to "Holiday", "photos" to count) }
    private fun keep(name: String) = File(InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir, "talk-$name.json").also { it.delete() }

    @Test fun cardsAndUndo() = talk("cards") {
        hasPhotos(5)
        val file = keep("cards"); val keep = ComputerKeep(file); val live = Live()
        start("w-1", sort)
        var card = live.card("w-1")
        expect("the card of a sort", listOf(ComputerDeed.Move, 5, 5), listOf(card.deed, card.count, card.items.size))
        (list("w-1") as? ComputerCallResult.Moves)?.content.let { expect("everything behind the card", listOf(5, "IMG_0001.jpg"), listOf(it?.count, it?.moves?.firstOrNull()?.from)) }
        // Auto mode. The folder changes each time between the card and the work.
        val cards = mutableListOf(card)
        while (WorkRules.byItself(keep[met.computer, "w-1"]?.cards.orEmpty(), card.ok)) {
            adds("New ${cards.size}.jpg")
            keep.change(met.computer, "w-1", now) { it.copy(cards = it.cards + AnsweredCard(card.ok, true)) }
            expect("yes by itself to card ${cards.size}", done, allow("w-1", card.ok, yes = true, rule = true))
            card = live.card("w-1", cards.map { it.ok }.toSet()); cards += card
        }
        expect("cards of the same work until the person is asked", listOf(4, listOf(5, 6, 7, 8), 1), listOf(cards.size, cards.map { it.count }, state().works.size))
        expect("the same yes to the card before", done, allow("w-1", cards[2].ok, yes = true, rule = true))
        // The contract has no word for this. The computer of c780ae5 knows only the newest answer and says `changed`.
        expect("the same yes to the first card", done, allow("w-1", cards[0].ok, yes = true, rule = true))
        expect("a no to the first card", ComputerWhy.Changed, why(allow("w-1", cards[0].ok, yes = false, rule = false)))
        expect("the yes of the person", done, allow("w-1", card.ok, yes = true, rule = false))
        val end = (live.over("w-1").state as? ComputerWorkState.Ended)?.content
        expect("the end", 8, end?.moved)
        val did = live.did("w-1")
        expect("its line in the record", listOf(8, true, end?.undo), listOf(did.count, did.afterOk, did.did))
        expect("Undo is offered", true, WorkRules.mayUndo(did, state().works, now = did.undoUntil!! - 1))
        expect("Undo", done, undo(did.did))
        expect("Undo once more", done, undo(did.did))

        start("w-2", sort); card = live.card("w-2")
        val to = (list("w-2") as ComputerCallResult.Moves).content.moves[0].to
        allow("w-2", card.ok, yes = true, rule = false); live.over("w-2")
        folders("fileIsTakenAway", "folder" to "f-1", "path" to to)
        (undo(live.did("w-2").did) as? ComputerCallResult.Moves)?.content.let { expect("Undo when one is gone", listOf(1, to), listOf(it?.count, it?.moves?.firstOrNull()?.from)) }
        start("w-3", sort); allow("w-3", live.card("w-3").ok, yes = false, rule = false)
        expect("a no", 0, (live.over("w-3").state as? ComputerWorkState.Ended)?.content?.moved)
        start("w-4", sort); allow("w-4", live.card("w-4").ok, yes = true, rule = false); live.over("w-4")
        val late = live.did("w-4").did
        happens("timePasses", "seconds" to 604_800)
        expect("Undo after seven days", ComputerWhy.Expired, why(undo(late)))
        expect("what came of the first Undo", done, undo(did.did))
        file.delete()
    }

    @Test fun jobs() = talk("jobs") {
        hasPhotos(48)
        val live = Live()
        breaks("IMG_0007.jpg", "damaged"); breaks("IMG_0009.jpg", "tookTooLong")
        start("w-1", smaller(photos(1, 48)))
        var work = live.over("w-1")
        expect("48 photos, one damaged and one too slow", listOf(46, 48, 46, 2), listOf((work.state as? ComputerWorkState.Ended)?.content?.count, work.tried?.asked, work.tried?.worked, work.tried?.failed))
        expect("which, and why", listOf("IMG_0007.jpg The file is damaged.", "IMG_0009.jpg It took too long."), work.tried?.files?.map { "${it.file.path} ${ComputerWords.notDone(it.why)}" })
        expect("the record", 46, live.did("w-1").count)
        val again = WorkRules.toTryAgain(work)
        expect("Try these again", photos(9), again)
        breaks("IMG_0009.jpg", null); start("w-2", smaller(again))
        expect("the second try", listOf(1, 0), live.over("w-2").tried?.let { listOf(it.worked, it.failed) })
        expect("the list when all worked", ComputerWhy.NotFound, why(list("w-2")))

        adds("Film.mov"); folders("fileIsTakenAway", "folder" to "f-1", "path" to "IMG_0002.jpg")
        start("w-3", smaller(photos(1, 3) + picks("Film.mov") + photos(1)))
        work = live.over("w-3")
        expect("a film, a photo that is gone, one twice", listOf(4, listOf("IMG_0002.jpg" to ComputerWhy.Changed, "Film.mov" to ComputerWhy.NotThisKind)), listOf(work.tried?.asked, work.tried?.files?.map { it.file.path to it.why }))

        breaks("IMG_0005.jpg", "failed")
        start("w-4", ComputerWhatJobInner(ComputerJob.Zip(ComputerJobZipInner("All")), photos(4, 7)))
        work = live.over("w-4")
        expect("a zip without a file that cannot be read", listOf(1, 3, listOf("IMG_0005.jpg")), listOf((work.state as? ComputerWorkState.Ended)?.content?.count, work.tried?.worked, work.tried?.files?.map { it.file.path }))

        start("w-5", ComputerWhat.Put(ComputerWhatPutInner("w-2", "f-1", "Small")))
        val card = live.card("w-5")
        expect("the card for putting it into the folder", listOf(ComputerDeed.Put, 1, "Small"), listOf(card.deed, card.count, (card.place as? ComputerPlace.Folder)?.content?.inside))
        folders("diskIsFull", "yes" to true); allow("w-5", card.ok, yes = true, rule = false)
        work = live.over("w-5")
        expect("a full disk", listOf(ComputerWhy.DiskFull, "There is no room at the computer."), (work.state as? ComputerWorkState.Failed)?.content?.why.let { listOf(it, it?.let(ComputerWords::notDone)) })
    }

    /** None of 450 works, and the app ends between two pages. What it knew is gone but for its file, and the computer still has the list. */
    @Test fun aLongListAndAnAppThatEnds() = talk("lists") {
        hasPhotos(450)
        for (p in photos(1, 450)) breaks(p.path, "locked")
        val file = keep("lists"); var live = Live()
        start("w-1", smaller(photos(1, 450)))
        val shown = live.over("w-1")
        expect("a job of which none works", listOf(ComputerWhy.Locked, 0, 450, 200), listOf((shown.state as? ComputerWorkState.Failed)?.content?.why, shown.tried?.worked, shown.tried?.failed, shown.tried?.files?.size))
        live.until("the news of its end") { live.news.filterIsInstance<ComputerNews.WorkEnded>().firstOrNull() }
        val newest = known().ends.keys.max()
        book = book.shown(met.computer, newest)
        fun ends(list: (String, String?) -> ComputerCallResult) = WorkEnds(ComputerKeep(file).of(met.computer), { now }, { state().works }) { work, after -> list(work, after) }
        val died = runCatching { runBlocking { ends { work, after -> if (after == "400") throw CancellationException("the app ends") else list(work, after) }.fetch("w-1", work("w-1")) } }
        expect("the app ends after the second page", listOf(true, 400, false), listOf(died.isFailure, ComputerKeep(file)[met.computer, "w-1"]?.tried?.files?.size, ComputerKeep(file)[met.computer, "w-1"]?.whole))
        expect("may it say seen", true, known().seen < newest)
        expect("seen, as far as it may", done, seen(known().seen))
        expect("the list after that", 200, (list("w-1") as? ComputerCallResult.Tried)?.content?.files?.size)

        // The app starts again.
        book = ComputerBook(); paired(hello())
        live = Live()
        live.until("the news again") { live.news.filterIsInstance<ComputerNews.WorkEnded>().firstOrNull() }
        book = book.shown(met.computer, newest)
        val asked = mutableListOf<String?>()
        if (runBlocking { ends { work, after -> asked += after; list(work, after) }.fetch("w-1", work("w-1")) } == EndOf.Here) book = book.stored(met.computer, "w-1")
        val kept = ComputerKeep(file)[met.computer, "w-1"]
        expect("only the last page was asked for", listOf<String?>("400"), asked)
        expect("all pages are on the phone", photos(1, 450), kept?.end?.tried?.files?.map { it.file })
        expect("now it may", newest, known().seen)
        expect("seen", done, seen(known().seen))
        expect("the state has no such work any more", 0, state().works.size)
        // The live line should say every change. The one of c780ae5 says nothing here.
        expect("the live line says so too", true, runCatching { live.until("a new state") { Unit.takeIf { work("w-1") == null } } }.isSuccess)
        expect("the list is gone there", ComputerWhy.NotFound, why(list("w-1")))
        expect("the same work again", ComputerWhy.Expired, why(start("w-1", smaller(photos(1, 450)))))
        file.delete()
    }

    @Test fun joining() = talk("joins") {
        hasPhotos(1)
        val live = Live()
        fun join(vararg paths: String) = ComputerWhatJobInner(ComputerJob.JoinPdfs(ComputerJobJoinPdfsInner("All")), picks(*paths))
        for (path in listOf("One.pdf", "Two.pdf", "Three.pdf")) adds(path)
        breaks("Two.pdf", "locked")
        val job = join("One.pdf", "Two.pdf", "IMG_0001.jpg", "Three.pdf")
        start("w-1", job)
        var work = live.over("w-1")
        expect("four files, two in the way", listOf(true, 4, 0, 2), listOf(work.state is ComputerWorkState.Failed, work.tried?.asked, work.tried?.worked, work.tried?.failed))
        expect("which", listOf("Two.pdf" to ComputerWhy.Locked, "IMG_0001.jpg" to ComputerWhy.NotThisKind), work.tried?.files?.map { it.file.path to it.why })
        expect("nothing was made", emptyList<String>(), own().map { it.path })
        val fine = WorkRules.withoutThoseInTheWay(work, job)
        expect("Start without them", picks("One.pdf", "Three.pdf"), fine)
        start("w-2", job.copy(from = fine)); work = live.over("w-2")
        val end = (work.state as? ComputerWorkState.Ended)?.content
        expect("one PDF of the others", listOf(1, 2, listOf("All.pdf")), listOf(end?.count, work.tried?.worked, own().map { it.path }))
        expect("what it has lost", setOf(LeftBehind.Chapters, LeftBehind.FormFields), LeftBehind.read(end?.leftBehind))
        start("w-3", join("One.pdf", "One.pdf"))
        expect("one PDF twice", 2, live.over("w-3").tried?.asked)
        breaks("Three.pdf", "hiddenLayers"); start("w-4", join("One.pdf", "Three.pdf"))
        expect("switched off layers", ComputerWhy.HiddenLayers, (live.over("w-4").state as? ComputerWorkState.Failed)?.content?.why)
    }

    @Test fun looking() = talk("looks") {
        hasPhotos(1)
        val join = ComputerJob.JoinPdfs(ComputerJobJoinPdfsInner("All"))
        val answers = mutableListOf<ComputerCallResult>()
        val ahead = LookAhead { call -> call(call).also { synchronized(answers) { answers += it } } }
        fun look(vararg paths: String, job: ComputerJob = join) = runBlocking { ahead.into(ComputerWhatJobInner(job, picks(*paths)), state().can) }
        fun has(path: String, vararg parts: String) = folders("fileHas", "folder" to "f-1", "path" to path, "parts" to parts.toList())
        for (path in listOf("Plain.pdf", "Usual.pdf", "Signed.pdf", "Locked.pdf")) adds(path)
        has("Plain.pdf"); has("Signed.pdf", "signatures"); breaks("Locked.pdf", "locked")
        val usual = BeforeStart.WillLose(setOf(LeftBehind.Chapters, LeftBehind.FormFields)); val signed = BeforeStart.WillLose(setOf(LeftBehind.Signatures))
        expect("three PDFs that can be read", listOf(usual, BeforeStart.NothingIsLost, signed), look("Usual.pdf", "Plain.pdf", "Signed.pdf"))
        expect("three in the way", listOf(ComputerWhy.Locked, ComputerWhy.NotThisKind, ComputerWhy.Changed).map { BeforeStart.InTheWay(it) }, look("Locked.pdf", "IMG_0001.jpg", "Gone.pdf"))
        folders("fileIsAdded", "folder" to "f-1", "path" to "Large.pdf", "bytes" to 2_000_000_000)
        expect("no time for a large one and those behind it", listOf(usual, BeforeStart.NotKnown, BeforeStart.NotKnown), look("Usual.pdf", "Large.pdf", "Locked.pdf"))
        expect("the same PDF twice, to split", listOf(usual, usual), look("Usual.pdf", "Usual.pdf", job = ComputerJob.SplitPdf(ComputerJobSplitPdfInner(listOf("1")))))
        expect("a look changes and keeps nothing", listOf(0, 0), listOf(state().works.size, own().size))
        fun raw(folder: String, count: Int) = call(ComputerCall.LookInto(ComputerCallLookIntoInner(join, List(count) { ComputerPick(folder, "Plain.pdf") })))
        expect("a folder that is not there", ComputerWhy.NotFound, why(raw("f-99", 1)))
        expect("501 files", ComputerWhy.TooMany, why(raw("f-1", 501)))

        // A second look while the first one runs.
        pace(holds = true)
        answers.clear()
        val first = later { look("Usual.pdf") }; atAFile()
        val second = later { look("Signed.pdf") }
        expect("the first of two looks", null, first.now())
        expect("what the computer said to it", ComputerWhy.Expired, why(synchronized(answers) { answers[0] }))
        pace(holds = false)
        expect("the second of two looks", listOf(signed), second.now())

        // A slow look, and a start that does not wait for it.
        pace(holds = true)
        val slow = later { look("Plain.pdf") }; atAFile()
        val live = Live()
        expect("a start beside a look", true, start("w-1", ComputerWhatJobInner(join, picks("Signed.pdf"))) is ComputerCallResult.Work)
        expect("the slow look is still open", false, slow.isDone)
        pace(holds = false)
        expect("a slow look", listOf(BeforeStart.NothingIsLost), slow.now())
        expect("the work says the same as the look", setOf(LeftBehind.Signatures), LeftBehind.read((live.over("w-1").state as? ComputerWorkState.Ended)?.content?.leftBehind))
        pace(holds = true)
        val paused = later { look("Plain.pdf") }; atAFile(); intends("pause", "length" to "hour")
        expect("a pause during a look", listOf(BeforeStart.NotKnown), paused.now())
        intends("goOn"); pace(holds = false)

        // The new reasons, in a work.
        adds("Empty.zip"); adds("Full.zip"); breaks("Empty.zip", "nothingInside"); breaks("Full.zip", "tooMany")
        start("w-2", ComputerWhatJobInner(ComputerJob.Unzip, picks("Empty.zip", "Full.zip")))
        val work = live.over("w-2")
        expect("two zips that give nothing", listOf("There is no file in it.", "There are too many files in it."), work.tried?.files?.map { ComputerWords.notDone(it.why) })
        breaks("Plain.pdf", "noSuchPages"); start("w-3", ComputerWhatJobInner(ComputerJob.SplitPdf(ComputerJobSplitPdfInner(listOf("9"))), picks("Plain.pdf")))
        val split = live.over("w-3")
        expect("pages that are not there", listOf("It does not have all of these pages."), split.tried?.files?.map { ComputerWords.notDone(it.why) })
        expect("Try these again", emptyList<ComputerPick>(), WorkRules.toTryAgain(work) + WorkRules.toTryAgain(split))
    }

    @Test fun stopping() = talk("stops") {
        hasPhotos(5)
        val live = Live()
        start("w-1", sort)
        val card = live.card("w-1")
        pace(holds = true); allow("w-1", card.ok, yes = true, rule = false); atAFile()
        expect("stop in the middle of a move", done, stop("w-1"))
        var stopped = live.until("the stop") { (work("w-1")?.state as? ComputerWorkState.Stopped)?.content }
        expect("it is ending", listOf(true, 0, 5, false), listOf(stopped.ending, stopped.count, stopped.open, WorkRules.isOver(work("w-1")!!)))
        expect("the same folder while it is ending", ComputerWhy.Busy, why(start("w-2", sort)))
        pace(holds = false)
        stopped = (live.over("w-1").state as ComputerWorkState.Stopped).content
        expect("the last file has arrived", listOf(null, 1, 4), listOf(stopped.ending, stopped.count, stopped.open))
        val did = live.did("w-1")
        expect("Undo is offered", true, WorkRules.mayUndo(did, known().state!!.works, did.undoUntil!! - 1))
        expect("Undo", done, undo(did.did))
        expect("the refused work once more", true, start("w-2", sort) is ComputerCallResult.Work)
        allow("w-2", live.card("w-2").ok, yes = false, rule = false); live.over("w-2")

        // One did not work, one is done, one is under way.
        breaks("IMG_0001.jpg", "damaged"); pace(holds = true)
        val job = smaller(photos(1, 5))
        start("w-3", job); atAFile()
        repeat(2) { endsOneFile(); pace(holds = true); intends("goOn"); atAFile() }
        stop("w-3")
        val work = live.over("w-3")
        stopped = (work.state as ComputerWorkState.Stopped).content
        expect("a job stopped in its third photo", listOf(1, 3, 5, 1, 1), listOf(stopped.count, stopped.open) + work.tried.let { listOf(it?.asked, it?.worked, it?.failed) })
        val open = WorkRules.toGoOn(work, job)
        expect("Go on takes only what was never tried", photos(3, 5), open)
        pace(holds = false); start("w-4", job.copy(from = open))
        expect("the rest", 3, (live.over("w-4").state as? ComputerWorkState.Ended)?.content?.count)
        expect("no photo was made twice", 4, ownFiles())

        // A PDF of which one part is there, stopped at the computer.
        adds("Book.pdf"); pace(holds = true)
        val split = ComputerWhatJobInner(ComputerJob.SplitPdf(ComputerJobSplitPdfInner((1..8).map { "$it" })), picks("Book.pdf"))
        start("w-5", split); atAFile()
        endsOneFile(); expect("one part is there", 5, ownFiles())
        pace(holds = true); intends("goOn"); atAFile()
        stopThere()
        val half = live.over("w-5")
        stopped = (half.state as ComputerWorkState.Stopped).content
        expect("a split stopped at the computer", listOf(true, 0, 1), listOf(stopped.there, stopped.count, stopped.open))
        expect("no part of it stays", 4, ownFiles())
        expect("Go on takes the whole PDF", picks("Book.pdf"), WorkRules.toGoOn(half, split))
    }

    @Test fun wrongCodes() = talk("codes") {
        val right = code()
        expect("five wrong codes", List(5) { Refusal.Code.TypeAgain }, List(5) { meet("222222222222") })
        expect("the right one after that", Refusal.Code.AskForNew, meet(right))
        stepIs("tooManyTries"); intends("yes")
        val new = shownCode()
        expect("the old one", Refusal.Code.LookForNew, meet(right))
        expect("the new one", null, meet(new))
    }

    /** This phone in the words of the older contracts, at a computer of today. */
    @Test fun anOlderPhone() = talk("older") {
        hasPhotos(5)
        breaks("IMG_0002.jpg", "damaged")
        for (older in 1..2) {
            contract = older
            val live = Live()
            start("j-$older", smaller(photos(1, 5)))
            val work = live.over("j-$older")
            expect("contract $older: one of 5 damaged", listOf(ComputerWhy.Failed, null), listOf((work.state as? ComputerWorkState.Failed)?.content?.why, work.tried))
            expect("contract $older: the list", ComputerWhy.NotFound, why(list("j-$older")))
            expect("contract $older: how much was done", 4, live.did("j-$older").count)
            val keep = keep("older-$older")
            expect("contract $older: the end is whole at once", EndOf.Here, runBlocking { WorkEnds(ComputerKeep(keep).of(met.computer), { now }, { error("asked") }) { _, _ -> error("asked") }.fetch("j-$older", work) })
            keep.delete()
            start("s-$older", sort); val card = live.card("s-$older")
            pace(holds = true); allow("s-$older", card.ok, yes = true, rule = false); atAFile(); stop("s-$older")
            val stopped = live.until("the stop") { (work("s-$older")?.state as? ComputerWorkState.Stopped)?.content }
            expect("contract $older: stopped", null, stopped.ending)
            expect("contract $older: the same folder at once", ComputerWhy.Changed, why(start("a-$older", sort)))
            pace(holds = false)
            expect("contract $older: Undo", done, undo(live.did("s-$older").did))
        }
    }

    @Test fun nobodyTurnedItsAiOn() = talk("nobody") {
        happens("hotspot")
        meet(code()); intends("yes"); paired(hello(30)); introduces()
        expect("the AI", ComputerAiState.NotTurnedOn, state().ai.state)
        val live = Live(); live.until(Standing.NoAi)
        expect("who answers instead", Standing.Question.OwnAi, stands().question)
        ask("q-1").let { expect("a question all the same", listOf(409, ComputerWhy.Nobody), listOf(it.status, it.refusal?.why)) }
        contract = 1
        expect("the AI in contract 1", ComputerAiState.Nobody, state().ai.state)
    }

    /** Real older programs, and this phone as it is. */
    @Test fun aComputerWithContract1() = talk("contract1") { anOlderComputer(1) }
    @Test fun aComputerWithContract2() = talk("contract2") {
        anOlderComputer(2)
        pace(holds = false); folders("folderIsAdded", "name" to "Holiday", "photos" to 5)
        val live = Live(); val job = smaller(photos(1, 5))
        val looks = runBlocking { LookAhead { error("asked") }.into(ComputerWhatJobInner(ComputerJob.JoinPdfs(ComputerJobJoinPdfsInner("All")), picks("One.pdf")), state().can) }
        expect("a look, without asking", listOf(BeforeStart.NotKnown), looks)
        start("w-1", job)
        expect("five photos", listOf(5, null), live.over("w-1").let { listOf((it.state as? ComputerWorkState.Ended)?.content?.count, it.tried) })
        pace(holds = true); start("w-2", job); live.until("the work") { work("w-2")?.takeIf { it.state == ComputerWorkState.Going } }; stop("w-2"); pace(holds = false)
        val work = live.over("w-2"); val stopped = (work.state as ComputerWorkState.Stopped).content
        expect("Go on only when nothing was tried", if (stopped.open == 5) 5 else 0, WorkRules.toGoOn(work, job).size)
        start("w-3", sort); allow("w-3", live.card("w-3").ok, yes = true, rule = false)
        expect("a sort", 5, (live.over("w-3").state as? ComputerWorkState.Ended)?.content?.moved)
        expect("Undo", done, undo(live.did("w-3").did))
    }

    private fun PretendTalk.anOlderComputer(number: Int) {
        meet(code()); intends("yes")
        val hello = hello(30)
        val common = ContractRules.common(ContractRules.SPEAKS, hello.contract)
        expect("the common contract", CommonContract.Use(number), common)
        contract = (common as CommonContract.Use).number
        paired(hello)
        expect("introduce with words it may not know", done, introduces())
        happens("timePasses", "seconds" to 7200); intends("no")
        val live = Live(); live.until(Standing.Ready)
        ask("q-1").let { expect("a question", listOf(true, "computer"), listOf(it.whole, it.by)) }
        expect("the same question again", Refusal.Repeat.Tell, ask("q-1").refusal?.repeat)
        expect("pause for me", done, call(ComputerCall.PauseForMe(ComputerCallPauseForMeInner(true)))); live.until(Standing.Paused(null))
        expect("go on", done, call(ComputerCall.PauseForMe(ComputerCallPauseForMeInner(false)))); live.until(Standing.Ready)
    }
}
