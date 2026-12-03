package com.virtualtouch.studio.model

import kotlinx.serialization.Serializable

data class OcrDetectedBox(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val matchedRuleId: String? = null
) {
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

@Serializable
data class OcrAutoTapRule(
    val id: String,
    val matchText: String,
    val exactMatch: Boolean = false,
    val enabled: Boolean = true,
    val cooldownMs: Long = 1500L,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f
)

@Serializable
data class StudioSettings(
    val ocrEnabled: Boolean = true,
    val showBoundingBoxes: Boolean = false,
    val autoTapEnabled: Boolean = false,
    val scanIntervalMs: Long = 350L,
    val overlayOpacity: Float = 0.94f,
    val panelLocked: Boolean = false,
    val boxColorHex: Long = 0xFF22C55E,
    val matchBoxColorHex: Long = 0xFF38BDF8
)

/**
 * Data-driven UI node tree that rebuilds the Jetpack Compose GUI immediately
 * whenever you edit and save your UI code on-device.
 */
@Serializable
data class UiWidgetNode(
    val id: String,
    val type: String, // COLUMN | ROW | CARD | TEXT | BUTTON | SWITCH | RULE_LIST | LOGS
    val text: String = "",
    val subtext: String = "",
    val action: String = "", // TOGGLE_OCR | TOGGLE_BOXES | TOGGLE_AUTOTAP | SCAN_ONCE | TAP_XY | SWIPE_UP | ADD_RULE | CLEAR_LOGS
    val arg1: String = "",
    val arg2: String = "",
    val bgHex: Long = 0xFF1E293B,
    val textHex: Long = 0xFFF8FAFC,
    val accentHex: Long = 0xFF38BDF8,
    val fontSizeSp: Int = 12,
    val bold: Boolean = false,
    val weight: Float = 0f,
    val children: List<UiWidgetNode> = emptyList()
)

@Serializable
data class LiveAppConfig(
    val appTitle: String = "Virtual Touch OCR Studio",
    val bubbleLabel: String = "OCR Touch",
    val accentHex: Long = 0xFF38BDF8,
    val panelWidthPercent: Float = 0.92f,
    val panelHeightPercent: Float = 0.54f,
    val rules: List<OcrAutoTapRule> = emptyList(),
    val customWidgets: List<UiWidgetNode> = emptyList()
)
