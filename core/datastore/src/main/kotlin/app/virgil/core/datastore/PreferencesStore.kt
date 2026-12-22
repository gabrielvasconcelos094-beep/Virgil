package app.virgil.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.virgil.core.model.AppPreferences
import app.virgil.core.model.ReadingPreferences
import app.virgil.core.model.SpeechPreferences
import app.virgil.core.model.ThemeMode
import app.virgil.core.model.WidgetRefresh
import app.virgil.core.model.WidgetTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "virgil_prefs")

/**
 * Preferências do usuário (DataStore). Leitura reativa via [preferences]; cada escrita é
 * atômica. Valores inválidos (ex.: enum renomeado entre versões) caem no padrão em vez de quebrar.
 */
class PreferencesStore(context: Context) {
    private val store = context.applicationContext.dataStore

    private object K {
        val theme = stringPreferencesKey("theme")
        val font = stringPreferencesKey("reading_font")
        val fontSize = floatPreferencesKey("reading_font_size")
        val lineHeight = floatPreferencesKey("reading_line_height")
        val paragraphSpacing = floatPreferencesKey("reading_paragraph_spacing")
        val margin = intPreferencesKey("reading_margin")
        val align = stringPreferencesKey("reading_align")
        val hyphenate = booleanPreferencesKey("reading_hyphenate")
        val keepScreenOn = booleanPreferencesKey("reading_keep_screen_on")
        val brightness = floatPreferencesKey("reading_brightness")
        val autoSave = booleanPreferencesKey("auto_save_lookups")
        val wordTapMode = stringPreferencesKey("word_tap_mode")
        val widgetRefresh = stringPreferencesKey("widget_refresh")
        val widgetTheme = stringPreferencesKey("widget_theme")
        val widgetExample = booleanPreferencesKey("widget_example")
        val dailyReviewLimit = intPreferencesKey("daily_review_limit")
        val onboardingDone = booleanPreferencesKey("onboarding_done")
        val wordSource = stringPreferencesKey("word_translation_source")
        val translateAhead = booleanPreferencesKey("translate_ahead")
        val knownByReading = booleanPreferencesKey("known_by_reading")
        val batchCharging = booleanPreferencesKey("batch_only_charging")
        val batchMinBattery = intPreferencesKey("batch_min_battery")
        val readerHintSeen = booleanPreferencesKey("reader_hint_seen")
        val reviewMode = stringPreferencesKey("review_mode")
        val newWordsPerDay = intPreferencesKey("new_words_per_day")
        val shelfSort = stringPreferencesKey("shelf_sort")
        val speechAuto = booleanPreferencesKey("speech_auto_play")
        val speechIpa = booleanPreferencesKey("speech_show_ipa")
        val speechRate = floatPreferencesKey("speech_rate")
        val speechVoices = stringPreferencesKey("speech_voices")
        val speechNeural = stringPreferencesKey("speech_neural")
        val readingMode = stringPreferencesKey("reading_mode")
        val translationStyle = stringPreferencesKey("translation_style")
        val autoTranslateUnits = booleanPreferencesKey("auto_translate_units")
    }

    val preferences: Flow<AppPreferences> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { p ->
            val d = AppPreferences()
            val r = d.reading
            AppPreferences(
                theme = p[K.theme].toEnum(d.theme),
                reading = ReadingPreferences(
                    font = p[K.font].toEnum(r.font),
                    fontSizeSp = p[K.fontSize] ?: r.fontSizeSp,
                    lineHeight = p[K.lineHeight] ?: r.lineHeight,
                    paragraphSpacingEm = p[K.paragraphSpacing] ?: r.paragraphSpacingEm,
                    horizontalMarginDp = p[K.margin] ?: r.horizontalMarginDp,
                    align = p[K.align].toEnum(r.align),
                    hyphenate = p[K.hyphenate] ?: r.hyphenate,
                    keepScreenOn = p[K.keepScreenOn] ?: r.keepScreenOn,
                    brightness = p[K.brightness] ?: r.brightness,
                ),
                autoSaveLookups = p[K.autoSave] ?: d.autoSaveLookups,
                wordTapMode = p[K.wordTapMode].toEnum(d.wordTapMode),
                widgetRefresh = p[K.widgetRefresh].toEnum(d.widgetRefresh),
                widgetTheme = p[K.widgetTheme].toEnum(d.widgetTheme),
                widgetShowExample = p[K.widgetExample] ?: d.widgetShowExample,
                dailyReviewLimit = p[K.dailyReviewLimit] ?: d.dailyReviewLimit,
                onboardingDone = p[K.onboardingDone] ?: d.onboardingDone,
                speech = SpeechPreferences(
                    autoPlay = p[K.speechAuto] ?: d.speech.autoPlay,
                    showIpa = p[K.speechIpa] ?: d.speech.showIpa,
                    rate = p[K.speechRate] ?: d.speech.rate,
                    voices = decodeVoices(p[K.speechVoices]),
                    neural = p[K.speechNeural].orEmpty().split(',').filter { it.isNotBlank() }.toSet(),
                ),
                readingMode = p[K.readingMode].let { if (it == "Paragraph") "Sentence" else it }.toEnum(d.readingMode),
                translationStyle = p[K.translationStyle].toEnum(d.translationStyle),
                autoTranslateUnits = p[K.autoTranslateUnits] ?: d.autoTranslateUnits,
                wordSource = p[K.wordSource].toEnum(d.wordSource),
                translateAhead = p[K.translateAhead] ?: d.translateAhead,
                knownByReading = p[K.knownByReading] ?: d.knownByReading,
                batchOnlyWhileCharging = p[K.batchCharging] ?: d.batchOnlyWhileCharging,
                batchMinBattery = (p[K.batchMinBattery] ?: d.batchMinBattery).coerceIn(5, 80),
                readerHintSeen = p[K.readerHintSeen] ?: d.readerHintSeen,
                reviewMode = p[K.reviewMode].toEnum(d.reviewMode),
                newWordsPerDay = p[K.newWordsPerDay] ?: d.newWordsPerDay,
                shelfSort = p[K.shelfSort].toEnum(d.shelfSort),
            )
        }

