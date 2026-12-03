package com.virtualtouch.studio.data

import android.content.Context
import com.virtualtouch.studio.model.OcrAutoTapRule
import com.virtualtouch.studio.model.StudioSettings
import com.virtualtouch.studio.ui.DynamicUiEngine
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class OfflineStore(private val context: Context) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val liveCodeFile: File get() = File(context.filesDir, "vts_live_gui_code.txt")
    private val settingsFile: File get() = File(context.filesDir, "vts_ocr_settings.json")
    private val rulesFile: File get() = File(context.filesDir, "vts_ocr_rules.json")

    fun loadLiveCode(): String {
        if (!liveCodeFile.exists()) return DynamicUiEngine.DEFAULT_LIVE_CODE
        return runCatching { liveCodeFile.readText() }.getOrElse { DynamicUiEngine.DEFAULT_LIVE_CODE }
    }

    fun saveLiveCode(code: String) {
        liveCodeFile.writeText(code)
    }

    fun loadSettings(): StudioSettings {
        if (!settingsFile.exists()) return StudioSettings()
        return runCatching {
            json.decodeFromString<StudioSettings>(settingsFile.readText())
        }.getOrElse { StudioSettings() }
    }

    fun saveSettings(settings: StudioSettings) {
        settingsFile.writeText(json.encodeToString(settings))
    }

    fun loadRules(): List<OcrAutoTapRule> {
        if (!rulesFile.exists()) return defaultRules()
        return runCatching {
            json.decodeFromString<List<OcrAutoTapRule>>(rulesFile.readText())
        }.getOrElse { defaultRules() }
    }

    fun saveRules(rules: List<OcrAutoTapRule>) {
        rulesFile.writeText(json.encodeToString(rules))
    }

    companion object {
        fun defaultRules(): List<OcrAutoTapRule> = listOf(
            OcrAutoTapRule(
                id = "rule-1",
                matchText = "Collect",
                exactMatch = false,
                enabled = true,
                cooldownMs = 1500L
            ),
            OcrAutoTapRule(
                id = "rule-2",
                matchText = "Claim",
                exactMatch = false,
                enabled = true,
                cooldownMs = 1500L
            )
        )
    }
}
