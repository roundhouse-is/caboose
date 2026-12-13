package app.caboose.automation

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/** Scaffold for the screen lane. It receives no events (see res/xml/screen_service.xml) and drives nothing. */
class ScreenService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}
