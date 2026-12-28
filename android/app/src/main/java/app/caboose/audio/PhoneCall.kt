package app.caboose.audio

import android.content.Context
import android.media.AudioManager
import android.os.Build
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Whether a phone call has the microphone. What is said in it is for somebody else. */
object PhoneCall {
    /** Below Android 12 nobody tells of a change, so a call is only seen where one goes on at the beginning. Android gives the microphone to the call there too. */
    fun on(ctx: Context): Flow<Boolean> = callbackFlow {
        val audio = ctx.getSystemService(AudioManager::class.java)
        fun calls(mode: Int) = mode == AudioManager.MODE_IN_CALL
        trySend(calls(audio.mode))
        if (Build.VERSION.SDK_INT >= 31) {
            val l = AudioManager.OnModeChangedListener { trySend(calls(it)) }
            audio.addOnModeChangedListener({ it.run() }, l)
            awaitClose { audio.removeOnModeChangedListener(l) }
        } else awaitClose {}
    }.distinctUntilChanged()
}
