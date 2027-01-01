package dev.patrickgold.florisboard.ime.text.gestures

import java.io.ByteArrayOutputStream
import java.util.PriorityQueue
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * Words and how likely each is, packed: a hundred and fifty thousand String objects would cost more memory
 * than the rest of the keyboard. [score] is a log-probability up to a constant.
 */
class GlideWords private constructor(
    private val text: ByteArray,
    private val start: IntArray,
    private val scores: ByteArray,
) {
    val size get() = scores.size

    fun word(i: Int): String = String(text, start[i], start[i + 1] - start[i], Charsets.UTF_8)

    fun score(i: Int): Float = -(scores[i].toInt() and 0xff) / STEPS_PER_NAT

    /** This list with [words] put in, each as likely as a word of [score]. */
    fun plus(words: Collection<String>, score: Float): GlideWords {
        if (words.isEmpty()) return this
        return of(words.map { it to score }, this)
    }

    companion object {
        private const val STEPS_PER_NAT = 16f

        /** Reads a list written by `tools/glide-net/words.py`: the count, a score per word, the words by line. */
        fun load(bytes: ByteArray): GlideWords {
            val n = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int
            val scores = bytes.copyOfRange(4, 4 + n)
            val text = ByteArray(bytes.size - 4 - n - n)
            val start = IntArray(n + 1)
            var word = 0
            var out = 0
            for (i in 4 + n until bytes.size) {
                if (bytes[i] == '\n'.code.toByte()) start[++word] = out else text[out++] = bytes[i]
            }
            require(word == n && out == text.size) { "a damaged word list" }
            return GlideWords(text, start, scores)
        }

        fun of(words: List<Pair<String, Float>>, base: GlideWords? = null): GlideWords {
            val out = ByteArrayOutputStream()
            base?.let { out.write(it.text) }
            val had = base?.size ?: 0
            val start = (base?.start ?: IntArray(1)).copyOf(had + words.size + 1)
            val scores = (base?.scores ?: ByteArray(0)).copyOf(had + words.size)
            words.forEachIndexed { i, (word, score) ->
                out.write(word.toByteArray(Charsets.UTF_8))
                start[had + i + 1] = out.size()
                scores[had + i] = (-score * STEPS_PER_NAT).toInt().coerceIn(0, 255).toByte()
            }
            return GlideWords(out.toByteArray(), start, scores)
        }
    }
}

/**
 * [words] as a tree of the keys a finger passes for them. Doubled letters are one press, as they are in a
 * swipe. A letter that several keys offer (issue #426) makes a word reachable by each of them.
 *
 * @param keysFor the keys, as indices into [GlideKeys], that a letter can be swiped through; empty for
 *  a letter this layout cannot type, null for a character that is not swiped at all.
 */
class GlideTree(val words: GlideWords, keysFor: (Char) -> IntArray?) {
    private var key = ByteArray(1 shl 16)
    private var child = IntArray(1 shl 16)
    private var brother = IntArray(1 shl 16)
    private var top = FloatArray(1 shl 16)
    private var firstWord = IntArray(1 shl 16)
    private var entryWord = IntArray(words.size + 1)
    private var entryNext = IntArray(words.size + 1)
    private var nodes = 1
    private var entries = 1

    init {
        top[0] = Float.NEGATIVE_INFINITY
        val known = HashMap<Char, IntArray?>()
        val path = ByteArray(MAX_PRESSES)
        for (i in 0 until words.size) {
            val word = words.word(i)
            var length = 0
            var other = false
            var typeable = true
            for (way in 0..1) {
                if (way == 1 && !other) break
                length = 0
                for (char in word) {
                    val keys = known.getOrPut(char) { keysFor(char) } ?: continue
                    if (keys.isEmpty()) {
                        typeable = false
                        break
                    }
                    if (keys.size > 1) other = true
                    val k = keys[if (keys.size > 1) way else 0].toByte()
                    if (length > 0 && path[length - 1] == k) continue
                    if (length == MAX_PRESSES) {
                        typeable = false
                        break
                    }
                    path[length++] = k
                }
                // One key is a tap, not a swipe.
                if (!typeable || length < 2) break
                insert(path, length, i)
            }
        }
        key = key.copyOf(nodes)
        child = child.copyOf(nodes)
        brother = brother.copyOf(nodes)
        top = top.copyOf(nodes)
        firstWord = firstWord.copyOf(nodes)
    }

    val size get() = nodes

    private fun insert(path: ByteArray, length: Int, word: Int) {
        val score = words.score(word)
        var node = 0
        for (i in 0 until length) {
            top[node] = max(top[node], score)
            var c = child[node]
            while (c != 0 && key[c] != path[i]) c = brother[c]
            if (c == 0) {
                c = nodes++
                if (c == key.size) grow()
                key[c] = path[i]
                brother[c] = child[node]
                child[node] = c
                top[c] = Float.NEGATIVE_INFINITY
            }
            node = c
        }
        top[node] = max(top[node], score)
        if (entries == entryWord.size) {
            entryWord = entryWord.copyOf(entries * 2)
            entryNext = entryNext.copyOf(entries * 2)
        }
        entryWord[entries] = word
        entryNext[entries] = firstWord[node]
        firstWord[node] = entries++
    }

    private fun grow() {
        val size = key.size * 2
        key = key.copyOf(size)
        child = child.copyOf(size)
        brother = brother.copyOf(size)
        top = top.copyOf(size)
        firstWord = firstWord.copyOf(size)
    }

