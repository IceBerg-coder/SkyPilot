package com.skypilot.agent.util

/**
 * Compact, normalized (0..999) representation of a visible Android UI node
 * inspired by minitap-ai/mobile-use's Contextor agent.
 */
data class UiNodeSnapshot(
    val index: Int,
    val role: String,
    val text: String,
    val contentDesc: String,
    val viewId: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checked: Boolean?,
    val focused: Boolean
) {
    val centerX: Int get() = ((left + right) / 2).coerceIn(0, 999)
    val centerY: Int get() = ((top + bottom) / 2).coerceIn(0, 999)
}

data class UiTreeSnapshot(
    val packageName: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val nodes: List<UiNodeSnapshot>,
    val totalVisited: Int = nodes.size
) {
    val signature: String by lazy {
        val sb = StringBuilder()
        sb.append(packageName).append('|').append(nodes.size).append('|')
        for (n in nodes) {
            sb.append(n.role).append(':')
                .append(n.text.take(24)).append(':')
                .append(n.contentDesc.take(24)).append(':')
                .append(n.left).append(',').append(n.top).append(',')
                .append(n.right).append(',').append(n.bottom)
                .append(if (n.checked == true) 'C' else '-')
                .append(';')
        }
        sb.toString().hashCode().toString(16)
    }
}

object UiTreeFormatter {
    fun formatCompact(snapshot: UiTreeSnapshot, maxNodes: Int = 90): String {
        if (snapshot.nodes.isEmpty()) {
            return "UI Tree (pkg=${snapshot.packageName.ifBlank { "unknown" }}): no accessible nodes (may be WebView/game/canvas — rely on screenshot)."
        }
        val shown = snapshot.nodes.take(maxNodes)
        val sb = StringBuilder()
        sb.appendLine("UI Tree (pkg=${snapshot.packageName.ifBlank { "unknown" }}, nodes=${shown.size}/${snapshot.nodes.size}, coords 0-999):")
        for (n in shown) {
            val labelParts = buildList {
                if (n.text.isNotBlank()) add("text=\"${clean(n.text, 48)}\"")
                if (n.contentDesc.isNotBlank() && !n.contentDesc.equals(n.text, ignoreCase = true)) {
                    add("desc=\"${clean(n.contentDesc, 48)}\"")
                }
                if (n.viewId.isNotBlank()) add("id=${n.viewId.substringAfterLast('/')}")
            }
            val flags = buildList {
                if (n.clickable) add("click")
                if (n.editable) add("edit")
                if (n.scrollable) add("scroll")
                if (n.focused) add("focus")
                if (n.checked == true) add("checked")
                if (n.checked == false) add("unchecked")
            }
            sb.append("#${n.index} ${n.role} @(${n.centerX},${n.centerY}) [${n.left},${n.top},${n.right},${n.bottom}]")
            if (labelParts.isNotEmpty()) sb.append(" ").append(labelParts.joinToString(" "))
            if (flags.isNotEmpty()) sb.append(" {").append(flags.joinToString(",")).append("}")
            sb.appendLine()
        }
        return sb.toString().trimEnd()
    }

    fun normalizeCoord(pixel: Int, screenSize: Int): Int {
        if (screenSize <= 1) return 0
        return ((pixel.toDouble() / screenSize.toDouble()) * 1000.0).toInt().coerceIn(0, 999)
    }

    fun simplifyClassName(rawClass: String?): String {
        val simple = rawClass?.substringAfterLast('.')?.trim().orEmpty()
        return when {
            simple.isEmpty() -> "View"
            simple.contains("EditText", ignoreCase = true) -> "Input"
            simple.contains("Button", ignoreCase = true) -> "Button"
            simple.contains("CheckBox", ignoreCase = true) -> "CheckBox"
            simple.contains("Switch", ignoreCase = true) -> "Switch"
            simple.contains("Toggle", ignoreCase = true) -> "Toggle"
            simple.contains("TextView", ignoreCase = true) -> "Text"
            simple.contains("Image", ignoreCase = true) -> "Image"
            simple.contains("RecyclerView", ignoreCase = true) ||
                simple.contains("ListView", ignoreCase = true) ||
                simple.contains("ScrollView", ignoreCase = true) -> "ScrollList"
            else -> simple.take(18)
        }
    }

    private fun clean(text: String, maxLen: Int): String =
        text.replace('\n', ' ').replace('\r', ' ').replace('"', '\'').trim().take(maxLen)
}
