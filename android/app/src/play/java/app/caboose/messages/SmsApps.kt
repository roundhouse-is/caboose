package app.caboose.messages

/**
 * The play flavor reads no SMS app: Play does not allow SMS data to be derived through a notification listener.
 * See docs/reference/play-policy.md. The full flavor holds the list; naming packages here turns reading and its rows back on.
 */
object SmsApps {
    val packages: Set<String> = emptySet()
}
