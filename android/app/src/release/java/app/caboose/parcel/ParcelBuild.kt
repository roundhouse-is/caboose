package app.caboose.parcel

import android.content.Context
import android.content.Intent

/** Release builds have no seed. */
object ParcelBuild {
    fun read(ctx: Context, intent: Intent): Long = 0
}
