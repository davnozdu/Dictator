package dev.patrickgold.florisboard.ime.text.gestures

import android.content.Context
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.text.keyboard.TextKey
import dev.patrickgold.florisboard.lib.devtools.flogInfo
import dev.patrickgold.florisboard.nlpManager

/**
 * Reads swipes with a small neural network ([GlideNet]) and a tree of the language's words ([GlideTree]).
 *
 * It takes the place of [StatisticalGlideTypingClassifier], which compares the outline of a swipe with the
 * ideal outline of every word between the same two keys. On 6000 real Russian swipes the measurements are
 * in `tools/glide-net/README.md`; the short of it is that people do not aim at the first and last key
 * nearly as well as that comparison needs them to.
 *
 * Reading the words of a language takes a moment, so [setLayout] must not run on the main thread; what is
 * needed while swiping is one immutable [Board], swapped in when it is complete.
 */
class NeuralGlideTypingClassifier internal constructor(private val source: Source) : GlideTypingClassifier {
    constructor(context: Context) : this(AppSource(context))

    /** Where the network and the words come from; a test brings its own. */
    interface Source {
        /** The network trained on layouts of this [script], or null when there is none. */
        fun net(script: Character.UnicodeScript): GlideNet?

        /** The words of the subtype's language, or null when it has none. */
        fun words(subtype: Subtype): GlideWords?

        /** The words the user added themselves. */
        fun personalWords(subtype: Subtype): Collection<String>

        /** What knows which words follow which in the subtype's language, or null when nothing does. */
        fun context(subtype: Subtype): GlideContext?
    }

    private class AppSource(context: Context) : Source {
        private val assets = context.applicationContext.assets
        private val nlpManager by context.nlpManager()

        private val nets = HashMap<Character.UnicodeScript, GlideNet?>()

        override fun net(script: Character.UnicodeScript) = nets.getOrPut(script) {
            runCatching { GlideNet.load(assets.open("ime/glide/${script.name.lowercase()}.bin").use { it.readBytes() }) }
                .onFailure { flogInfo { "No swipe network for $script: $it" } }
                .getOrNull()
        }

        override fun words(subtype: Subtype): GlideWords? {
            val language = subtype.primaryLocale.language
            val packed = runCatching { assets.open("ime/glide/$language.words").use { it.readBytes() } }.getOrNull()
            if (packed != null) return GlideWords.load(packed)
            // Every other language: its typing dictionary, whose frequencies are logarithms scaled to 128..255.
            val words = nlpManager.getListOfWords(subtype)
            if (words.isEmpty()) return null
            return GlideWords.of(words.map { it to (nlpManager.getFrequencyForWord(subtype, it).toFloat() - 1f) * 32f })
        }

        override fun personalWords(subtype: Subtype) = nlpManager.getPersonalWords(subtype)

        override fun context(subtype: Subtype): GlideContext? = runCatching {
            GlideContext.load(assets.open("ime/glide/${subtype.primaryLocale.language}.next").use { it.readBytes() })
        }.getOrNull()
    }

    /** What a swipe is read against. Where the [letters] are is looked up when one is read: keys get resized. */
    private class Board(
        val subtype: Subtype,
        val letters: List<TextKey>,
        val codes: List<Int>,
        val net: GlideNet,
        val tree: GlideTree,
        val context: GlideContext?,
    ) {
        val script: Character.UnicodeScript get() = Character.UnicodeScript.of(codes[0])
    }

    /** The points of one swipe, copied out so that the next one can begin. */
    class Points internal constructor(internal val x: FloatArray, internal val y: FloatArray, internal val time: FloatArray) {
        fun positions() = x.indices.map { GlideTypingGesture.Detector.Position(x[it], y[it], time[it].toLong()) }
    }

    @Volatile
    private var board: Board? = null

    /** The last few languages, so switching between them costs nothing. Guarded by [planted]. */
    private val planted = ArrayDeque<Board>()

    /** False while the words are being read, and for good on a layout no network was trained for. */
    val ready: Boolean get() = board != null

    private var x = FloatArray(256)
    private var y = FloatArray(256)
    private var time = FloatArray(256)
    private var startTime = 0L
    private var count = 0

    @Synchronized
    override fun addGesturePoint(position: GlideTypingGesture.Detector.Position) {
        if (count == x.size) {
            x = x.copyOf(count * 2)
            y = y.copyOf(count * 2)
            time = time.copyOf(count * 2)
        }
        if (count == 0) startTime = position.time
        x[count] = position.x
        y[count] = position.y
        time[count] = (position.time - startTime).toFloat()
        count++
    }

