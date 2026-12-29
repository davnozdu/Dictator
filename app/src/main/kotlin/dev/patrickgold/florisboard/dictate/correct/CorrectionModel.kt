package dev.patrickgold.florisboard.dictate.correct

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.nio.channels.FileChannel
import kotlin.math.min

/**
 * Corrects the commas, capitals, endings and misheard words of a Russian dictation, on the phone.
 *
 * The model is the `sage-fredt5-distilled-95m` the author trained on dictations of GigaAM for LLM-dict; how it
 * is run is the same as in `gigaam_format.rs` there. It writes the phrase anew, and because it repeats nearly
 * all of it, the phrase itself serves as a draft: one run of the decoder checks all the rest of it, and another
 * is needed only after a change. What it changed then has to pass [TextGuard].
 */
internal class CorrectionModel(dir: File, threads: Int) : Closeable {
    private val environment = OrtEnvironment.getEnvironment()
    private val tokenizer = File(dir, TOKENIZER).inputStream().buffered().use(ByteBpe::load)
    private val words = RandomAccessFile(File(dir, WORDS), "r").use {
        WordSet(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()))
    }
    private val encoder = session(File(dir, ENCODER), threads)
    private val decoder = session(File(dir, DECODER), threads)

    private fun session(file: File, threads: Int): OrtSession = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(threads)
        options.setInterOpNumThreads(1)
        // Spinning threads would keep the cores of the phone awake between two runs.
        options.addConfigEntry("session.intra_op.allow_spinning", "0")
        environment.createSession(file.absolutePath, options)
    }

    override fun close() {
        encoder.close()
        decoder.close()
    }

    /** [own]: the user's names and terms, which are right as they are. */
    fun correct(text: String, own: List<String> = emptyList()): String {
        if (text.isBlank()) return text
        val names = own.flatMapTo(HashSet()) { name -> name.split(' ', '-').map { TextGuard.core(it).replace('ё', 'е') } }
        return chunks(text).joinToString(" ") { chunk ->
            TextGuard.merge(chunk, rewrite(chunk) ?: chunk) { it in names || words.contains(it) }
        }
    }

    /** What the model makes of [text], or null when it is too long for it. */
    internal fun rewrite(text: String): String? {
        val draft = Draft(tokenizer, text)
        val source = longArrayOf(START_OF_TEXT.toLong()) + draft.all.map(Int::toLong)
        if (source.size > MAX_INPUT_TOKENS) return null
        val shape = longArrayOf(1, source.size.toLong())
        return tensor(source, shape).use { ids ->
            tensor(LongArray(source.size) { 1 }, shape).use { mask ->
                encoder.run(mapOf("input_ids" to ids, "attention_mask" to mask)).use { encoded ->
                    tokenizer.decode(answer(draft, encoded.get(0) as OnnxTensor, mask)).trim()
                }
            }
        }
    }

    /**
     * Writes the answer token by token: the one the phrase itself goes on with, unless the model prefers another
     * by more than [EDIT_MARGIN]. A run of the decoder is not spent on every token but on a guess of all that is
     * left, which holds for as long as each of its tokens turns out to be the one this rule gives.
     */
    private fun answer(draft: Draft, hidden: OnnxTensor, mask: OnnxTensor): List<Int> {
        val limit = min(2 * draft.all.size + 16, MAX_OUTPUT_TOKENS)
        // The answer begins like the question, with the token that names the task.
        val written = arrayListOf(DECODER_START, START_OF_TEXT)
        var place = 0
        var guess = draft.guess(place, limit) { null }
        while (written.size <= limit) {
            val (tokens, places) = guess
            val first = written.size - 1
            val input = LongArray(written.size + tokens.size) { (if (it <= first) written[it] else tokens[it - first - 1]).toLong() }
            tensor(input, longArrayOf(1, input.size.toLong())).use { ids ->
                decoder.run(
                    mapOf("decoder_input_ids" to ids, "encoder_hidden_states" to hidden, "encoder_attention_mask" to mask),
                ).use { result ->
                    val scores = Scores(result.get(0) as OnnxTensor)
                    for (held in 0..tokens.size) {
                        val token = scores.choose(first + held, draft.expected(place))
                        if (token == END) return written.drop(2)
                        written += token
                        place = draft.next(place, token)
                        if (held == tokens.size || tokens[held] != token) break
                    }
                    // What this run thinks of the words further on is likely to stay true.
                    guess = draft.guess(place, limit) { later ->
                        val row = places.indexOf(later)
                        if (row < 0) null else scores.choose(first + row, draft.expected(later)).takeIf { it != END }
                    }
                }
            }
        }
        return written.drop(2)
    }

    /** What one run of the decoder says about the token after each one it was given. */
    private class Scores(logits: OnnxTensor) {
        private val all: FloatBuffer = logits.byteBuffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
        private val vocabulary = logits.info.shape[2].toInt()
        private val row = FloatArray(vocabulary)
        private val best = IntArray(logits.info.shape[1].toInt()) { -1 }

        fun choose(after: Int, expected: Int?): Int {
            if (best[after] < 0) {
                all.position(after * vocabulary)
                all.get(row)
                var at = 0
                var top = row[0]
                for (i in 1 until vocabulary) if (row[i] > top) {
                    top = row[i]
                    at = i
                }
                best[after] = at
            }
            val top = best[after]
            if (expected == null) return top
            return if (all.get(after * vocabulary + top) - all.get(after * vocabulary + expected) <= EDIT_MARGIN) expected else top
        }
    }

    private fun tensor(values: LongArray, shape: LongArray) = OnnxTensor.createTensor(environment, LongBuffer.wrap(values), shape)

    companion object {
        const val ENCODER = "encoder_model.int8.onnx"
        const val DECODER = "decoder_model.int8.onnx"
        const val TOKENIZER = "tokenizer.json"
        const val WORDS = "ru_lemmas.fst"

        private const val START_OF_TEXT = 50357
        private const val DECODER_START = 0
        private const val END = 2
        private const val MAX_INPUT_TOKENS = 400
        private const val MAX_OUTPUT_TOKENS = 256

        /** The model was trained on up to 160 tokens, which is about this many words. */
        private const val CHUNK_MIN_WORDS = 30
        private const val CHUNK_MAX_WORDS = 60

        /**
         * How much surer the model has to be of its own token than of the one that was said. It belongs to this
         * export of the model, whose scores are √512 times smaller than usual: a new one needs its own.
         */
        private const val EDIT_MARGIN = 0.08838835f

        /** Cuts [text] at the ends of sentences. */
        internal fun chunks(text: String): List<String> {
            val out = ArrayList<String>()
            val current = ArrayList<String>()
            for (word in text.trim().split(Regex("\\s+"))) {
                current += word
                val sentenceEnds = word.trimEnd('"', '»', ')').lastOrNull()?.let { it in ".?!…" } == true
                if ((sentenceEnds && current.size >= CHUNK_MIN_WORDS) || current.size >= CHUNK_MAX_WORDS) {
                    out += current.joinToString(" ")
                    current.clear()
                }
            }
            if (current.isNotEmpty()) out += current.joinToString(" ")
            return out
        }
    }
}
