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

/** What the last run of the app left open: the ends of works that are not whole on the phone. Without a connected computer it asks nobody. */
object ComputerCatchUp {
    fun start(ctx: Context) {
        if (!ComputerSwitch.on) return
        ContextEngine.scope.launch(Dispatchers.IO) { runCatching { run(ComputerStore.get(ctx), { System.currentTimeMillis() / 1000 }, ComputerBuild::line) } }
    }

    suspend fun run(store: ComputerStore, now: () -> Long, line: (ComputerId, String) -> ComputerLine?) {
        for (known in store.book.computers.filter { it.ends.isNotEmpty() && it.access == ComputerStanding.In }) {
            val key = (store.key(known.id) as? Opened.Text)?.plain ?: continue
            try { of(known, store, now, line(known.id, key) ?: continue) } catch (_: IOException) { }
        }
    }

    private suspend fun of(known: KnownComputer, store: ComputerStore, now: () -> Long, line: ComputerLine) {
        val id = known.id
        val hello = line.hello()?.takeIf { it.computer == id } ?: return
        store.change { it.hears(id, hello, now()) }
        if (hello.standing != ComputerStanding.In) return
        val contract = (ContractRules.common(ContractRules.SPEAKS, hello.contract) as? CommonContract.Use)?.number ?: return
        val ends = WorkEnds(store.keep, id, now, { line.state(contract)?.works }) { work, after -> line.call(contract, ComputerCall.ShowList(ComputerCallShowListInner(work, after))) }
        for (work in known.ends.toSortedMap().values.distinct()) if (ends.fetch(work, null) == EndOf.Here) store.change { it.stored(id, work) }
        val seen = store.book[id]?.seen ?: return
        if (seen > known.seen) line.call(contract, ComputerCall.Seen(ComputerCallSeenInner(seen)))
    }
}