    override fun initGestureFromPointerData(pointerData: GlideTypingGesture.Detector.PointerData) {
        pointerData.positions.forEach { addGesturePoint(it) }
    }

    @Synchronized
    override fun clear() {
        count = 0
    }

    /** The swipe as far as it has come; [finished] makes room for the next one in the same moment. */
    @Synchronized
    fun points(finished: Boolean): Points {
        val points = Points(x.copyOf(count), y.copyOf(count), time.copyOf(count))
        if (finished) count = 0
        return points
    }

    /** The words come with the layout, see [setLayout]. */
    override fun setWordData(subtype: Subtype) = Unit

    override fun setLayout(keyViews: List<TextKey>, subtype: Subtype): Unit = synchronized(planted) {
        val letters = keyViews.filter { key ->
            val code = key.glideCode()
            code in 1..Char.MAX_VALUE.code && code.toChar().isLetter()
        }
        // Numbers and symbols: the letters are coming back.
        if (letters.size < 2) return
        val codes = letters.map { it.glideCode() }
        val same = planted.firstOrNull { it.subtype == subtype && it.codes == codes }
        if (same == null) board = null
        val net = same?.net ?: source.net(Character.UnicodeScript.of(codes[0])) ?: return
        val tree = same?.tree ?: plant(letters, subtype) ?: return
        val next = Board(subtype, letters, codes, net, tree, if (same != null) same.context else source.context(subtype))
        planted.remove(same)
        planted.addFirst(next)
        while (planted.size > PLANTED) planted.removeLast()
        board = next
    }

    private fun plant(letters: List<TextKey>, subtype: Subtype): GlideTree? {
        val words = source.words(subtype) ?: return null
        val keyMap = GlideKeyMap(letters, subtype.primaryLocale.base)
        val index = letters.withIndex().associate { (i, key) -> key to i }
        return GlideTree(words.plus(source.personalWords(subtype), PERSONAL_SCORE)) { char ->
            if (!char.isLetter()) null else keyMap.keysFor(char).map { index.getValue(it) }.toIntArray()
        }
    }

    override fun invalidateWordData(subtype: Subtype): Unit = synchronized(planted) {
        planted.clear()
        // Nothing built yet: the first build reads the new words anyway.
        val letters = board?.letters ?: return
        setLayout(letters, subtype)
    }

    override fun getSuggestions(maxSuggestionCount: Int, gestureCompleted: Boolean): List<String> =
        suggest(points(finished = false), maxSuggestionCount)

    /** The words the swipe can be, likeliest first. [before] is the text it goes after, null when that is not known. */
    fun suggest(points: Points, count: Int, before: CharSequence? = null): List<String> {
        val board = board ?: return emptyList()
        // The visible part of a key is centred on it; the touchable part of an outer key reaches to the edge.
        val centers = board.letters.map { it.visibleBounds.center }
        val keyWidth = board.letters.map { it.touchBounds.width }.sorted()[centers.size / 2]
        if (keyWidth <= 0f) return emptyList()
        val rows = centers.map { it.y }.sorted()
        val rowHeight = rows.zipWithNext { a, b -> b - a }.filter { it > keyWidth / 4 }.minOrNull()
            ?: board.letters[0].touchBounds.height
        val left = board.letters.minOf { it.touchBounds.left }
        val top = rows.first() - GlideKeys.FIRST_ROW * rowHeight
        val keys = GlideKeys(
            x = FloatArray(centers.size) { (centers[it].x - left) / keyWidth },
            y = FloatArray(centers.size) { (centers[it].y - top) / rowHeight },
            widthInKeys = (board.letters.maxOf { it.touchBounds.right } - left) / keyWidth,
        )
        val trace = GlideTrace.of(
            FloatArray(points.x.size) { (points.x[it] - left) / keyWidth },
            FloatArray(points.y.size) { (points.y[it] - top) / rowHeight },
            points.time,
            points.x.size,
        ) ?: return emptyList()
        val steps = board.net.run(trace, keys)
        val expected = before?.let { board.context?.after(GlideContext.wordsBefore(it, board.script)) }
            ?: return board.tree.decode(steps, count).map { it.first }
        return board.tree.decode(steps, maxOf(count, CONSIDERED))
            .map { (word, score) -> word to score + CONTEXT_WEIGHT * expected.score(word) }
            .sortedByDescending { it.second }.take(count).map { it.first }
    }

    private companion object {
        const val PLANTED = 3

        /** So many readings of a swipe are weighed by the words before it, and so much; tuned on real swipes. */
        const val CONSIDERED = 30
        const val CONTEXT_WEIGHT = 0.9f

        /** About as likely as the two-thousandth word of the language. */
        const val PERSONAL_SCORE = -6f
    }
}
