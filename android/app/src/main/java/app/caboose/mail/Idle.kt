package app.caboose.mail

/** The IMAP IDLE connection as a pure state machine, so reconnects and stops are tested without a network. */
object IdleMachine {
    enum class Phase { Stopped, Connecting, Idling, Waiting }
    data class Model(val phase: Phase = Phase.Stopped, val attempt: Int = 0)

    enum class FailKind {
        /** Network trouble or a server hiccup: wait and try again. */
        Transient,
        /** The sign-in or password is no longer good. */
        Auth,
        /** A certificate that does not check out. No retry, no bypass. */
        Cert,
        /** The server does not offer IDLE. */
        NoIdle,
    }

    sealed interface Event {
        data object Start : Event
        data object Connected : Event
        data object Pushed : Event
        data object Renewed : Event
        data object NetworkLost : Event
        data object NetworkBack : Event
        data object WaitElapsed : Event
        data class Failed(val kind: FailKind) : Event
        data object ToggleOff : Event
        data object SignedOut : Event
    }

    sealed interface Action {
        data object None : Action
        data object Connect : Action
        data object Sync : Action
        data class Wait(val ms: Long) : Action
        /** Hold until the network returns. */
        data object AwaitNetwork : Action
        data class Stop(val reason: String) : Action
    }

    const val RENEW_MS = 25 * 60_000
    const val BACKOFF_BASE_MS = 5_000L
    const val BACKOFF_MAX_MS = 300_000L

    /**
     * How long to idle before the next renewal. Renewals fall on shared 25 minute marks, so that several connections wake the phone
     * together. One that would come within a minute is left to the mark after it, which is still inside the server's 29 minutes.
     */
    fun renewIn(now: Long): Int = (RENEW_MS - Math.floorMod(now, RENEW_MS.toLong())).toInt().let { if (it < 60_000) it + RENEW_MS else it }

    /** 5 s, 10 s, 20 s ... and no more than 5 minutes. */
    fun backoffMs(attempt: Int): Long = minOf(BACKOFF_MAX_MS, BACKOFF_BASE_MS shl attempt.coerceIn(0, 10))

    fun step(m: Model, e: Event): Pair<Model, Action> {
        val stopped = Model(Phase.Stopped, 0)
        return when {
            e == Event.ToggleOff -> if (m.phase == Phase.Stopped) m to Action.None else stopped to Action.Stop("off")
            e == Event.SignedOut -> if (m.phase == Phase.Stopped) m to Action.None else stopped to Action.Stop("signed out")
            m.phase == Phase.Stopped -> if (e == Event.Start) Model(Phase.Connecting, 0) to Action.Connect else m to Action.None
            e is Event.Failed -> when (e.kind) {
                FailKind.Auth -> stopped to Action.Stop("sign in")
                FailKind.Cert -> stopped to Action.Stop("certificate")
                FailKind.NoIdle -> stopped to Action.Stop("no idle")
                // A session that was dropped on purpose reports once more; the wait it started stands.
                FailKind.Transient -> if (m.phase == Phase.Waiting) m to Action.None else Model(Phase.Waiting, m.attempt + 1) to Action.Wait(backoffMs(m.attempt))
            }
            e == Event.NetworkLost -> if (m.phase == Phase.Waiting) m to Action.AwaitNetwork else Model(Phase.Waiting, 0) to Action.AwaitNetwork
            e == Event.NetworkBack -> if (m.phase == Phase.Waiting) Model(Phase.Connecting, 0) to Action.Connect else m to Action.None
            e == Event.WaitElapsed -> if (m.phase == Phase.Waiting) Model(Phase.Connecting, m.attempt) to Action.Connect else m to Action.None
            // After a connect the job catches up on anything that arrived while the connection was down.
            e == Event.Connected -> if (m.phase == Phase.Connecting) Model(Phase.Idling, 0) to Action.Sync else m to Action.None
            e == Event.Pushed -> if (m.phase == Phase.Idling) m to Action.Sync else m to Action.None
            e == Event.Renewed -> m to Action.None
            else -> m to Action.None
        }
    }

    enum class Plan { Run, Stop, NeedsPermission, NoAccount }

    /** Whether the foreground service should run. Without the notification permission it never starts. */
    fun decide(enabled: Boolean, watch: Boolean, hasAccount: Boolean, canPost: Boolean): Plan = when {
        !enabled || !watch -> Plan.Stop
        !hasAccount -> Plan.NoAccount
        !canPost -> Plan.NeedsPermission
        else -> Plan.Run
    }
}
