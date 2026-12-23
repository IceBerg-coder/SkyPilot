package com.skypilot.agent.accessibility

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.skypilot.agent.util.UiNodeSnapshot
import com.skypilot.agent.util.UiTreeFormatter
import com.skypilot.agent.util.UiTreeSnapshot

/**
 * Walks Android's AccessibilityNodeInfo tree and extracts a compact, deduplicated list
 * of visible interactive & informative nodes normalized to the 0..999 coordinate grid.
 */
object AccessibilityNodeExtractor {

    private const val MAX_TRAVERSED = 600
    private const val MAX_COLLECTED = 110

    fun extract(
        root: AccessibilityNodeInfo?,
        fallbackPackage: String,
        screenWidth: Int,
        screenHeight: Int
    ): UiTreeSnapshot {
        if (root == null) {
            return UiTreeSnapshot(fallbackPackage, screenWidth, screenHeight, emptyList(), 0)
        }

        val collected = mutableListOf<UiNodeSnapshot>()
        val seenKeys = HashSet<String>()
        var visited = 0
        val rect = Rect()

        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || visited >= MAX_TRAVERSED || collected.size >= MAX_COLLECTED) return
            visited++

            val visible = node.isVisibleToUser
            if (!visible) return

            node.getBoundsInScreen(rect)
            val validBounds = rect.width() > 4 && rect.height() > 4 &&
                rect.right > 0 && rect.bottom > 0 &&
                rect.left < screenWidth && rect.top < screenHeight

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val viewId = node.viewIdResourceName?.trim().orEmpty()
            val clickable = node.isClickable
            val editable = node.isEditable
            val scrollable = node.isScrollable
            val checkable = node.isCheckable
            val checked = if (checkable) node.isChecked else null
            val focused = node.isFocused

            val isInteresting = validBounds && (
                clickable || editable || scrollable || checkable ||
                    text.isNotEmpty() || desc.isNotEmpty()
                )

            if (isInteresting) {
                val l = UiTreeFormatter.normalizeCoord(rect.left, screenWidth)
                val t = UiTreeFormatter.normalizeCoord(rect.top, screenHeight)
                val r = UiTreeFormatter.normalizeCoord(rect.right, screenWidth)
                val b = UiTreeFormatter.normalizeCoord(rect.bottom, screenHeight)
                val dedupeKey = "${text.take(24)}|${desc.take(24)}|$l,$t,$r,$b|$clickable|$editable"
                if (seenKeys.add(dedupeKey)) {
                    collected.add(
                        UiNodeSnapshot(
                            index = collected.size,
                            role = UiTreeFormatter.simplifyClassName(node.className?.toString()),
                            text = text,
                            contentDesc = desc,
                            viewId = viewId,
                            left = l,
                            top = t,
                            right = r,
                            bottom = b,
                            clickable = clickable,
                            editable = editable,
                            scrollable = scrollable,
                            checked = checked,
                            focused = focused
                        )
                    )
                }
            }

            val count = node.childCount
            for (i in 0 until count) {
                if (visited >= MAX_TRAVERSED || collected.size >= MAX_COLLECTED) break
                val child = node.getChild(i) ?: continue
                walk(child)
            }
        }

        walk(root)
        val pkg = root.packageName?.toString()?.takeIf { it.isNotBlank() } ?: fallbackPackage
        return UiTreeSnapshot(
            packageName = pkg,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            nodes = collected,
            totalVisited = visited
        )
    }

    /**
     * Fallback click helper for OEM screens or dialogs where dispatchGesture returns false:
     * finds the smallest clickable node containing (pixelX, pixelY) and triggers ACTION_CLICK.
     */
    fun performNodeClickAt(
        root: AccessibilityNodeInfo?,
        pixelX: Float,
        pixelY: Float
    ): Boolean {
        if (root == null) return false
        var bestNode: AccessibilityNodeInfo? = null
        var bestArea = Int.MAX_VALUE
        val rect = Rect()
        val px = pixelX.toInt()
        val py = pixelY.toInt()

        fun search(node: AccessibilityNodeInfo?) {
            if (node == null || !node.isVisibleToUser) return
            node.getBoundsInScreen(rect)
            if (rect.contains(px, py)) {
                val area = rect.width() * rect.height()
                if (node.isClickable && area in 1 until bestArea) {
                    bestArea = area
                    bestNode = node
                }
                for (i in 0 until node.childCount) {
                    search(node.getChild(i))
                }
            }
        }

        search(root)
        val target = bestNode ?: return false
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }
}
