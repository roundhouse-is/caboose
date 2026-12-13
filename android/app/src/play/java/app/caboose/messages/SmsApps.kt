package app.caboose.messages

/**
 * The play flavor declares no notification listener, so it reads no messages at all. Were it to declare one, it would still read no SMS app: Play does not allow SMS data to be derived through a notification listener.
 * See docs/reference/play-policy.md. The full flavor holds the list; naming packages here turns reading and its rows back on.
 */
object SmsApps {
    val packages: Set<String> = emptySet()
}
