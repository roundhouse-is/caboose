package app.caboose.forms

import android.content.Context
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class OnDeviceAvailability {
    Ready,
    NeedsDownload,
    Unavailable,
}

data class OnDeviceResult(
    val translated: Map<String, FormTranslate.RawTranslation>,
    val failedIds: Set<String>,
)

/** Injectable boundary over ML Kit Translation so JVM unit tests run without Play services. */
interface OnDeviceTranslator {
    fun playServicesReady(ctx: Context): Boolean
    fun supportsLanguage(languageName: String): String?
    suspend fun availability(sourceCode: String, targetCode: String): OnDeviceAvailability
    suspend fun download(sourceCode: String, targetCode: String): Boolean
    suspend fun translate(
        sourceCode: String,
        targetCode: String,
        fields: List<FormField>,
    ): OnDeviceResult
}

object FormOnDeviceHub {
    @Volatile var current: OnDeviceTranslator = MlKitFormTranslator
}

/**
 * Language detection for form validation using Android's TextClassifier WITH Latin-script results
 * preserved (unlike IcuNumbers.language, which intentionally drops Latin script).
 */
object FormLanguageDetect {
    private const val MIN_LENGTH = 6
    private const val MIN_CONFIDENCE = 0.55f

    suspend fun detect(ctx: Context, text: String): String? = withContext(Dispatchers.IO) {
        val sample = text.trim()
        if (sample.length < MIN_LENGTH) return@withContext null
        runCatching {
            val found = ctx.getSystemService(TextClassificationManager::class.java)
                ?.textClassifier
                ?.detectLanguage(TextLanguage.Request.Builder(sample.take(500)).build())
                ?: return@runCatching null
            if (found.localeHypothesisCount == 0) return@runCatching null
            val best = found.getLocale(0)
            val score = found.getConfidenceScore(best)
            if (score >= MIN_CONFIDENCE) best.language.takeIf { it.isNotBlank() } else null
        }.getOrNull()
    }
}

/** Maps human language names/codes used by Caboose into ML Kit language tags. */
internal object FormLanguageCodes {
    private val BY_NAME = mapOf(
        "english" to "en",
        "german" to "de",
        "deutsch" to "de",
        "french" to "fr",
        "spanish" to "es",
        "italian" to "it",
        "dutch" to "nl",
        "portuguese" to "pt",
        "polish" to "pl",
        "swedish" to "sv",
        "danish" to "da",
        "norwegian" to "no",
        "finnish" to "fi",
        "czech" to "cs",
        "russian" to "ru",
        "turkish" to "tr",
        "arabic" to "ar",
        "japanese" to "ja",
        "chinese" to "zh",
        "korean" to "ko",
        "greek" to "el",
        "ukrainian" to "uk",
        "romanian" to "ro",
        "hungarian" to "hu",
    )

    fun toBcp47(languageName: String): String? {
        val raw = languageName.trim().lowercase(Locale.ROOT)
        if (raw.isEmpty()) return null
        BY_NAME[raw]?.let { return it }
        val short = raw.substringBefore('-').substringBefore('_')
        if (short.length == 2 && short.all { it in 'a'..'z' }) return short
        return BY_NAME[short]
    }
}

/** Real Android ML Kit Translation implementation. Never logs form text. */
object MlKitFormTranslator : OnDeviceTranslator {
    override fun playServicesReady(ctx: Context): Boolean = runCatching {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(ctx.applicationContext) == ConnectionResult.SUCCESS
    }.getOrDefault(false)

    override fun supportsLanguage(languageName: String): String? {
        val tag = FormLanguageCodes.toBcp47(languageName) ?: return null
        return runCatching { TranslateLanguage.fromLanguageTag(tag) }.getOrNull()
    }

    override suspend fun availability(sourceCode: String, targetCode: String): OnDeviceAvailability {
        return try {
            val mgr = RemoteModelManager.getInstance()
            val srcReady = mgr.isModelDownloaded(TranslateRemoteModel.Builder(sourceCode).build()).awaitResult()
            val dstReady = mgr.isModelDownloaded(TranslateRemoteModel.Builder(targetCode).build()).awaitResult()
            if (srcReady && dstReady) OnDeviceAvailability.Ready else OnDeviceAvailability.NeedsDownload
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            OnDeviceAvailability.Unavailable
        }
    }

    override suspend fun download(sourceCode: String, targetCode: String): Boolean {
        return try {
            val mgr = RemoteModelManager.getInstance()
            val conditions = DownloadConditions.Builder().build()
            mgr.download(TranslateRemoteModel.Builder(sourceCode).build(), conditions).awaitDone()
            mgr.download(TranslateRemoteModel.Builder(targetCode).build(), conditions).awaitDone()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    override suspend fun translate(
        sourceCode: String,
        targetCode: String,
        fields: List<FormField>,
    ): OnDeviceResult {
        // Double-guard: locked and signature fields are never passed to ML Kit.
        val safeFields = FormTranslate.translatableFields(fields, targetCode)
        if (safeFields.isEmpty()) return OnDeviceResult(emptyMap(), emptySet())
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(sourceCode)
            .setTargetLanguage(targetCode)
            .build()
        val client = runCatching { Translation.getClient(options) }.getOrNull()
            ?: return OnDeviceResult(emptyMap(), safeFields.map { it.id }.toSet())
        val translated = linkedMapOf<String, FormTranslate.RawTranslation>()
        val failed = mutableSetOf<String>()
        try {
            for (f in safeFields) {
                kotlin.coroutines.coroutineContext.ensureActive()
                try {
                    val label = client.translate(f.printedLabel).awaitResult()
                    val opts = f.options.map { opt -> client.translate(opt).awaitResult() }
                    translated[f.id] = FormTranslate.RawTranslation(label, opts)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    failed += f.id
                }
            }
        } finally {
            runCatching { client.close() }
        }
        return OnDeviceResult(translated, failed)
    }

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result ->
            if (cont.isActive) cont.resume(result)
        }
        addOnFailureListener { error ->
            if (cont.isActive) cont.resumeWithException(error)
        }
        addOnCanceledListener {
            cont.cancel()
        }
    }

    private suspend fun Task<Void>.awaitDone() = suspendCancellableCoroutine<Unit> { cont ->
        addOnSuccessListener {
            if (cont.isActive) cont.resume(Unit)
        }
        addOnFailureListener { error ->
            if (cont.isActive) cont.resumeWithException(error)
        }
        addOnCanceledListener {
            cont.cancel()
        }
    }
}
