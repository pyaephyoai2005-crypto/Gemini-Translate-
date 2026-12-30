package com.example.subtranslate.model

enum class LangCode(val label: String, val code: String) {
    ZH("Chinese", "zh"),
    JA("Japanese", "ja"),
    EN("English", "en"),
    KO("Korean", "ko"),
    MY("Burmese", "my")
}

enum class TranslationEngine {
    AI_GEMINI,
    GOOGLE_TRANSLATE
}
