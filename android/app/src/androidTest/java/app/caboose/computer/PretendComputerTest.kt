package app.caboose.computer

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.ModelServer
import app.caboose.net.ChatEvent
import app.caboose.net.Rh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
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
        expect("the AI before somebody switched it on", ComputerAiState.NotTurnedOn, state().ai.state)
        switches(true)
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

    /** What the chat does when the line breaks: the door counts how often each question came. */
    @Test fun aChatAsksOnce() = talk("chats") {
        connects(); pace(holds = false)
        val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "chat-talk").apply { deleteRecursively() }
        val store = ComputerStore(folder); store.connected(met.computer, store.meets(met.computer, met.key, typed = false), hello(), now)
        val bodies = mutableListOf<String>(); val ids = mutableListOf<String>(); val line = line()
        val counts = object : ComputerLine by line {
            override suspend fun question(contract: Int, id: ComputerId, body: String?, from: Long, use: AskFor, take: suspend (ByteArray) -> Unit): Boolean? { if (body != null) { ids += id; bodies += body }; return line.question(contract, id, body, from, use, take) }
        }
        val desk = ComputerDesk(store, met.computer, { _, _ -> counts }) { now }; ComputerAsServer.desk = { desk }
        val rh = Rh(ModelServer("computer-1", ComputerAsServer.url(met.computer), "Studio"))
        val messages = buildJsonArray { addJsonObject { put("role", "user"); put("content", "Pack for three rainy days in March") } }
        fun said() = runBlocking { StringBuilder().also { s -> rh.chat("answers", messages, null, "chat-1") { if (it is ChatEvent.Delta) s.append(it.text) } }.toString() }
        try {
            val whole = said(); expect("a whole answer", true, whole.length > 20); val size = ask("size").bytes.size
            for (cut in listOf(0, 1, 60, 200, size / 2, size - 1)) { cutAfter(cut); expect("cut after $cut of $size bytes", listOf(whole, 1), listOf(said(), arrived(ids.last()))) }
            expect("an id for each question", ids.size, ids.toSet().size); expect("the same beginning", 1, bodies.toSet().size)
        } finally { ComputerAsServer.desk = { null }; folder.deleteRecursively() }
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

        // A slow line: each try brings only a piece.
        cutAfter(100)
        var here = ask("f-1"); val asked = mutableListOf<Int>()
        fun taken(id: String, cut: Int?) = runBlocking {
            KeptAnswer.takeUp(here.bytes.size.toLong()) { from ->
                asked += from.toInt(); cut?.let(::cutAfter)
                val piece = takeUp(id, from.toInt()); if (piece.refusal == null) here += piece
                KeptAnswer.Piece(if (piece.refusal == null) piece.bytes.size.toLong() else 0, when { piece.refusal != null || piece.status !in listOf(null, 200) -> KeptAnswer.End.Refused(piece.refusal); here.whole -> KeptAnswer.End.Whole; else -> KeptAnswer.End.BrokeOff })
            }
        }
        val step = size / 6
        expect("taken up in pieces", listOf(KeptAnswer.End.Whole, true), listOf(taken("f-1", step), here.bytes.contentEquals(whole.bytes)))
        expect("where each try began", (100 until size step step).toList(), asked)
        cutAfter(100); here = ask("f-2"); asked.clear()
        expect("a try that brings nothing", listOf(KeptAnswer.End.BrokeOff, listOf(100)), listOf(taken("f-2", 0), asked))
        drop("f-2")
        expect("a try that is refused", Refusal.Repeat.Tell, (taken("f-2", null) as? KeptAnswer.End.Refused)?.refusal?.repeat)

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
        meet(code()); intends("yes"); paired(hello(30)); introduces(); switches(true)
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

    private val sort = ComputerWhat.Sort(ComputerWhatSortInner("f-1", by = ComputerSortBy.Day))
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
        // The computer knows the last 50 answers.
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
        (list("w-2") as? ComputerCallResult.Tried)?.content.let { expect("the list when all worked", listOf(1, 1, 0, 0, null), listOf(it?.asked, it?.worked, it?.failed, it?.files?.size, it?.more)) }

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
        var pages = 0
        val died = runCatching { runBlocking { ends { work, after -> if (++pages == 2) throw CancellationException("the app ends") else list(work, after) }.fetch("w-1", work("w-1")) } }
        expect("the app ends after the second page", listOf(true, 400, false), listOf(died.isFailure, ComputerKeep(file)[met.computer, "w-1"]?.tried?.files?.size, ComputerKeep(file)[met.computer, "w-1"]?.whole))
        expect("may it say seen", true, known().seen < newest)
        expect("seen, as far as it may", done, seen(known().seen))
        expect("the list after that", 200, (list("w-1") as? ComputerCallResult.Tried)?.content?.files?.size)

        val third = ComputerKeep(file)[met.computer, "w-1"]?.tried?.more
        // The app starts again.
        book = ComputerBook(); paired(hello())
        live = Live()
        live.until("the news again") { live.news.filterIsInstance<ComputerNews.WorkEnded>().firstOrNull() }
        book = book.shown(met.computer, newest)
        val asked = mutableListOf<String?>()
        if (runBlocking { ends { work, after -> asked += after; list(work, after) }.fetch("w-1", work("w-1")) } == EndOf.Here) book = book.stored(met.computer, "w-1")
        val kept = ComputerKeep(file)[met.computer, "w-1"]
        expect("only the last page was asked for", listOf(third), asked)
        expect("all pages are on the phone", photos(1, 450), kept?.end?.tried?.files?.map { it.file })
        expect("now it may", newest, known().seen)
        expect("seen", done, seen(known().seen))
        expect("the state has no such work any more", 0, state().works.size)
        expect("the live line says so too", true, runCatching { live.until("a new state") { Unit.takeIf { work("w-1") == null } } }.isSuccess)
        expect("the list is gone there", ComputerWhy.NotFound, why(list("w-1")))
        expect("the same work again", ComputerWhy.Expired, why(start("w-1", smaller(photos(1, 450)))))
        file.delete()
    }

    /** The files behind a card come in pages, and the card changes while the person reads. */
    @Test fun aListThatChangesWhileItIsRead() = talk("pages") {
        hasPhotos(450)
        val file = keep("pages"); val live = Live(); start("w-1", sort)
        val card = live.card("w-1"); val lists = CardLists { work, after -> list(work, after) }
        fun next(shown: CardList?) = runBlocking { lists.next("w-1", card, shown)!! }
        fun answer(list: CardList?, yes: Boolean) = runBlocking { CardAnswers(ComputerKeep(file).of(met.computer), { now }) { call(it) }.answer("w-1", card, list, yes, byItself = false) }
        val first = next(null)
        expect("the first page", listOf(card.ok, 200, 450, true), listOf(first.ok, first.moves.size, first.count, first.more != null))
        val whole = next(next(first))
        expect("all pages", listOf(card.ok, 450, null), listOf(whole.ok, whole.moves.map { it.from }.toSet().size, whole.more))
        // A file comes, so the yes makes a new card.
        adds("New.jpg"); expect("a yes to what was read", done, answer(whole, true))
        val newer = live.card("w-1", setOf(card.ok))
        expect("the next page of the old list", ComputerWhy.Changed, why(list("w-1", first.more)))
        val anew = next(first)
        expect("the list begins anew", listOf(newer.ok, 200, 451), listOf(anew.ok, anew.moves.size, anew.count))
        expect("a no with the list of the old card", ComputerWhy.Changed, why(answer(first, false)!!))
        expect("the old card and the list of the new one", done, answer(next(next(anew)), true))
        expect("the end", 451, (live.over("w-1").state as? ComputerWorkState.Ended)?.content?.moved)
        expect("the list after the end", null, runBlocking { lists.next("w-1", card) })

        // A job of which the list is read while it goes on.
        folders("folderIsAdded", "name" to "Party", "photos" to 450)
        val party = state().folders.first { it.name == "Party" }.folder
        for (p in photos(1, 450, party)) folders("fileIsBroken", "folder" to party, "path" to p.path, "why" to "locked")
        pace(holds = true); start("w-2", smaller(photos(1, 450, party))); atAFile()
        val early = (list("w-2") as? ComputerCallResult.Moves)?.content
        expect("the list while it goes on", listOf(200, 450, true, null), listOf(early?.moves?.size, early?.count, early?.more != null, early?.ok))
        pace(holds = false); val over = live.over("w-2")
        expect("its next page after the end", ComputerWhy.Changed, why(list("w-2", early?.more)))
        ComputerKeep(file).change(met.computer, "w-2", now) { it.copy(shown = over, tried = over.tried!!.copy(files = emptyList(), more = early?.more)) }
        val asked = mutableListOf<String?>()
        val came = runBlocking { WorkEnds(ComputerKeep(file).of(met.computer), { now }, { state().works }) { work, after -> asked += after; list(work, after) }.fetch("w-2", null) }
        expect("the end begins its list anew", listOf(EndOf.Here, 4, early?.more, null), listOf(came, asked.size) + asked.take(2))
        expect("all of it", photos(1, 450, party), ComputerKeep(file)[met.computer, "w-2"]?.tried?.files?.map { it.file })
        file.delete()
    }

    /** A stopped put or sort goes on as the same again. */
    @Test fun theSameAgainAfterAStop() = talk("again") {
        hasPhotos(5)
        val live = Live(); start("w-1", smaller(photos(1, 5)))
        val made = (live.over("w-1").state as ComputerWorkState.Ended).content.files
        fun put(inside: String) = ComputerWhat.Put(ComputerWhatPutInner("w-1", "f-1", inside))
        fun yes(work: String): Int = live.card(work).let { allow(work, it.ok, yes = true, rule = false); it.count }
        fun outcome(work: String) = (live.over(work).state as? ComputerWorkState.Ended)?.content
        for ((name, what) in listOf("put" to put("Small"), "sort" to sort)) {
            pace(holds = true); start("$name-1", what); yes("$name-1"); atAFile()
            endsOneFile(); pace(holds = true); intends("goOn"); atAFile()
            stop("$name-1")
            val ending = live.until("the stop") { work("$name-1")?.takeIf { it.state is ComputerWorkState.Stopped } }
            if ((ending.state as ComputerWorkState.Stopped).content.ending == true) expect("$name: Undo while it is ending", listOf(null, null), listOf((ending.state as ComputerWorkState.Stopped).content.undo, WorkRules.undo(ending)))
            pace(holds = false)
            val work = live.over("$name-1"); val stopped = (work.state as ComputerWorkState.Stopped).content
            expect("$name: stopped in the middle", listOf(5, true, stopped.undo), listOf(stopped.count + stopped.open, stopped.count > 0 && stopped.open > 0, live.did("$name-1").did))
            val next = WorkRules.next(work, what)
            expect("$name: Go on is the same again", what, next)
            start("$name-2", next!!)
            expect("$name: its card has only the rest", stopped.open, yes("$name-2"))
            outcome("$name-2").let { expect("$name: the rest", listOf(stopped.open, if (name == "put") stopped.count else null), listOf(if (name == "put") it?.count else it?.moved, it?.alreadyThere)) }
            start("$name-3", what)
            outcome("$name-3").let { end ->
                expect("$name: once more", listOf(0, if (name == "put") 5 else null, null), listOf(if (name == "put") end?.count else end?.moved, end?.alreadyThere, end?.undo))
                if (name == "put") expect("in words", "5 files are there already.", end?.let(ComputerWords::put))
            }
            expect("$name: Undo of the stopped one", done, undo(WorkRules.undo(work)!!))
            expect("$name: Undo of the other", done, undo(WorkRules.undo(live.over("$name-2"))!!))
        }
        // One is gone from the own folder, and then all.
        fun goes(path: String) = folders("fileIsTakenAway", "folder" to "own", "path" to path)
        fun failed(work: String) = live.over(work).tried?.files?.map { it.file.path to it.why }
        goes(made[0].path); start("w-2", put("Two"))
        expect("one is gone: the card", 4, yes("w-2")); live.over("w-2"); start("w-3", put("Two"))
        outcome("w-3").let { expect("the others are there already", listOf(0, 4), listOf(it?.count, it?.alreadyThere)) }
        expect("the one that is gone", listOf(made[0].path to ComputerWhy.Changed), failed("w-3"))
        made.drop(1).forEach { goes(it.path) }; start("w-4", put("Four"))
        expect("none is there any more", listOf(ComputerWhy.Changed, 5), listOf((live.over("w-4").state as? ComputerWorkState.Failed)?.content?.why, failed("w-4")?.size))
    }

    /** The computer takes no work before the phone has seen the ends of 20. */
    @Test fun twentyEndsThatWereNotSeen() = talk("twenty") {
        hasPhotos(30)
        val dir = keep("twenty"); val store = stored(dir); val live = Live()
        for (n in 1..19) { start("e-$n", smaller(photos(n))); live.over("e-$n") }
        pace(holds = true)
        for (n in 20..24) expect("work $n", true, start("e-$n", smaller(photos(n))) is ComputerCallResult.Work)
        expect("a sixth open one", ComputerWhy.TooMany, why(start("e-25", smaller(photos(25)))))
        val works = state().works
        expect("the state has all, open ones first", listOf(24, (20..24).map { "e-$it" }, (1..19).map { "e-$it" }), listOf(works.size, works.take(5).map { it.work }, works.drop(5).map { it.work }))
        pace(holds = false); for (n in 20..24) live.over("e-$n")
        live.until("the news of all ends") { live.news.filterIsInstance<ComputerNews.WorkEnded>().takeIf { it.size == 24 } }
        val newest = known().ends.keys.max(); val pairing = store.book[met.computer]!!.pairing
        val calls = mutableListOf<Pair<String, String>>()
        val line = PlainLine(door).with(met.key)!!.let { real -> object : ComputerLine by real {
            override suspend fun call(contract: Int, call: ComputerCall, id: String) = real.call(contract, call, id).also { calls += call::class.simpleName!! to id }
        } }
        fun starts() = runBlocking { WorkStarts(store, met.computer, pairing, contract, line) { now }.start(ComputerStart("w-1", ComputerWhat.Job(smaller(photos(26))))) }
        store.heard(live, shown = 0)
        expect("a start before the ends were shown", ComputerWhy.EndsNotSeen, why(starts()!!))
        store.heard(live, shown = newest); calls.clear()
        expect("a start after that", true, starts() is ComputerCallResult.Work)
        expect("what went out", listOf(listOf("Start", "Seen", "Start"), 1), listOf(calls.map { it.first }.filter { it != "ShowList" }, calls.filter { it.first == "Start" }.map { it.second }.toSet().size))
        expect("the ends are on the phone", 24, (1..24).count { store.works(met.computer, pairing)["e-$it"]?.whole == true })
        expect("and gone there", listOf("w-1"), state().works.map { it.work })
        store.disconnect(met.computer); dir.deleteRecursively()
    }

    /** The look at the start of the app, over the plain line and with the key of the store. */
    @Test fun theAppStartsAgain() = talk("wakes") {
        hasPhotos(250)
        for (p in photos(1, 250)) breaks(p.path, "locked")
        val dir = keep("wakes"); val live = Live()
        stored(dir)
        start("w-1", smaller(photos(1, 250))); live.over("w-1"); breaks("IMG_0001.jpg", null); start("w-2", smaller(photos(1))); live.over("w-2")
        live.until("the news of both ends") { live.news.filterIsInstance<ComputerNews.WorkEnded>().takeIf { it.size == 2 } }
        val newest = known().ends.keys.max()
        ComputerStore(dir).heard(live, shown = newest)
        val store = ComputerStore(dir)
        expect("before the look", listOf(true, 2), listOf(store.book[met.computer]!!.seen < newest, state().works.size))
        runBlocking { ComputerCatchUp.run(store, { now }) { _, key -> PlainLine(door).with(key) } }
        val known = ComputerStore(dir).book[met.computer]!!
        expect("seen and confirmed, on the disk", listOf(newest, newest, 0L), listOf(known.seen, known.confirmed, known.ends.size.toLong()))
        val works = ComputerStore(dir).works(met.computer, known.pairing)
        expect("both ends, on the disk", listOf(photos(1, 250), 1), listOf(works["w-1"]?.end?.tried?.files?.map { it.file }, works["w-2"]?.end?.tried?.worked))
        expect("they are gone there", 0, state().works.size)
        store.disconnect(met.computer); dir.deleteRecursively()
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
        adds("Burst.heic"); has("Burst.heic", "otherPictures")
        val burst = BeforeStart.WillLose(setOf(LeftBehind.OtherPictures))
        for ((name, job) in listOf("smaller" to ComputerJob.SmallerPhotos(ComputerJobSmallerPhotosInner(1600)), "turned" to ComputerJob.TurnPhotos(ComputerJobTurnPhotosInner(90)), "as JPEG" to ComputerJob.PhotosTo(ComputerJobPhotosToInner("jpeg"))))
            expect("a burst, a photo and a PDF, $name", listOf(burst, BeforeStart.NothingIsLost, BeforeStart.InTheWay(ComputerWhy.NotThisKind)), look("Burst.heic", "IMG_0001.jpg", "Plain.pdf", job = job))
        expect("a look changes and keeps nothing", listOf(0, 0), listOf(state().works.size, own().size))
        pace(holds = true, look = 50)
        expect("the time for a look is up", listOf(BeforeStart.NotKnown, BeforeStart.NotKnown), look("Usual.pdf", "Plain.pdf"))
        pace(holds = false)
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
        fun left(work: String, vararg paths: String) = start(work, smaller(picks(*paths))).let { LeftBehind.read((live.over(work).state as? ComputerWorkState.Ended)?.content?.leftBehind) }
        expect("what new photos have lost, with a burst and without", listOf(setOf(LeftBehind.OtherPictures), emptySet()), listOf(left("w-4", "IMG_0001.jpg", "Burst.heic"), left("w-5", "IMG_0001.jpg")))
    }

    @Test fun stopping() = talk("stops") {
        hasPhotos(5)
        val live = Live()
        start("w-1", sort)
        val card = live.card("w-1")
        pace(holds = true); allow("w-1", card.ok, yes = true, rule = false); atAFile()
        expect("stop in the middle of a move", done, stop("w-1"))
        var stopped = live.until("the stop") { (work("w-1")?.state as? ComputerWorkState.Stopped)?.content }
        expect("it is ending", listOf(true, 0, 5, false, null), listOf(stopped.ending, stopped.count, stopped.open, WorkRules.isOver(work("w-1")!!), stopped.undo))
        expect("the same folder while it is ending", ComputerWhy.Busy, why(start("w-2", sort)))
        pace(holds = false)
        stopped = (live.over("w-1").state as ComputerWorkState.Stopped).content
        expect("the last file has arrived", listOf(null, 1, 4), listOf(stopped.ending, stopped.count, stopped.open))
        val did = live.did("w-1")
        expect("Undo is offered", true, WorkRules.mayUndo(did, known().state!!.works, did.undoUntil!! - 1))
        expect("the state says the same Undo", did.did, WorkRules.undo(work("w-1")!!))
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

    /** Somebody at the computer switches an AI off for this phone, and on again. */
    @Test fun anAiIsSwitchedOff() = talk("switches") {
        meet(code()); intends("yes"); paired(hello(30)); introduces(); switches(true)
        var live = Live(); live.until("getting ready") { Unit.takeIf { stands() is Standing.GettingReady } }
        fun waits(id: String) = later { ask(id) }.also { soon("the question") { Unit.takeIf { arrived(id) > 0 } } }
        fun off(got: PretendTalk.Got) = listOf(got.status, got.refusal?.why, got.refusal?.repeat)
        val off = listOf(409, ComputerWhy.SwitchedOff, Refusal.Repeat.Tell)
        // Nobody had it, so it does not count.
        val waited = waits("w-1"); switches(false)
        expect("a question that waited until the AI is ready", off, off(waited.now()))
        live.until(Standing.SwitchedOff)
        expect("who answers instead", Standing.Question.OwnAi, stands().question)
        expect("did it come", Refusal.Repeat.SendAgain, takeUp("w-1").refusal?.repeat)
        expect("the same question while it is off", off, off(ask("w-1")))
        val news = live.switchedOff(null); live.until("the state after it") { known().state?.takeIf { it.news >= news.n } }
        expect("is it still news", true, ContractRules.isStillNews(news, known().state))
        for (older in 1..2) { contract = older; expect("the AI in contract $older", ComputerAiState.Nobody, state().ai.state) }
        contract = 3; switches(true)
        live.until("getting ready again") { Unit.takeIf { stands() is Standing.GettingReady } }
        expect("is it news when it is on again", false, ContractRules.isStillNews(news, known().state))
        // The phone was away, and it was off and on again. Whatever else there is comes before the pause.
        live = Live(); call(ComputerCall.PauseForMe(ComputerCallPauseForMeInner(true))); live.until(Standing.Paused(null))
        expect("news for a phone that comes back", emptyList<ComputerNews>(), live.news)
        call(ComputerCall.PauseForMe(ComputerCallPauseForMeInner(false))); happens("timePasses", "seconds" to 7200); intends("no"); live.until(Standing.Ready)
        expect("the same question when it is on again", true, ask("w-1").whole)
        ask(null).let { expect("a question without an id", listOf(400, ComputerWhy.IdMissing, null), off(it)) }

        // One is in the middle of its answer, and one waits for its turn.
        pace(holds = true); cutAfter(100)
        val begun = ask("m-1"); val next = waits("m-2")
        live.until("its turn") { live.turns.firstOrNull { it.request == "m-2" } }
        switches(false)
        expect("the one that waited for its turn", off, off(next.now()))
        val rest = takeUp("m-1", begun.bytes.size)
        expect("what came of the other one", listOf(100, 200, true, false), listOf(begun.bytes.size, rest.status, rest.bytes.isNotEmpty(), (begun + rest).whole))
        expect("and then", off, off(takeUp("m-1", begun.bytes.size + rest.bytes.size)))
        expect("the same id after a part of the answer", Refusal.Repeat.Tell, ask("m-1").refusal?.repeat)
        val came = takeUp("m-2").refusal?.repeat
        pace(holds = false); switches(true); live.until(Standing.Ready)
        expect("the one that waited for its turn: did it come, and the same id again", listOf(Refusal.Repeat.SendAgain, true), listOf(came, ask("m-2").whole))
        expect("asked again with a new id", true, ask("m-3").whole)

        // A service beside it.
        addsAService()
        val service = live.until("the service") { known().state?.services?.firstOrNull() }.service; val named = "service/$service"
        expect("who answers", listOf(named, named, "computer"), listOf("answers", named, "computer").mapIndexed { n, of -> ask("s-$n", of = of).by })
        switches(false); val own = live.switchedOff(null)
        expect("the AI of the computer is off, and the service answers", listOf(off, named), listOf(off(ask("s-3", of = "computer")), ask("s-3").by))
        switches(false, service); live.until(Standing.SwitchedOff)
        val gone = live.switchedOff(service)
        expect("its name", "Fernwood AI", (gone.news as ComputerNews.SwitchedOff).content.name)
        expect("a question that names it", off, off(ask("s-4", of = named)))
        switches(true, service); live.until(Standing.Ready)
        expect("which is still news", listOf(true, false), listOf(own, gone).map { ContractRules.isStillNews(it, known().state) })
        // Nothing else in the state changes with it, because the service answers all the time.
        switches(true); live.until("its own AI is on again") { Unit.takeIf { known().state?.ai?.computerSwitchedOff == null } }
        expect("is it still news when it is on again beside a service", false, ContractRules.isStillNews(own, known().state))
        expect("who answers all the time", ComputerDoer.Service(ComputerDoerServiceInner(service)), known().state?.ai?.answers)
        switches(false); live.until("its own AI is off again") { known().state?.ai?.computerSwitchedOff }
        happens("serviceStops", "service" to service.toInt(), "why" to "noCredit"); live.until(Standing.NoAi)
        expect("a service that has stopped", listOf(502, ComputerWhy.ServiceEnded, Refusal.Repeat.Tell), off(ask("s-4", of = named)))
        intends("removeService", "service" to service.toInt()); intends("yes"); live.until("no service") { Unit.takeIf { known().state?.services?.isEmpty() == true } }
        expect("a service that was removed", listOf(409, ComputerWhy.Changed, Refusal.Repeat.TakeState), off(ask("s-4", of = named)))
        expect("none of them counted", Refusal.Repeat.SendAgain, takeUp("s-4").refusal?.repeat)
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
