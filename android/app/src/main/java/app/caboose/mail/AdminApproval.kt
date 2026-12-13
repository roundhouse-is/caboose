package app.caboose.mail

import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * A work or school account whose organisation lets only administrators approve apps. The person cannot change that, so Caboose writes the
 * message for the one who can. It sends nothing.
 */
object AdminApproval {
    /** 90094: an administrator has to approve. 90093: the same, older. 65001: nobody has approved the app. */
    private val code = Regex("AADSTS(90094|90093|65001)\\b")

    fun needed(p: OAuthProvider, error: String, detail: String) = p == OAuthProvider.Microsoft && (error == "consent_required" || code.containsMatchIn(detail))

    /** Personal accounts have no administrator. */
    fun possible(address: String) = !Providers.microsoft(address.trim())

    /** Microsoft's page for administrators. It refuses `common`, and `organizations` takes the organisation of whoever signs in. */
    fun url(c: OAuthClient, send: Boolean): String {
        val tenant = c.tenant.trim().ifBlank { "organizations" }.takeUnless { it in setOf("common", "consumers") } ?: "organizations"
        return "https://login.microsoftonline.com/$tenant/v2.0/adminconsent".toHttpUrl().newBuilder()
            .addQueryParameter("client_id", c.clientId.trim())
            .addQueryParameter("scope", MailOAuth.scopes(c.provider, send).joinToString(" "))
            .addQueryParameter("redirect_uri", MailOAuth.redirect(c.provider))
            .addQueryParameter("state", "admin")
            .build().toString()
    }

    const val SUBJECT = "Please approve the app Caboose for my mail"

    fun message(c: OAuthClient, address: String, send: Boolean): String = """
        Hello,

        I would like to use my work mail (${address.trim()}) in Caboose, an app on my phone. Microsoft says that an administrator has to approve the app first.

        App: Caboose
        Application (client) ID: ${c.clientId.trim()}
        Permissions, all delegated:
        - IMAP.AccessAsUser.All, to open the mailbox of the person who signs in
        ${if (send) "- SMTP.Send, to send mail as that person\n        " else ""}- offline_access, to stay signed in

        To approve it, open this address and sign in as an administrator:
        ${url(c, send)}

        This approves the app for the whole organisation. At the end the browser goes to an address that only the app on a phone can open, so it may show an error. The approval is saved by then.

        Caboose talks to Microsoft directly from the phone. The text of mails it reads for me goes to the AI server that I have set up in it.
    """.trimIndent()
}
