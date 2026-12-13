package app.caboose.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM sealing of short secrets under a key from [key]. The output is base64 of IV + ciphertext + tag, so the
 * same secret seals to different text each time and a changed byte opens to "". Pure JVM, so it can be tested.
 */
class Sealer(private val key: () -> SecretKey) {
    fun seal(plain: String): String {
        if (plain.isEmpty()) return ""
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val ct = c.doFinal(plain.toByteArray())
        return Base64.getEncoder().encodeToString(c.iv + ct)
    }
    fun open(sealed: String): String {
        if (sealed.isEmpty()) return ""
        return try {
            val raw = Base64.getDecoder().decode(sealed)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
            String(c.doFinal(raw.copyOfRange(12, raw.size)))
        } catch (_: Exception) { "" }
    }
}

/** The gateway key and the backup passphrase are sealed with a non-exportable key in the Android Keystore. Neither touches disk in clear. */
object Vault {
    private const val ALIAS = "caboose-vault"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build()
        )
        return g.generateKey()
    }
    private val sealer = Sealer { key() }
    fun seal(plain: String): String = sealer.seal(plain)
    fun open(sealed: String): String = sealer.open(sealed)
}

data class Settings(
    val url: String = "",
    val key: String = "",
    val chatModel: String = "auto",
    val imageModel: String = "image",
    val sttModel: String = "transcribe",
    val ttsModel: String = "tts",
    val ttsVoice: String = "af_heart",
    val theme: String = "system",           // system | dark | light
    val instructions: String = "",
    val speakReplies: Boolean = false,
    /** Auto mode: every approval is granted in chat. One switch for the whole app, kept until it is turned off. */
    val autoMode: Boolean = false,
    val toolOn: Map<String, Boolean> = emptyMap(),
    val toolPerm: Map<String, String> = emptyMap(),   // auto | ask | off
    val onboarded: Boolean = false,
    val backupUri: String = "",
    val backupFreq: String = "off",         // off | daily | weekly | monthly
    val backupPass: String = "",
    val lastBackup: Long = 0,
    val backupWifiOnly: Boolean = true,
    val backupEncrypt: Boolean = true,
    /** Include generated images and other saved files in the backup. */
    val backupMedia: Boolean = true,
    val lastBackupSize: Long = 0,
    /** "N chats, M memories, K automations" of the last backup, written when the file is saved. */
    val lastBackupCounts: String = "",
    /** Ask a decision model to add tools when keywords find none. Off by default. */
    val sensor: Boolean = false,
    /** Nowledge Mem: the one global switch, the address, the sealed key, and whether new chats show the Working Memory card. */
    val memOn: Boolean = false,
    val memUrl: String = "",
    val memKey: String = "",
    val memCard: Boolean = true,
    /** Send finished chats to Mem as threads. Off until the user turns it on. */
    val memSync: Boolean = false,
    /** Day (yyyy-MM-dd) on which the Working Memory card was hidden. */
    val memHideDay: String = "",
) {
    /** A data class prints every field. The key and the passphrase must never reach a log or a crash report that way. */
    override fun toString() = "Settings(url=$url, key=${if (key.isEmpty()) "" else "***"}, backupPass=${if (backupPass.isEmpty()) "" else "***"}, chatModel=$chatModel)"
}

