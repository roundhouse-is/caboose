package app.caboose.messages

/** The SMS apps whose notifications Reply help may read in this flavor. An empty set turns SMS reading off and hides every SMS row. */
object SmsApps {
    val packages: Set<String> = setOf("com.google.android.apps.messaging", "com.android.messaging", "com.samsung.android.messaging")
}
