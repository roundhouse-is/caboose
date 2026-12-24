package app.caboose.computer

import android.content.Context
import app.caboose.agent.ContextEngine
import app.caboose.data.Opened
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.IOException

/** The line to one connected computer. [IOException] when it cannot be reached, null when its answer cannot be read. */
interface ComputerLine {
    suspend fun hello(): ComputerHello?
    suspend fun state(contract: Int): ComputerState?
    suspend fun call(contract: Int, call: ComputerCall): ComputerCallResult?
}

/**
 * What was left open at the end of the last connection: the ends of works that are not whole on the phone, and a `seen` that the computer has
 * not confirmed. Without a connected computer it asks nobody.
 */
object ComputerCatchUp {
    fun start(ctx: Context) {
        if (!ComputerSwitch.on) return
        ContextEngine.scope.launch(Dispatchers.IO) { runCatching { run(ComputerStore.get(ctx), { System.currentTimeMillis() / 1000 }, ComputerBuild::line) } }
    }

    suspend fun run(store: ComputerStore, now: () -> Long, line: (ComputerId, String) -> ComputerLine?) {
        store.tidy(now())
        for (known in store.book.computers.filter { (it.ends.isNotEmpty() || it.seen > it.confirmed) && it.access == ComputerStanding.In }) {
            val key = (store.key(known.id) as? Opened.Text)?.plain ?: continue
            try { of(known, store, now, line(known.id, key) ?: continue) } catch (_: IOException) { }
        }
    }

    private suspend fun of(known: KnownComputer, store: ComputerStore, now: () -> Long, line: ComputerLine) {
        val id = known.id
        fun change(f: (ComputerBook) -> ComputerBook) = store.change(id, known.pairing, f)[id]!!
        val hello = line.hello()?.takeIf { it.computer == id } ?: return
        var last = change { it.hears(id, hello, now()) }
        if (hello.standing != ComputerStanding.In) return
        val contract = (ContractRules.common(ContractRules.SPEAKS, hello.contract) as? CommonContract.Use)?.number ?: return
        val ends = WorkEnds(store.works(id, known.pairing), now, { line.state(contract)?.works }) { work, after -> line.call(contract, ComputerCall.ShowList(ComputerCallShowListInner(work, after))) }
        for (work in last.ends.toSortedMap().values.map { it.work }.distinct()) when (ends.fetch(work, null)) {
            EndOf.Here -> last = change { it.stored(id, work) }
            EndOf.NotKnown -> last = change { it.missing(id, work, now()) }
            EndOf.NotYet -> {}
        }
        val seen = last.seen
        if (seen > last.confirmed && line.call(contract, ComputerCall.Seen(ComputerCallSeenInner(seen))) == ComputerCallResult.Done) change { it.confirmed(id, seen) }
    }
}
