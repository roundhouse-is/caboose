package app.caboose.computer

/** Starts works at one connected computer. */
class WorkStarts(private val store: ComputerStore, private val computer: ComputerId, private val pairing: String, private val contract: Int, private val line: ComputerLine, private val now: () -> Long) {
    /**
     * The computer keeps 20 ended works until this phone has seen their ends, and refuses another one until then. So the phone brings them here,
     * says so and starts the same once more, by itself and once. It is still refused when the news of the ends were not shown or written down
     * yet, or when one of them could not be fetched.
     */
    suspend fun start(start: ComputerStart): ComputerCallResult? {
        val id = RequestId.new()
        val said = line.call(contract, ComputerCall.Start(start), id)
        if ((said as? ComputerCallResult.Fault)?.content?.why != ComputerWhy.EndsNotSeen || !ComputerCatchUp.settle(store, computer, pairing, contract, line, now)) return said
        return line.call(contract, ComputerCall.Start(start), id)
    }
}
