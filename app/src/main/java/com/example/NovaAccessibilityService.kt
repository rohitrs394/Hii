package com.example

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.Log
import android.view.accessibility.AccessibilityEvent

class NovaAccessibilityService : AccessibilityService() {

    companion object {
        private var instance: NovaAccessibilityService? = null

        fun getInstance(): NovaAccessibilityService? {
            return instance
        }
    }

    override fun onServiceConnected() {
        instance = this
        Log.d("NOVA", "Accessibility Service Connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Handle accessibility events if needed
    }

    override fun onInterrupt() {
        Log.d("NOVA", "Accessibility Service Interrupted")
        if (instance == this) {
            instance = null
        }
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance == this) {
            instance = null
        }
        return super.onUnbind(intent)
    }

    fun performTap(x: Float, y: Float): Boolean {
        val path = Path()
        path.moveTo(x, y)
        val gestureBuilder = GestureDescription.Builder()
        gestureBuilder.addStroke(GestureDescription.StrokeDescription(path, 0, 100))
        return dispatchGesture(gestureBuilder.build(), null, null)
    }

    fun performSwipe(startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long = 300): Boolean {
        val path = Path()
        path.moveTo(startX, startY)
        path.lineTo(endX, endY)
        val gestureBuilder = GestureDescription.Builder()
        gestureBuilder.addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
        return dispatchGesture(gestureBuilder.build(), null, null)
    }

    fun performGlobalBack(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    fun performGlobalHome(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_HOME)
    }

    fun performGlobalRecents(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_RECENTS)
    }

    fun performGlobalNotifications(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    }

    fun scanScreenText(): String {
        val rootNode = rootInActiveWindow ?: return "Screen elements currently unreadable or locked."
        val builder = StringBuilder()
        traverseNodes(rootNode, builder)
        val result = builder.toString().trim()
        return if (result.isEmpty()) "Screen is currently empty of readable text." else result
    }

    private fun traverseNodes(node: android.view.accessibility.AccessibilityNodeInfo?, builder: StringBuilder) {
        if (node == null) return
        val textVal = node.text
        val contentDescription = node.contentDescription
        val label = when {
            textVal != null && textVal.toString().trim().isNotEmpty() -> textVal.toString().trim()
            contentDescription != null && contentDescription.toString().trim().isNotEmpty() -> contentDescription.toString().trim()
            else -> null
        }
        
        if (label != null) {
            val bounds = android.graphics.Rect()
            node.getBoundsInScreen(bounds)
            if (!bounds.isEmpty) {
                val centerX = bounds.centerX()
                val centerY = bounds.centerY()
                builder.append("- \"").append(label).append("\" [Tap Coords: ").append(centerX).append(",").append(centerY).append("]\n")
            } else {
                builder.append("- \"").append(label).append("\"\n")
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            traverseNodes(child, builder)
        }
    }
}