    suspend fun setTheme(mode: ThemeMode) = store.edit { it[K.theme] = mode.name }
    suspend fun setAutoSave(enabled: Boolean) = store.edit { it[K.autoSave] = enabled }
    suspend fun setWordTapMode(value: app.virgil.core.model.WordTapMode) = store.edit { it[K.wordTapMode] = value.name }
    suspend fun setWidgetRefresh(value: WidgetRefresh) = store.edit { it[K.widgetRefresh] = value.name }
    suspend fun setWidgetTheme(value: WidgetTheme) = store.edit { it[K.widgetTheme] = value.name }
    suspend fun setWidgetShowExample(value: Boolean) = store.edit { it[K.widgetExample] = value }
    suspend fun setDailyReviewLimit(value: Int) = store.edit { it[K.dailyReviewLimit] = value.coerceIn(5, 500) }
    suspend fun setReviewMode(value: app.virgil.core.model.ReviewMode) = store.edit { it[K.reviewMode] = value.name }
    suspend fun setNewWordsPerDay(value: Int) = store.edit { it[K.newWordsPerDay] = value.coerceIn(0, 200) }
    suspend fun setShelfSort(value: app.virgil.core.model.ShelfSort) = store.edit { it[K.shelfSort] = value.name }
    suspend fun setOnboardingDone() = store.edit { it[K.onboardingDone] = true }
    suspend fun setSpeechAutoPlay(value: Boolean) = store.edit { it[K.speechAuto] = value }
    suspend fun setReadingMode(value: app.virgil.core.model.ReadingMode) = store.edit { it[K.readingMode] = value.name }
    suspend fun setTranslationStyle(value: app.virgil.core.model.TranslationStyle) = store.edit { it[K.translationStyle] = value.name }
    suspend fun setAutoTranslateUnits(value: Boolean) = store.edit { it[K.autoTranslateUnits] = value }
    suspend fun setTranslateAhead(v: Boolean) = store.edit { it[K.translateAhead] = v }
    suspend fun setKnownByReading(v: Boolean) = store.edit { it[K.knownByReading] = v }
    suspend fun setBatchOnlyWhileCharging(v: Boolean) = store.edit { it[K.batchCharging] = v }
    suspend fun setReaderHintSeen(seen: Boolean = true) = store.edit { it[K.readerHintSeen] = seen }
    suspend fun setBatchMinBattery(v: Int) = store.edit { it[K.batchMinBattery] = v.coerceIn(5, 80) }
    suspend fun setWordSource(value: app.virgil.core.model.WordTranslationSource) = store.edit { it[K.wordSource] = value.name }
    suspend fun setNeuralVoice(iso: String, on: Boolean) = store.edit {
        val cur = it[K.speechNeural].orEmpty().split(',').filter { c -> c.isNotBlank() }.toMutableSet()
        if (on) cur += iso else cur -= iso
        it[K.speechNeural] = cur.sorted().joinToString(",")
    }
    suspend fun setShowIpa(value: Boolean) = store.edit { it[K.speechIpa] = value }
    suspend fun setSpeechRate(value: Float) = store.edit { it[K.speechRate] = value.coerceIn(0.5f, 1.5f) }

    /** Escolhe a voz de um idioma; null volta à escolha automática. */
    suspend fun setVoice(languageIso: String, voiceId: String?) = store.edit {
        val m = decodeVoices(it[K.speechVoices]).toMutableMap()
        if (voiceId == null) m.remove(languageIso) else m[languageIso] = voiceId
        it[K.speechVoices] = m.entries.joinToString("\n") { (k, v) -> "$k=$v" }
    }

    suspend fun setReading(r: ReadingPreferences) = store.edit {
        it[K.font] = r.font.name
        it[K.fontSize] = r.fontSizeSp.coerceIn(12f, 36f)
        it[K.lineHeight] = r.lineHeight.coerceIn(1.1f, 2.2f)
        it[K.paragraphSpacing] = r.paragraphSpacingEm.coerceIn(0f, 2f)
        it[K.margin] = r.horizontalMarginDp.coerceIn(8, 64)
        it[K.align] = r.align.name
        it[K.hyphenate] = r.hyphenate
        it[K.keepScreenOn] = r.keepScreenOn
        it[K.brightness] = if (r.brightness < 0.05f) 0f else r.brightness.coerceIn(0.05f, 1f)
    }
}

internal fun decodeVoices(raw: String?): Map<String, String> =
    raw.orEmpty().lineSequence().mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 && it[0].isNotBlank() }?.let { it[0] to it[1] } }.toMap()

private inline fun <reified E : Enum<E>> String?.toEnum(default: E): E =
    this?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default

