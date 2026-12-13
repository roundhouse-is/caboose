package app.caboose.mail

import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.security.MessageDigest

/** The Google accounts of the phone, as far as Android shows them without a permission. */
object GoogleAccounts {
    private const val TYPE = "com.google"
    /** False on a phone without Google, where the list would have nothing to show. */
    fun offered(ctx: Context): Boolean = runCatching { AccountManager.get(ctx).authenticatorTypes.any { it.type == TYPE } }.getOrDefault(false)
    /** Android's list of accounts. It can add one too. The answer names the one that was picked. */
    fun picker(): Intent = AccountManager.newChooseAccountIntent(null, null, arrayOf(TYPE), null, null, null, null)
}

/** The certificate that this copy of Caboose is signed with, which Google asks for when somebody makes a client for it. */
object Fingerprint {
    /** That of the releases, also in docs/contribution/releases.md. Google has it in the project of Caboose, and takes each one only once. */
    private const val RELEASE = "06:48:D2:01:EE:6F:C4:FE:CE:AD:52:84:6E:59:5C:8E:42:A0:0B:9A"

    fun of(cert: ByteArray): String = MessageDigest.getInstance("SHA-1").digest(cert).joinToString(":") { "%02X".format(it) }
    fun taken(print: String) = print == RELEASE
    fun of(ctx: Context): String = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!.apkContentsSigners.first().toByteArray() }.map(::of).getOrDefault("")
}
