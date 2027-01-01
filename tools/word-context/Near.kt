/*
 * Near <ru.words> <cyrillic.bin> <how many words> <near.txt>
 *
 * For every word of the list, the numbers of up to 16 other words that a slightly careless swipe of it reads as, best
 * first, one line a word. Built together with GlideNet.kt, GlideLexicon.kt and GlideKeyMap.kt of the app; minutes of
 * work for all cores of a laptop with the 150,000 commonest words.
 */
import dev.patrickgold.florisboard.ime.text.gestures.*
import java.io.File
import java.util.concurrent.*
import kotlin.math.*
import kotlin.random.Random
fun main(a: Array<String>) {
    val words = GlideWords.load(File(a[0]).readBytes()); val rows = listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбю"); val letters = rows.joinToString("")
    val keys = GlideKeys(rows.flatMap { r -> r.indices.map { it + .5f + (11 - r.length) / 2f } }.toFloatArray(), rows.flatMapIndexed { i, r -> r.map { i + GlideKeys.FIRST_ROW } }.toFloatArray(), 11f)
    fun key(c: Char) = when (c.lowercaseChar()) { 'ё' -> letters.indexOf('е'); 'ъ' -> letters.indexOf('ь'); else -> letters.indexOf(c.lowercaseChar()) }
    val id = HashMap<String, Int>()
    fun f(s: String) = s.lowercase().replace('ё', 'е')
    for (i in 0 until words.size) id.putIfAbsent(f(words.word(i)), i)
    val tree = GlideTree(words) { c -> if (!c.isLetter()) null else key(c).let { if (it < 0) intArrayOf() else intArrayOf(it) } }
    val T = 8; val pool = Executors.newFixedThreadPool(T); val out = arrayOfNulls<String>(words.size); val N = a[2].toInt()
    (0 until T).map { th -> pool.submit { val net = GlideNet.load(File(a[1]).readBytes()); val rnd = Random(th)
        for (i in 0 until N) if (i % T == th) { val w = words.word(i); val me = id.getValue(f(w)); if (me != i) continue
            val st = w.filter { it.isLetter() }.map(::key).filter { it >= 0 }.let { l -> l.filterIndexed { j, k -> j == 0 || l[j - 1] != k } }; if (st.size < 2) continue
            val sx = st.map { keys.x[it] + (rnd.nextFloat() - .5f) * .9f }; val sy = st.map { keys.y[it] + (rnd.nextFloat() - .5f) * .6f }
            val x = ArrayList<Float>(); val y = ArrayList<Float>(); val t = ArrayList<Float>(); var now = 0f
            for (k in 1 until st.size) { val dx = sx[k] - sx[k - 1]; val dy = sy[k] - sy[k - 1]; val p = max(3, (hypot(dx, dy) * 6).toInt()); for (q in (if (x.isEmpty()) 0 else 1)..p) { x += sx[k - 1] + dx * q / p; y += sy[k - 1] + dy * q / p; t += now; now += if (min(q, p - q) <= 1) 18f else 9f } }
            val tr = GlideTrace.of(x.toFloatArray(), y.toFloatArray(), t.toFloatArray(), x.size) ?: continue
            out[i] = tree.decode(net.run(tr, keys), 24).map { id.getValue(f(it.first)) }.distinct().filter { it != me }.take(16).joinToString(" ") } } }.forEach { it.get() }
    pool.shutdown(); File(a[3]).writeText(out.joinToString("\n") { it ?: "" })
}
