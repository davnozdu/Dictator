package dev.patrickgold.florisboard.dictate.provider

import android.content.Context
import android.util.Log
import dev.patrickgold.florisboard.dictate.audio.SpeakerModel
import dev.patrickgold.florisboard.dictate.correct.CorrectionModel
import dev.patrickgold.florisboard.dictate.voice.VoiceFilter
import dev.patrickgold.florisboard.dictate.voice.VoiceProfile
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What is done on the phone around the recognizer: other people's voices are cut out before it hears the
 * recording, and what it wrote is corrected afterwards. Both come from LLM-dict, need a model of their own that
 * is downloaded when they are switched on, and never stand in the way: whatever goes wrong in them, the
 * dictation goes on without them.
 */
class DictationHelpers(
    private val models: File,
    private val ownVoice: Boolean,
    private val correct: Boolean,
    /** The user's names and terms; asked for where the recording is written down, never on the main thread. */
    private val words: () -> List<String> = { emptyList() },
) {
    constructor(context: Context, ownVoice: Boolean, correct: Boolean, words: () -> List<String>) :
        this(LocalTranscriptionProvider.modelsRoot(context), ownVoice, correct, words)

    /** What the recognizer leans to and the correction leaves alone. */
    val ownWords: List<String> by lazy { attempt("list of words", words).orEmpty() }

    /** [audio] without the phrases somebody else said, once the user's voice is known. */
    fun ownSpeech(audio: FloatArray): FloatArray {
        if (!ownVoice) return audio
        return attempt("voice filter") {
            val voice = profile(models).voice ?: return audio
            val parts = VoiceFilter.foreign(audio) { part -> speaker(models) { VoiceProfile.likeness(voice, it.print(audio, part)) } }
            if (parts.isEmpty()) audio else VoiceFilter.without(audio, parts)
        } ?: audio
    }

    /** Learns the user's voice from a dictation that has been written down already. */
    fun learnVoice(audio: FloatArray) {
        if (!ownVoice) return
        background.launch {
            attempt("voice print") {
                val speech = VoiceFilter.speech(audio)
                if (speech.size < VoiceFilter.ENOUGH) return@attempt
                val print = speaker(models) { it.print(speech, 0 until minOf(speech.size, LEARNED)) }
                synchronized(profileLock) {
                    val next = profile(models).heard(print)
                    profileFile(models).writeText(next.write())
                    missing.value = next.missing
                }
            }
        }
    }

    /** [text] with its commas, capitals, endings and misheard words put right. Russian only. */
    fun corrected(modelId: String, text: String): String {
        if (!correct || !correctable(modelId, text)) return text
        return attempt("correction") { correction(models) { it.correct(text, ownWords) } } ?: text
    }

    /** Loads the correction while the user is still speaking. */
    fun preload(modelId: String) {
        if (correct && modelId.startsWith(CORRECTED)) attempt("correction") { correction(models) { } }
    }

    private inline fun <T> attempt(what: String, block: () -> T): T? = runCatching(block)
        .onFailure { Log.w("DictateHelpers", "The $what did not work: $it") }.getOrNull()

    companion object {
        /** The correction was trained on what GigaAM writes, and on nothing else. */
        private const val CORRECTED = "gigaam"
        private const val VOICE = "voice.txt"

        /** Eight seconds of speech. */
        private const val LEARNED = 128_000

        private val background = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        private val profileLock = Any()
        private var speakerModel: HelperModel<SpeakerModel>? = null
        private var correctionModel: HelperModel<CorrectionModel>? = null

        private val missing = MutableStateFlow<Int?>(null)

        /** How many dictations are still needed to know the voice; null until somebody asked for it. */
        val dictationsMissing = missing.asStateFlow()

        fun isInstalled(context: Context, helper: LocalModelSpec): Boolean {
            val dir = LocalTranscriptionProvider.modelDir(context, helper.id)
            return helper.files.all { File(dir, it.destName).length() == it.sizeBytes }
        }

        fun readVoice(context: Context) {
            missing.value = profile(LocalTranscriptionProvider.modelsRoot(context)).missing
        }

        fun forgetVoice(context: Context) = synchronized(profileLock) {
            profileFile(LocalTranscriptionProvider.modelsRoot(context)).delete()
            missing.value = VoiceProfile().missing
        }

        internal fun correctable(modelId: String, text: String): Boolean {
            if (!modelId.startsWith(CORRECTED)) return false
            val letters = text.filter { it.isLetter() }
            return letters.isNotEmpty() && letters.count { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' } * 2 > letters.length
        }

        private fun profileFile(models: File) = File(File(models, LocalModelCatalog.SPEAKER.id), VOICE)

        private fun profile(models: File): VoiceProfile = synchronized(profileLock) {
            profileFile(models).takeIf { it.isFile }?.let { VoiceProfile.read(it.readText()) } ?: VoiceProfile()
        }

        private fun <R> speaker(models: File, block: (SpeakerModel) -> R): R {
            val model = synchronized(this) {
                speakerModel ?: HelperModel {
                    SpeakerModel(
                        File(File(models, LocalModelCatalog.SPEAKER.id), LocalTranscriptionProvider.MODEL),
                        BatchThreads.count,
                    )
                }.also { speakerModel = it }
            }
            return model.use(block)
        }

        private fun <R> correction(models: File, block: (CorrectionModel) -> R): R {
            val model = synchronized(this) {
                correctionModel ?: HelperModel {
                    CorrectionModel(File(models, LocalModelCatalog.CORRECTION.id), BatchThreads.count)
                }.also { correctionModel = it }
            }
            return model.use(block)
        }
    }
}
