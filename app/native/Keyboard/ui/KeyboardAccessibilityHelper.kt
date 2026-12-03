package com.package.name.keyboard.ui

import android.content.Context
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.view.accessibility.AccessibilityEvent
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import com.package.name.R
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.models.GutterAction
import com.package.name.keyboard.models.GutterActionHitbox
import com.package.name.keyboard.models.KeyHitbox
import com.package.name.keyboard.models.KeyRole
import com.package.name.keyboard.models.KeyboardHitboxGrid
import kotlin.math.roundToInt

internal class KeyboardAccessibilityHelper(
    private val hostView: View,
    private val context: Context,
    private val onKeyClick: (KeyHitbox) -> Unit,
    private val onKeyLongPress: (KeyHitbox) -> Boolean,
    private val onGutterClick: (GutterActionHitbox) -> Unit,
    private val isVoiceInputEnabled: () -> Boolean = { true },
) : ExploreByTouchHelper(hostView) {

    @Volatile
    private var currentGrid: KeyboardHitboxGrid? = null

    @Volatile
    private var currentCapsMode: CustomKeyboard.CapsMode = CustomKeyboard.CapsMode.OFF

    fun updateState(grid: KeyboardHitboxGrid?, capsMode: CustomKeyboard.CapsMode) {
        currentGrid = grid
        currentCapsMode = capsMode
        invalidateRoot()
    }

    public override fun getVirtualViewAt(x: Float, y: Float): Int {
        val grid = currentGrid ?: return INVALID_ID
        val gutterActions = grid.gutterActions
        for (i in gutterActions.indices) {
            if (i >= MAX_GUTTER_NODES) break
            if (gutterActions[i].bounds.contains(x, y)) {
                return GUTTER_ID_BASE + i
            }
        }
        val keys = grid.keys
        for (i in keys.indices) {
            if (i >= GUTTER_ID_BASE) break
            if (keys[i].bounds.contains(x, y)) {
                return i
            }
        }
        val nearest = grid.hitTestKey(x, y) ?: return INVALID_ID
        val idx = keys.indexOf(nearest)
        return if (idx in 0 until GUTTER_ID_BASE) idx else INVALID_ID
    }

    public override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
        val grid = currentGrid ?: return
        val keyCount = minOf(grid.keys.size, GUTTER_ID_BASE)
        for (i in 0 until keyCount) {
            virtualViewIds.add(i)
        }
        val gutterCount = minOf(grid.gutterActions.size, MAX_GUTTER_NODES)
        for (i in 0 until gutterCount) {
            virtualViewIds.add(GUTTER_ID_BASE + i)
        }
    }

    public override fun onPopulateNodeForVirtualView(
        virtualViewId: Int,
        node: AccessibilityNodeInfoCompat,
    ) {
        val grid = currentGrid
        if (grid == null) {
            node.contentDescription = ""
            node.setBoundsInParent(Rect(0, 0, 1, 1))
            return
        }

        if (virtualViewId >= GUTTER_ID_BASE) {
            val gutterIdx = virtualViewId - GUTTER_ID_BASE
            val gutterItem = grid.gutterActions.getOrNull(gutterIdx)
            if (gutterItem == null) {
                node.contentDescription = ""
                node.setBoundsInParent(Rect(0, 0, 1, 1))
                return
            }
            node.setBoundsInParent(toNonEmptyRect(gutterItem.bounds))
            node.contentDescription = resolveGutterDescription(gutterItem.action)
            node.roleDescription = context.getString(R.string.a11y_role_button)
            node.className = "android.widget.Button"
            node.isEnabled = true
            node.isClickable = true
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
            return
        }

        val key = grid.keys.getOrNull(virtualViewId)
        if (key == null) {
            node.contentDescription = ""
            node.setBoundsInParent(Rect(0, 0, 1, 1))
            return
        }

        node.setBoundsInParent(toNonEmptyRect(key.bounds))
        node.contentDescription = resolveKeyDescription(key)
        node.roleDescription = context.getString(R.string.a11y_role_key)
        node.className = "android.widget.Button"
        node.isEnabled = true
        node.isClickable = true
        node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)

        if (key.lowerKey == "caps") {
            node.isCheckable = true
            node.isChecked = currentCapsMode != CustomKeyboard.CapsMode.OFF
        }

        val supportsLongClick =
            key.hints.isNotEmpty() ||
                key.role == KeyRole.BACKSPACE ||
                key.role == KeyRole.SPACE ||
                (key.lowerKey == "," && isVoiceInputEnabled()) ||
                key.lowerKey == "enter" ||
                key.lowerKey == "caps"
        if (supportsLongClick) {
            node.isLongClickable = true
            node.addAction(AccessibilityNodeInfoCompat.ACTION_LONG_CLICK)
        }
    }

    public override fun onPerformActionForVirtualView(
        virtualViewId: Int,
        action: Int,
        arguments: Bundle?,
    ): Boolean {
        val grid = currentGrid ?: return false
        if (virtualViewId >= GUTTER_ID_BASE) {
            val gutterItem = grid.gutterActions.getOrNull(virtualViewId - GUTTER_ID_BASE) ?: return false
            if (action == AccessibilityNodeInfoCompat.ACTION_CLICK) {
                onGutterClick(gutterItem)
                sendEventForVirtualView(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED)
                return true
            }
            return false
        }

        val key = grid.keys.getOrNull(virtualViewId) ?: return false
        return when (action) {
            AccessibilityNodeInfoCompat.ACTION_CLICK -> {
                onKeyClick(key)
                sendEventForVirtualView(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED)
                true
            }
            AccessibilityNodeInfoCompat.ACTION_LONG_CLICK -> {
                val handled = onKeyLongPress(key)
                if (handled) {
                    sendEventForVirtualView(virtualViewId, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED)
                }
                handled
            }
            else -> false
        }
    }

    private fun resolveGutterDescription(action: GutterAction): String {
        return when (action) {
            GutterAction.EXPAND_FULL -> context.getString(R.string.a11y_gutter_expand)
            GutterAction.FLIP_SIDE -> context.getString(R.string.a11y_gutter_flip)
            GutterAction.OPEN_EDITING -> context.getString(R.string.a11y_gutter_editing)
        }
    }

    private fun resolveKeyDescription(key: KeyHitbox): String {
        return when (key.lowerKey) {
            "caps" -> when (currentCapsMode) {
                CustomKeyboard.CapsMode.OFF -> context.getString(R.string.a11y_caps_off)
                CustomKeyboard.CapsMode.SINGLE -> context.getString(R.string.a11y_caps_single)
                CustomKeyboard.CapsMode.LOCK -> context.getString(R.string.a11y_caps_lock)
            }
            "backspace" -> context.getString(R.string.key_backspace)
            "enter" -> context.getString(R.string.key_enter)
            "tab" -> context.getString(R.string.key_tab)
            "space" -> context.getString(R.string.key_space)
            "123" -> context.getString(R.string.a11y_mode_symbols)
            "abc" -> context.getString(R.string.a11y_mode_letters)
            "{&=" -> context.getString(R.string.a11y_mode_special)
            "dpad_up" -> context.getString(R.string.a11y_dpad_up)
            "dpad_down" -> context.getString(R.string.a11y_dpad_down)
            "dpad_left" -> context.getString(R.string.a11y_dpad_left)
            "dpad_right" -> context.getString(R.string.a11y_dpad_right)
            "select" -> context.getString(R.string.editing_select)
            "select_all" -> context.getString(R.string.editing_select_all)
            "home" -> context.getString(R.string.editing_home)
            "end" -> context.getString(R.string.editing_end)
            "doc_start" -> context.getString(R.string.editing_doc_start)
            "doc_end" -> context.getString(R.string.editing_doc_end)
            "undo" -> context.getString(R.string.editing_undo)
            "redo" -> context.getString(R.string.editing_redo)
            "paste" -> context.getString(R.string.btn_paste)
            else -> {
                val baseLabel = key.displayLabel.ifBlank { key.rawKey }
                if (key.hints.isNotEmpty()) {
                    context.getString(R.string.a11y_accents_available, baseLabel)
                } else {
                    baseLabel
                }
            }
        }
    }

    private fun toNonEmptyRect(rectF: RectF): Rect {
        val left = rectF.left.roundToInt()
        val top = rectF.top.roundToInt()
        val right = rectF.right.roundToInt().coerceAtLeast(left + 1)
        val bottom = rectF.bottom.roundToInt().coerceAtLeast(top + 1)
        return Rect(left, top, right, bottom)
    }

    companion object {
        const val GUTTER_ID_BASE = 1000
        const val MAX_GUTTER_NODES = 100
    }
}
