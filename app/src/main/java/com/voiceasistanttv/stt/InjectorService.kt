package com.voiceasistanttv.stt

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Writes the transcribed text into the focused editable field (ACTION_SET_TEXT).
 * It listens to / reads no events; it only finds the focused field when an utterance has ended.
 * If it is not enabled, the app copies the text to the clipboard.
 */
class InjectorService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        Config.init(this)
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** Called when the listening screen closes; waits briefly so that the app underneath can take focus back. */
    fun insertLater(text: String) = attempt(text, 0)

    private fun attempt(text: String, n: Int) {
        handler.postDelayed({
            if (tryInsert(text)) return@postDelayed
            if (n < MAX_TRIES) {
                attempt(text, n + 1)
            } else {
                TextDelivery.copyToClipboard(this, text)
                TextDelivery.toast(this, Lang.s(R.string.toast_no_field_copied, text))
            }
        }, if (n == 0) 400L else 250L)
    }

    private fun tryInsert(text: String): Boolean {
        val node = findInputNode() ?: return false
        val showingHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText
        val existing = if (showingHint) "" else node.text?.toString().orEmpty()
        val newText =
            if (Config.insertMode == Config.INSERT_REPLACE || existing.isBlank()) text
            else existing.trimEnd() + " " + text

        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false

        val sel = Bundle()
        sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, newText.length)
        sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, newText.length)
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)

        if (Config.autoSubmit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            handler.postDelayed({
                node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }, 200L)
        }
        return true
    }

    private fun findInputNode(): AccessibilityNodeInfo? {
        val roots = ArrayList<AccessibilityNodeInfo>()
        try {
            for (w in windows.sortedByDescending { it.layer }) {
                w.root?.let { roots.add(it) }
            }
        } catch (_: Exception) {
        }
        rootInActiveWindow?.let { roots.add(it) }

        for (root in roots) {
            if (root.packageName?.toString() == packageName) continue // skip our own listening screen
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null && focused.isEditable) return focused
            firstFocusedEditable(root)?.let { return it }
        }
        return null
    }

    /** Walks the tree with a bounded number of nodes and finds the first focused, editable node. */
    private fun firstFocusedEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_NODES) {
            val n = stack.removeLast()
            visited++
            if (n.isEditable && (n.isFocused || n.isAccessibilityFocused)) return n
            for (i in n.childCount - 1 downTo 0) {
                n.getChild(i)?.let { stack.addLast(it) }
            }
        }
        return null
    }

    // ---- Filling another app's search box ("Search in <app>" of the TV search providers) ----

    private enum class Fill { DONE, WAIT, STOP }

    /**
     * After an app's search screen was opened for [text]: waits for an empty editable field in that app's window and writes
     * the text into it (then Enter). For apps that open their search page but ignore the text they were given (Hotstar).
     * Retries for a while, because a profile picker may come first; never overwrites a field that already has text and
     * stops when another app comes to the front.
     */
    fun fillSearch(pkg: String, text: String) {
        handler.removeCallbacksAndMessages(FILL_TOKEN)
        fillAttempt(pkg, text, 0)
    }

    private fun fillAttempt(pkg: String, text: String, n: Int) {
        handler.postAtTime({
            when (tryFill(pkg, text, n)) {
                Fill.WAIT -> if (n < FILL_TRIES) fillAttempt(pkg, text, n + 1) else android.util.Log.i(TAG, "fill: $pkg: no empty search field appeared")
                Fill.DONE -> android.util.Log.i(TAG, "fill: $pkg: search text written")
                Fill.STOP -> android.util.Log.i(TAG, "fill: $pkg: stopped")
            }
        }, FILL_TOKEN, android.os.SystemClock.uptimeMillis() + FILL_STEP_MS)
    }

    private fun tryFill(pkg: String, text: String, n: Int): Fill {
        val active = rootInActiveWindow?.packageName?.toString()
        // Another app took over (not the target, not our own closing screen): the user went elsewhere.
        if (active != null && active != pkg && active != packageName && n > FILL_GRACE) return Fill.STOP
        val roots = ArrayList<AccessibilityNodeInfo>()
        try {
            for (w in windows) w.root?.takeIf { it.packageName?.toString() == pkg }?.let { roots.add(it) }
        } catch (_: Exception) {
        }
        if (roots.isEmpty()) rootInActiveWindow?.takeIf { it.packageName?.toString() == pkg }?.let { roots.add(it) }
        for (root in roots) {
            val node = firstEditable(root) ?: continue
            val hint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText
            val current = if (hint) "" else node.text?.toString().orEmpty()
            if (current.isNotBlank()) return if (current.trim().equals(text.trim(), true)) Fill.DONE else Fill.STOP
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle()
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return Fill.WAIT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                handler.postDelayed({
                    node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }, 300L)
            }
            return Fill.DONE
        }
        return Fill.WAIT
    }

    /** The first editable node (bounded walk). */
    private fun firstEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_NODES) {
            val n = stack.removeFirst()
            visited++
            if (n.isEditable && n.isVisibleToUser) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.addLast(it) }
        }
        return null
    }

    companion object {
        private const val TAG = "VoiceTV"
        private val FILL_TOKEN = Any()
        private const val FILL_STEP_MS = 700L
        private const val FILL_TRIES = 40 // ~28 s: room for a profile picker
        private const val FILL_GRACE = 6 // ~4 s in which our own screen may still be in front
        private const val MAX_TRIES = 6
        private const val MAX_NODES = 2000

        @Volatile
        var instance: InjectorService? = null

        /** Presses "Home" through the accessibility service, if it is on. True if the press was sent. */
        fun goHome(): Boolean = try {
            instance?.performGlobalAction(GLOBAL_ACTION_HOME) == true
        } catch (_: Exception) {
            false
        }
    }
}