class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("caboose", Context.MODE_PRIVATE)
    private val _s = MutableStateFlow(load())
    val flow: StateFlow<Settings> = _s
    val value: Settings get() = _s.value

    private fun load() = Settings(
        url = sp.getString("url", "") ?: "",
        key = Vault.open(sp.getString("key", "") ?: ""),
        chatModel = sp.getString("chatModel", "auto") ?: "auto",
        imageModel = sp.getString("imageModel", "image") ?: "image",
        sttModel = sp.getString("sttModel", "transcribe") ?: "transcribe",
        ttsModel = sp.getString("ttsModel", "tts") ?: "tts",
        ttsVoice = sp.getString("ttsVoice", "af_heart") ?: "af_heart",
        theme = sp.getString("theme", "system") ?: "system",
        instructions = sp.getString("instructions", "") ?: "",
        speakReplies = sp.getBoolean("speakReplies", false),
        autoMode = sp.getBoolean("autoMode", false),
        toolOn = parseMap(sp.getString("toolOn", "")).mapValues { it.value == "1" },
        toolPerm = parseMap(sp.getString("toolPerm", "")),
        onboarded = sp.getBoolean("onboarded", false),
        backupUri = sp.getString("backupUri", "") ?: "",
        backupFreq = sp.getString("backupFreq", "off") ?: "off",
        backupPass = Vault.open(sp.getString("backupPass", "") ?: ""),
        lastBackup = sp.getLong("lastBackup", 0),
        backupWifiOnly = sp.getBoolean("backupWifiOnly", true),
        backupEncrypt = sp.getBoolean("backupEncrypt", true),
        backupMedia = sp.getBoolean("backupMedia", true),
        lastBackupSize = sp.getLong("lastBackupSize", 0),
        lastBackupCounts = sp.getString("lastBackupCounts", "") ?: "",
        sensor = sp.getBoolean("sensor", false),
        memOn = sp.getBoolean("memOn", false),
        memUrl = sp.getString("memUrl", "") ?: "",
        memKey = Vault.open(sp.getString("memKey", "") ?: ""),
        memCard = sp.getBoolean("memCard", true),
        memSync = sp.getBoolean("memSync", false),
        memHideDay = sp.getString("memHideDay", "") ?: "",
    )

    fun update(f: (Settings) -> Settings) {
        val n = f(_s.value)
        sp.edit()
            .putString("url", n.url.trim().trimEnd('/'))
            .putString("key", Vault.seal(n.key.trim()))
            .putString("chatModel", n.chatModel).putString("imageModel", n.imageModel)
            .putString("sttModel", n.sttModel).putString("ttsModel", n.ttsModel)
            .putString("ttsVoice", n.ttsVoice).putString("theme", n.theme)
            .putString("instructions", n.instructions).putBoolean("speakReplies", n.speakReplies).putBoolean("autoMode", n.autoMode)
            .putString("toolOn", n.toolOn.entries.joinToString(",") { "${it.key}=${if (it.value) 1 else 0}" })
            .putString("toolPerm", n.toolPerm.entries.joinToString(",") { "${it.key}=${it.value}" })
            .putBoolean("onboarded", n.onboarded)
            .putString("backupUri", n.backupUri).putString("backupFreq", n.backupFreq)
            .putString("backupPass", Vault.seal(n.backupPass))
            .putLong("lastBackup", n.lastBackup)
            .putBoolean("backupWifiOnly", n.backupWifiOnly).putBoolean("backupEncrypt", n.backupEncrypt)
            .putBoolean("backupMedia", n.backupMedia).putLong("lastBackupSize", n.lastBackupSize)
            .putString("lastBackupCounts", n.lastBackupCounts)
            .putBoolean("sensor", n.sensor)
            .putBoolean("memOn", n.memOn).putString("memUrl", n.memUrl.trim().trimEnd('/'))
            .putString("memKey", Vault.seal(n.memKey.trim())).putBoolean("memCard", n.memCard).putBoolean("memSync", n.memSync)
            .putString("memHideDay", n.memHideDay)
            .apply()
        _s.value = n.copy(url = n.url.trim().trimEnd('/'), key = n.key.trim(), memUrl = n.memUrl.trim().trimEnd('/'), memKey = n.memKey.trim())
    }

    private fun parseMap(s: String?): Map<String, String> =
        (s ?: "").split(",").filter { it.contains("=") }.associate { it.substringBefore("=") to it.substringAfter("=") }

    companion object {
        @Volatile private var inst: Prefs? = null
        fun get(ctx: Context): Prefs = inst ?: synchronized(this) { inst ?: Prefs(ctx.applicationContext).also { inst = it } }
    }
}
