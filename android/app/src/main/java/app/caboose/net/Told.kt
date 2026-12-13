package app.caboose.net

/** An exception whose message was written for the person who reads it. The message of any other is for a developer. */
interface Told

/** What to show for a fault: its own words when they are meant for a person, else [other]. */
fun Throwable.told(other: String): String = if (this is Told) message.orEmpty().ifBlank { other } else other

/** The same for a service that was looked for at an address. */
fun Throwable.unreached(): String = told(when (this) {
    is java.net.UnknownHostException -> "This address was not found. Check it, and check your connection."
    is java.net.ConnectException, is java.net.SocketTimeoutException -> "Nothing answers at this address. Check that the server is on."
    else -> "It did not answer as expected."
})
