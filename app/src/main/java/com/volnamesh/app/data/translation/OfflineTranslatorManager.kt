package com.volnamesh.app.data.translation

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

enum class LanguageModelStatus { NOT_DOWNLOADED, DOWNLOADING, READY, FAILED }

data class LanguageModelState(
    val languageTag: String,
    val status: LanguageModelStatus,
    val error: String? = null
)

/**
 * ML Kit translation is executed on-device. Language packs are downloaded from Google's
 * model distribution endpoint once and then reused offline; no user text is uploaded.
 */
@Singleton
class OfflineTranslatorManager @Inject constructor() {
    private val languageIdentifier = LanguageIdentification.getClient()
    private val remoteModels = RemoteModelManager.getInstance()
    private val translators = ConcurrentHashMap<String, Translator>()
    private val mutableModelStates = MutableStateFlow(
        SUPPORTED_LANGUAGES.associateWith {
            LanguageModelState(it, LanguageModelStatus.NOT_DOWNLOADED)
        }
    )
    val modelStates: StateFlow<Map<String, LanguageModelState>> = mutableModelStates.asStateFlow()

    suspend fun detectLanguage(text: String): String? {
        if (text.isBlank()) return null
        val tag = languageIdentifier.identifyLanguage(text.take(MAX_TEXT_CHARS)).await()
        return tag.takeUnless { it == "und" }?.lowercase()
    }

    suspend fun translateToRussian(text: String): String? {
        val source = detectLanguage(text) ?: return null
        return translateDetectedToRussian(text, source)
    }

    suspend fun translateDetectedToRussian(text: String, sourceLanguageTag: String): String? {
        val source = sourceLanguageTag.lowercase()
        if (source == "ru" || source == "und") return null
        return translateWithLanguages(text, source, "ru")
    }

    suspend fun translateRussianToEnglish(text: String): String? {
        val source = detectLanguage(text) ?: return null
        if (source != "ru") return null
        return translateWithLanguages(text, "ru", "en")
    }

    suspend fun translate(text: String, targetLanguageTag: String): String? {
        val source = detectLanguage(text) ?: return null
        if (source == targetLanguageTag.lowercase()) return text
        return translateWithLanguages(text, source, targetLanguageTag.lowercase())
    }

    suspend fun downloadLanguageModel(languageTag: String) {
        val normalized = languageTag.lowercase()
        val source = if (normalized == "ru") TranslateLanguage.RUSSIAN else languageCode(normalized)
        val target = if (normalized == "ru") TranslateLanguage.ENGLISH else TranslateLanguage.RUSSIAN
        mutableModelStates.value = mutableModelStates.value + (
            normalized to LanguageModelState(normalized, LanguageModelStatus.DOWNLOADING)
        )
        try {
            val translator = translatorFor(source, target)
            translator.downloadModelIfNeeded(
                DownloadConditions.Builder().requireWifi().build()
            ).await()
            refreshDownloadedModels()
            mutableModelStates.value = mutableModelStates.value + (
                normalized to LanguageModelState(normalized, LanguageModelStatus.READY)
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            mutableModelStates.value = mutableModelStates.value + (
                normalized to LanguageModelState(
                    normalized,
                    LanguageModelStatus.FAILED,
                    exception.message ?: "Не удалось загрузить языковую модель"
                )
            )
            throw exception
        }
    }

    suspend fun refreshDownloadedModels() {
        val downloaded = remoteModels.getDownloadedModels(TranslateRemoteModel::class.java).await()
            .map { it.language }.toSet()
        mutableModelStates.value = SUPPORTED_LANGUAGES.associateWith { tag ->
            val source = if (tag == "ru") TranslateLanguage.RUSSIAN else languageCode(tag)
            val required = if (tag == "ru") setOf(TranslateLanguage.RUSSIAN)
                else setOf(source, TranslateLanguage.RUSSIAN)
            LanguageModelState(
                tag,
                if (required.all { it == TranslateLanguage.ENGLISH || it in downloaded }) {
                    LanguageModelStatus.READY
                } else LanguageModelStatus.NOT_DOWNLOADED
            )
        }
    }

    private suspend fun translateWithLanguages(
        text: String,
        sourceTag: String,
        targetTag: String
    ): String? {
        val source = languageCode(sourceTag)
        val target = languageCode(targetTag)
        val translator = translatorFor(source, target)
        val modelTags = listOf(sourceTag.lowercase(), targetTag.lowercase())
            .filter { it in SUPPORTED_LANGUAGES }
            .distinct()
        val downloading = mutableModelStates.value.toMutableMap()
        modelTags.forEach { tag ->
            downloading[tag] = LanguageModelState(tag, LanguageModelStatus.DOWNLOADING)
        }
        mutableModelStates.value = downloading
        // The Translator owns the complete source/target model requirement. This is
        // safer than checking only the source language in RemoteModelManager.
        try {
            translator.downloadModelIfNeeded(
                DownloadConditions.Builder().requireWifi().build()
            ).await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            val failed = mutableModelStates.value.toMutableMap()
            modelTags.forEach { tag ->
                failed[tag] = LanguageModelState(
                    tag,
                    LanguageModelStatus.FAILED,
                    exception.message ?: "Не удалось загрузить языковую модель"
                )
            }
            mutableModelStates.value = failed
            throw exception
        }
        val ready = mutableModelStates.value.toMutableMap()
        modelTags.forEach { tag ->
            ready[tag] = LanguageModelState(tag, LanguageModelStatus.READY)
        }
        mutableModelStates.value = ready
        return translator.translate(text.take(MAX_TEXT_CHARS)).await()
    }

    private fun translatorFor(source: String, target: String): Translator {
        val cacheKey = "$source:$target"
        return translators.getOrPut(cacheKey) {
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(source)
                    .setTargetLanguage(target)
                    .build()
            )
        }
    }

    private fun languageCode(tag: String): String =
        TranslateLanguage.fromLanguageTag(tag)
            ?: throw IllegalArgumentException("ML Kit не поддерживает язык: $tag")

    companion object {
        const val MAX_TEXT_CHARS = 4_000
        val SUPPORTED_LANGUAGES = listOf("en", "tr", "ar", "zh", "de", "fr", "es", "ru")
    }
}