    /**
     * The words that best explain [steps], what [GlideNet.run] made of a swipe, best first.
     *
     * A beam search over this tree under the rules the network was trained with (CTC): a key counts once
     * however many steps it is held, and a step may belong to no key. What is dropped on the way is judged
     * together with the likeliest word it could still become.
     */
    fun decode(steps: Array<FloatArray>, count: Int): List<Pair<String, Float>> {
        val at = HashMap<Int, Int>(BEAM * 8)
        var node = IntArray(64)
        var gap = FloatArray(64)
        var held = FloatArray(64)
        var depth = IntArray(64)
        var n = 1
        gap[0] = 0f
        held[0] = Float.NEGATIVE_INFINITY
        for (p in steps) {
            at.clear()
            var node2 = IntArray(n * 4)
            var gap2 = FloatArray(n * 4)
            var held2 = FloatArray(n * 4)
            var depth2 = IntArray(n * 4)
            var m = 0
            fun slot(x: Int, d: Int): Int = at.getOrPut(x) {
                if (m == node2.size) {
                    node2 = node2.copyOf(m * 2)
                    gap2 = gap2.copyOf(m * 2)
                    held2 = held2.copyOf(m * 2)
                    depth2 = depth2.copyOf(m * 2)
                }
                node2[m] = x
                depth2[m] = d
                gap2[m] = Float.NEGATIVE_INFINITY
                held2[m] = Float.NEGATIVE_INFINITY
                m++
            }
            for (i in 0 until n) {
                val x = node[i]
                val both = logAdd(gap[i], held[i])
                val s = slot(x, depth[i])
                gap2[s] = logAdd(gap2[s], both + p[0])
                if (x != 0) held2[s] = logAdd(held2[s], held[i] + p[key[x] + 1])
                var c = child[x]
                while (c != 0) {
                    val here = p[key[c] + 1]
                    if (here > UNLIKELY_KEY) {
                        val q = slot(c, depth[i] + 1)
                        held2[q] = logAdd(held2[q], both + here)
                    }
                    c = brother[c]
                }
            }
            val hope = FloatArray(m) { logAdd(gap2[it], held2[it]) + PRIOR_WEIGHT * top[node2[it]] }
            var cut = hope.max() - MARGIN
            if (m > BEAM) cut = max(cut, hope.sortedArray()[m - BEAM])
            n = 0
            for (i in 0 until m) {
                if (hope[i] < cut) continue
                node2[n] = node2[i]
                gap2[n] = gap2[i]
                held2[n] = held2[i]
                depth2[n] = depth2[i]
                n++
            }
            node = node2
            gap = gap2
            held = held2
            depth = depth2
        }
        val found = ArrayList<Pair<Int, Float>>()
        for (i in 0 until n) {
            var e = firstWord[node[i]]
            while (e != 0) {
                found.add(entryWord[e] to logAdd(gap[i], held[i]) + PRIOR_WEIGHT * words.score(entryWord[e]))
                e = entryNext[e]
            }
            // A finger often leaves a long word before its end, once it is clear which word it is: the
            // likeliest ways to finish it stand beside the words that end here, each missing press at a cost.
            if (depth[i] >= COMPLETE_FROM && child[node[i]] != 0) {
                for ((word, missing) in completions(node[i])) {
                    found.add(word to logAdd(gap[i], held[i]) + PRIOR_WEIGHT * words.score(word) - MISSING * missing)
                }
            }
        }
        found.sortByDescending { it.second }
        // A word can be in the list twice: from the dictionary and as one of the user's own.
        return found.asSequence().map { (word, score) -> words.word(word) to score }.distinctBy { it.first }.take(count).toList()
    }

    /**
     * The [COMPLETIONS] likeliest words that go on past the node [from], each with how many presses it has beyond
     * it. Best first over the tree: a node is opened in the order of the likeliest word below it, so no more of it
     * is walked than those words need.
     */
    private fun completions(from: Int): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>(COMPLETIONS)
        // A node and how far below [from] it is, in one number.
        val open = PriorityQueue<Long>(16, compareByDescending { top[(it ushr 8).toInt()] })
        var c = child[from]
        while (c != 0) {
            open.add((c.toLong() shl 8) or 1L)
            c = brother[c]
        }
        while (open.isNotEmpty() && out.size < COMPLETIONS) {
            val item = open.poll()
            val x = (item ushr 8).toInt()
            val missing = (item and 0xff).toInt()
            var e = firstWord[x]
            while (e != 0 && out.size < COMPLETIONS) {
                out.add(entryWord[e] to missing)
                e = entryNext[e]
            }
            var k = child[x]
            while (k != 0) {
                open.add((k.toLong() shl 8) or (missing + 1).toLong())
                k = brother[k]
            }
        }
        return out
    }

    companion object {
        private const val MAX_PRESSES = 48
        private const val BEAM = 100

        /** Log-probabilities below which a key is not worth a look, and a reading not worth keeping. */
        private const val UNLIKELY_KEY = -11f
        private const val MARGIN = 14f

        /** How much the frequency of a word weighs against the shape of the swipe; tuned on real swipes. */
        private const val PRIOR_WEIGHT = 0.7f

        /**
         * A swipe that has gone through this many keys may be a word left before its end; so many ways to finish
         * it are offered, each key not reached costing this much. On real swipes in their sentences, half of
         * them to choose these, the other half went from 91.9 / 95.4 / 96.0 % first / among three / among eight
         * to 92.1 / 95.7 / 96.6 %: a word of nine letters or more was not found at all in 18 % of them, now 14 %.
         */
        private const val COMPLETE_FROM = 5
        private const val COMPLETIONS = 3
        private const val MISSING = 2.5f
    }
}
