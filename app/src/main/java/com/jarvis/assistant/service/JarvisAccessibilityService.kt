package com.jarvis.assistant.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

data class ScreenElement(
    val index: Int,
    val text: String,
    val contentDesc: String,
    val className: String,
    val clickable: Boolean,
    val editable: Boolean,
    val isPassword: Boolean,
    val bounds: Rect
)

class JarvisAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Passive inspection on demand only
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    fun getForegroundPackage(): String {
        return rootInActiveWindow?.packageName?.toString().orEmpty()
    }

    fun isSensitiveAppForeground(): Boolean {
        val pkg = getForegroundPackage().lowercase()
        if (pkg.isBlank()) return false
        return SENSITIVE_PACKAGE_KEYWORDS.any { pkg.contains(it) }
    }

    fun inspectVisibleElements(maxElements: Int = 35): Result<Pair<String, List<ScreenElement>>> {
        val root = rootInActiveWindow
            ?: return Result.failure(IllegalStateException("No active screen window available."))
        val pkg = root.packageName?.toString().orEmpty()
        if (isSensitiveAppForeground()) {
            return Result.failure(
                SecurityException("Blocked: JARVIS will not inspect banking, payment, wallet, or password-manager apps.")
            )
        }
        val elements = mutableListOf<ScreenElement>()
        traverseNodes(root, elements, maxElements)
        return Result.success(pkg to elements)
    }

    private fun traverseNodes(
        node: AccessibilityNodeInfo?,
        out: MutableList<ScreenElement>,
        maxElements: Int
    ) {
        if (node == null || out.size >= maxElements) return
        if (node.isVisibleToUser) {
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val rect = Rect().apply { node.getBoundsInScreen(this) }
            val meaningful = text.isNotEmpty() || desc.isNotEmpty() || node.isClickable || node.isEditable
            if (meaningful && !rect.isEmpty) {
                out.add(
                    ScreenElement(
                        index = out.size,
                        text = if (node.isPassword) "[PASSWORD_FIELD]" else text.take(80),
                        contentDesc = desc.take(80),
                        className = node.className?.toString()?.substringAfterLast('.') ?: "View",
                        clickable = node.isClickable,
                        editable = node.isEditable,
                        isPassword = node.isPassword,
                        bounds = rect
                    )
                )
            }
        }
        for (i in 0 until node.childCount) {
            if (out.size >= maxElements) break
            traverseNodes(node.getChild(i), out, maxElements)
        }
    }

    suspend fun tapByTarget(targetText: String?, x: Float?, y: Float?): Result<String> {
        if (isSensitiveAppForeground()) {
            return Result.failure(SecurityException("Blocked on banking/payment/password apps."))
        }
        val root = rootInActiveWindow
            ?: return Result.failure(IllegalStateException("No active screen to tap."))

        if (!targetText.isNullOrBlank()) {
            val node = findNodeByTextOrDesc(root, targetText.trim())
                ?: return Result.failure(IllegalArgumentException("Element \"$targetText\" not found on screen."))
            if (node.isPassword) {
                return Result.failure(SecurityException("Blocked: cannot interact with password fields."))
            }
            val clickableNode = findClickableAncestor(node)
            if (clickableNode != null && clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return Result.success("Tapped \"$targetText\".")
            }
            val rect = Rect().apply { node.getBoundsInScreen(this) }
            if (!rect.isEmpty) {
                val ok = dispatchTapGesture(rect.exactCenterX(), rect.exactCenterY())
                return if (ok) {
                    Result.success("Tapped \"$targetText\" at (${rect.centerX()}, ${rect.centerY()}).")
                } else {
                    Result.failure(IllegalStateException("Tap gesture failed on \"$targetText\"."))
                }
            }
            return Result.failure(IllegalStateException("Element \"$targetText\" could not be clicked."))
        }

        if (x != null && y != null) {
            val ok = dispatchTapGesture(x, y)
            return if (ok) {
                Result.success("Tapped screen coordinates ($x, $y).")
            } else {
                Result.failure(IllegalStateException("Tap gesture failed."))
            }
        }
        return Result.failure(IllegalArgumentException("Provide target text or x/y coordinates to tap."))
    }

    fun typeTextIntoFocusedOrTarget(text: String, targetFieldHint: String?): Result<String> {
        if (isSensitiveAppForeground()) {
            return Result.failure(SecurityException("Blocked: JARVIS will not type into banking, payment, or password apps."))
        }
        if (containsSensitiveCredentialPattern(text)) {
            return Result.failure(SecurityException("Blocked: JARVIS never enters PINs, CVVs, or card secrets."))
        }
        val root = rootInActiveWindow
            ?: return Result.failure(IllegalStateException("No active window available."))

        val targetNode = if (!targetFieldHint.isNullOrBlank()) {
            findEditableNode(root, targetFieldHint.trim())
        } else {
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirstEditable(root)
        } ?: return Result.failure(IllegalStateException("No permitted editable text field found."))

        if (targetNode.isPassword || isSensitiveFieldHint(targetNode)) {
            return Result.failure(SecurityException("Blocked: target field is a password, PIN, or financial field."))
        }

        targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return if (ok) {
            Result.success("Entered text into permitted field.")
        } else {
            Result.failure(IllegalStateException("Field rejected text entry."))
        }
    }

    suspend fun scrollDirection(direction: String): Result<String> {
        if (isSensitiveAppForeground()) {
            return Result.failure(SecurityException("Blocked on sensitive financial/password apps."))
        }
        val root = rootInActiveWindow
            ?: return Result.failure(IllegalStateException("No active screen to scroll."))

        val action = when (direction.lowercase()) {
            "down", "forward", "next" -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            "up", "backward", "previous" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        }
        val scrollable = findScrollableNode(root)
        if (scrollable != null && scrollable.performAction(action)) {
            return Result.success("Scrolled $direction.")
        }

        // Gesture fallback
        val dm = resources.displayMetrics
        val cx = dm.widthPixels * 0.5f
        val startY = if (direction.equals("up", true)) dm.heightPixels * 0.30f else dm.heightPixels * 0.72f
        val endY = if (direction.equals("up", true)) dm.heightPixels * 0.72f else dm.heightPixels * 0.30f
        val path = Path().apply {
            moveTo(cx, startY)
            lineTo(cx, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 280L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val deferred = CompletableDeferred<Boolean>()
        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                deferred.complete(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                deferred.complete(false)
            }
        }, null)
        if (!dispatched) return Result.failure(IllegalStateException("Scroll gesture could not be dispatched."))
        val ok = withTimeoutOrNull(1200L) { deferred.await() } ?: false
        return if (ok) Result.success("Scrolled $direction.") else Result.failure(IllegalStateException("Scroll failed."))
    }

    fun pressSystemKey(keyName: String): Result<String> {
        val action = when (keyName.lowercase()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents", "recent" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            else -> return Result.failure(IllegalArgumentException("Unsupported key: $keyName"))
        }
        val ok = performGlobalAction(action)
        return if (ok) Result.success("Pressed $keyName.") else Result.failure(IllegalStateException("System key $keyName failed."))
    }

    private suspend fun dispatchTapGesture(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val deferred = CompletableDeferred<Boolean>()
        val started = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                deferred.complete(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                deferred.complete(false)
            }
        }, null)
        if (!started) return false
        return withTimeoutOrNull(1000L) { deferred.await() } ?: false
    }

    private fun findNodeByTextOrDesc(root: AccessibilityNodeInfo, query: String): AccessibilityNodeInfo? {
        val q = query.lowercase()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val text = cur.text?.toString()?.lowercase().orEmpty()
            val desc = cur.contentDescription?.toString()?.lowercase().orEmpty()
            if ((text.contains(q) || desc.contains(q)) && cur.isVisibleToUser) {
                return cur
            }
            for (i in 0 until cur.childCount) {
                cur.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var cur = node
        while (cur != null) {
            if (cur.isClickable) return cur
            cur = cur.parent
        }
        return null
    }

    private fun findEditableNode(root: AccessibilityNodeInfo, hint: String): AccessibilityNodeInfo? {
        val q = hint.lowercase()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur.isEditable && cur.isVisibleToUser) {
                val h = cur.hintText?.toString()?.lowercase().orEmpty()
                val t = cur.text?.toString()?.lowercase().orEmpty()
                val d = cur.contentDescription?.toString()?.lowercase().orEmpty()
                if (h.contains(q) || t.contains(q) || d.contains(q)) return cur
            }
            for (i in 0 until cur.childCount) {
                cur.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun findFirstEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur.isEditable && cur.isVisibleToUser && !cur.isPassword) return cur
            for (i in 0 until cur.childCount) {
                cur.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun findScrollableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur.isScrollable && cur.isVisibleToUser) return cur
            for (i in 0 until cur.childCount) {
                cur.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun isSensitiveFieldHint(node: AccessibilityNodeInfo): Boolean {
        val combined = listOfNotNull(
            node.hintText?.toString(),
            node.contentDescription?.toString(),
            node.viewIdResourceName
        ).joinToString(" ").lowercase()
        return listOf("password", "passcode", "pin", "cvv", "cvc", "otp", "card number", "ssn", "secret")
            .any { combined.contains(it) }
    }

    private fun containsSensitiveCredentialPattern(text: String): Boolean {
        val trimmed = text.trim()
        // Reject raw 13-19 digit card numbers
        val digitsOnly = trimmed.filter { it.isDigit() }
        return digitsOnly.length in 13..19 && trimmed.replace(" ", "").replace("-", "").all { it.isDigit() }
    }

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set

        fun isEnabled(): Boolean = instance != null

        private val SENSITIVE_PACKAGE_KEYWORDS = listOf(
            "bank", "wallet", "pay", "gpay", "phonepe", "paytm", "bhim",
            "upi", "venmo", "cashapp", "paypal", "stripe", "coinbase",
            "binance", "1password", "bitwarden", "lastpass", "keepass",
            "dashlane", "authenticator", "credential", "keychain", "chase",
            "hdfc", "icici", "sbi", "axis", "kotak"
        )
    }
}
