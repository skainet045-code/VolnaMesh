package com.volnamesh.app.data.translation

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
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
        if (source == "ru") return null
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
        val language = languageCode(languageTag)
        if (language == TranslateLanguage.ENGLISH) {
            mutableModelStates.value = mutableModelStates.value + (languageTag to LanguageModelState(languageTag, LanguageModelStatus.READY))
            return
        }
        val model = TranslateRemoteModel.Builder(language).build()
        mutableModelStates.value = mutableModelStates.value + (
            languageTag to LanguageModelState(languageTag, LanguageModelStatus.DOWNLOADING)
        )
        try {
            remoteModels.download(
                model,
                DownloadConditions.Builder().requireWifi().build()
            ).await()
            mutableModelStates.value = mutableModelStates.value + (
                languageTag to LanguageModelState(languageTag, LanguageModelStatus.READY)
            )
        } catch (exception: Exception) {
            mutableModelStates.value = mutableModelStates.value + (
                languageTag to LanguageModelState(
                    languageTag,
                    LanguageModelStatus.FAILED,
                    exception.message ?: "Не удалось загрузить языковую модель"
                )
            )
            throw exception
        }
    }

    suspend fun refreshDownloadedModels() {
        val downloaded = remoteModels.getDownloadedModels(TranslateRemoteModel::class.java).await()
            .map { it.language }.toSet() + TranslateLanguage.ENGLISH
        mutableModelStates.value = SUPPORTED_LANGUAGES.associateWith { tag ->
            LanguageModelState(
                tag,
                if (languageCode(tag) in downloaded) LanguageModelStatus.READY
                else LanguageModelStatus.NOT_DOWNLOADED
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
        ensureModel(sourceTag, source)
        val cacheKey = "$source:$target"
        val translator = translators.getOrPut(cacheKey) {
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(source)
                    .setTargetLanguage(target)
                    .build()
            )
        }
        return translator.translate(text.take(MAX_TEXT_CHARS)).await()
    }

    private suspend fun ensureModel(tag: String, language: String) {
        if (language == TranslateLanguage.ENGLISH) return
        val model = TranslateRemoteModel.Builder(language).build()
        val downloaded = remoteModels.isModelDownloaded(model).await()
        if (!downloaded) downloadLanguageModel(tag)
        else {
            mutableModelStates.value = mutableModelStates.value + (
                tag to LanguageModelState(tag, LanguageModelStatus.READY)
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
