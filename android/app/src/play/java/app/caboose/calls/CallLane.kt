package app.caboose.calls

import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.Composable

/** The play flavor has no calls feature: nothing is declared, read, shown or mentioned. See docs/reference/play-policy.md. */
object CallLane {
    const val available = false
    fun posted(svc: NotificationListenerService, sbn: StatusBarNotification) {}
    fun removed(svc: NotificationListenerService, sbn: StatusBarNotification) {}

    @Suppress("UNUSED_PARAMETER") fun state(ctx: Context): String = ""
    @Suppress("UNUSED_PARAMETER") fun open(ctx: Context) {}

    @Composable
    fun SettingsRow() {}
}
