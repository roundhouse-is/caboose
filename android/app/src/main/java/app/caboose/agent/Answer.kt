package app.caboose.agent

/** How a request for approval ended. [line] is shown on the step, [told] goes to the model. Only [No] and [Stopped] say that it was the user. */
enum class Answer(val line: String, val told: String) {
    Yes("", ""),
    No("You said no.", "The user declined this action."),
    Late("No answer in time, so it was not done.", "Nobody answered the request in time, so this was not done. The user did not refuse it. Say so, and do not try again in this reply."),
    Unseen("Caboose could not ask, because its notifications are off. It was not done.", "Caboose could not ask the user, because its notifications are off, so this was not done. The user did not refuse it. Say so, and do not try again in this reply."),
    CannotAsk("Nobody could be asked here, so it was not done.", "This action needs the user's approval and nobody could be asked here, so it was not done. The user did not refuse it. Say so, and do not try again in this reply."),
    Stopped("You pressed Stop, so it was not done.", "The user pressed Stop, so this was not done. Say so, and do not try again in this reply."),
}
