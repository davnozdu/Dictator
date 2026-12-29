package dev.patrickgold.florisboard.ime.text.gestures

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Where the letter keys are, in units of a key: [x] from the left edge of the letters in key widths, [y]
 * in rows, the first row of letters being at [FIRST_ROW]. That is the frame of reference [GlideNet] was
 * trained in, whatever the screen, the layout or the size of the keyboard.
 */
class GlideKeys(val x: FloatArray, val y: FloatArray, val widthInKeys: Float) {
    val size get() = x.size

    companion object {
        const val FIRST_ROW = 0.6f
    }
}

/** A swipe as even steps along its path, in the units of [GlideKeys]; [dt] is the time each step took, in ms. */
class GlideTrace(val x: FloatArray, val y: FloatArray, val dt: FloatArray, val size: Int) {
    companion object {
        const val MAX_STEPS = 96
        private const val STEP = 0.25f
        private const val MIN_LENGTH = 0.3f

        /**
         * Evens out the [n] points a finger left, or null when it hardly moved. Steps are a quarter of a key,
         * longer ones for a swipe that would not fit into [MAX_STEPS] of them.
         */
        fun of(px: FloatArray, py: FloatArray, time: FloatArray, n: Int): GlideTrace? {
            var length = 0f
            for (i in 1 until n) length += hypot(px[i] - px[i - 1], py[i] - py[i - 1])
            if (length < MIN_LENGTH) return null
            val m = min(MAX_STEPS, max(4, (length / STEP).toInt() + 1))
            val step = length / (m - 1)
            val x = FloatArray(m)
            val y = FloatArray(m)
            val dt = FloatArray(m)
            x[0] = px[0]
            y[0] = py[0]
            var k = 1
            var walked = 0f
            var last = time[0]
            for (i in 1 until n) {
                val dx = px[i] - px[i - 1]
                val dy = py[i] - py[i - 1]
                val s = hypot(dx, dy)
                if (s == 0f) continue
                while (k < m && k * step <= walked + s) {
                    val f = min(1f, (k * step - walked) / s)
                    x[k] = px[i - 1] + dx * f
                    y[k] = py[i - 1] + dy * f
                    val t = time[i - 1] + (time[i] - time[i - 1]) * f
                    dt[k] = max(0f, t - last)
                    last = t
                    k++
                }
                walked += s
            }
            // Rounding can leave the last step unreached; it is where the finger was lifted.
            while (k < m) {
                x[k] = px[n - 1]
                y[k] = py[n - 1]
                dt[k] = max(0f, time[n - 1] - last)
                last = time[n - 1]
                k++
            }
            return GlideTrace(x, y, dt, m)
        }
    }
}

/**
 * The network that reads a swipe: a small stack of convolutions over the steps of a [GlideTrace].
 *
 * It never sees letters. For each step it says how likely the finger was aiming at a key there at all,
 * and where, as two soft spots relative to the finger. Which key that is follows from where the keys are, so
 * one network serves every layout: it was trained on Russian and English swipes and reads Czech too.
 * How it is trained is in `tools/glide-net/`.
 */
class GlideNet private constructor(
    private val width: Int,
    private val kernels: IntArray,
    private val dilations: IntArray,
    private val w: List<FloatArray>,
) {
    /**
     * For each step, the log-probability of "no key pressed here" at 0 and of each key `k` of [keys] at `k + 1`.
     */
    fun run(trace: GlideTrace, keys: GlideKeys): Array<FloatArray> {
        val n = trace.size
        val input = features(trace, keys)
        var h = FloatArray(n * width)
        convolveIn(input, n, h)
        val a = FloatArray(n * width)
        val b = FloatArray(n * width)
        for (i in kernels.indices) {
            val at = 2 + i * 6
            depthwise(h, n, kernels[i], dilations[i], w[at], w[at + 1], a)
            dense(a, n, width, width, w[at + 2], w[at + 3], b)
            for (j in b.indices) b[j] = max(0f, b[j])
            dense(b, n, width, width, w[at + 4], w[at + 5], a)
            for (j in h.indices) h[j] += a[j]
        }
        for (j in h.indices) h[j] = max(0f, h[j])
        val out = FloatArray(n * OUTPUTS)
        dense(h, n, width, OUTPUTS, w[w.size - 2], w[w.size - 1], out)
        return Array(n) { t -> keyProbabilities(out, t, trace, keys) }
    }

    private fun features(trace: GlideTrace, keys: GlideKeys): FloatArray {
        val n = trace.size
        val x = trace.x
        val y = trace.y
        val pace = FloatArray(n) { ln(1f + trace.dt[it]) / 3f - 1f }
        val f = FloatArray(n * INPUTS)
        for (t in 0 until n) {
            var nearest = 0
            var best = Float.MAX_VALUE
            for (k in 0 until keys.size) {
                val dx = x[t] - keys.x[k]
                val dy = y[t] - keys.y[k]
                val d = dx * dx + dy * dy
                if (d < best) {
                    best = d
                    nearest = k
                }
            }
            val o = t * INPUTS
            f[o] = x[t] / keys.widthInKeys - 0.5f
            f[o + 1] = y[t] / 3f - 0.6f
            if (t > 0) {
                f[o + 2] = (x[t] - x[t - 1]) * 4f
                f[o + 3] = (y[t] - y[t - 1]) * 4f
            }
            if (t < n - 1) {
                f[o + 4] = (x[t + 1] - x[t]) * 4f
                f[o + 5] = (y[t + 1] - y[t]) * 4f
                f[o + 7] = pace[t + 1]
            }
            f[o + 6] = pace[t]
            f[o + 8] = keys.x[nearest] - x[t]
            f[o + 9] = keys.y[nearest] - y[t]
            f[o + 10] = min(t / 8f, 1f)
            f[o + 11] = min((n - 1 - t) / 8f, 1f)
            f[o + 12] = n / 96f
        }
        return f
    }

    private fun convolveIn(f: FloatArray, n: Int, h: FloatArray) {
        val weights = w[0]
        for (t in 0 until n) {
            val o = t * width
            System.arraycopy(w[1], 0, h, o, width)
            for (tap in 0 until 3) {
                val s = t + tap - 1
                if (s < 0 || s >= n) continue
                for (i in 0 until INPUTS) {
                    val v = f[s * INPUTS + i]
                    val q = (tap * INPUTS + i) * width
                    for (j in 0 until width) h[o + j] += v * weights[q + j]
                }
            }
        }
    }

    private fun depthwise(h: FloatArray, n: Int, kernel: Int, dilation: Int, weights: FloatArray, bias: FloatArray, out: FloatArray) {
        for (t in 0 until n) {
            val o = t * width
            System.arraycopy(bias, 0, out, o, width)
            for (tap in 0 until kernel) {
                val s = t + (tap - kernel / 2) * dilation
                if (s < 0 || s >= n) continue
                val from = s * width
                val q = tap * width
                for (j in 0 until width) out[o + j] += h[from + j] * weights[q + j]
            }
        }
    }

    /** Written as sums of scaled rows, the one shape of this loop that ART turns into vector instructions. */
    private fun dense(x: FloatArray, n: Int, inputs: Int, outputs: Int, weights: FloatArray, bias: FloatArray, out: FloatArray) {
        val row = FloatArray(outputs)
        for (t in 0 until n) {
            System.arraycopy(bias, 0, row, 0, outputs)
            for (i in 0 until inputs) {
                val v = x[t * inputs + i]
                if (v == 0f) continue
                val q = i * outputs
                for (j in 0 until outputs) row[j] += v * weights[q + j]
            }
            System.arraycopy(row, 0, out, t * outputs, outputs)
        }
    }

    private fun keyProbabilities(out: FloatArray, t: Int, trace: GlideTrace, keys: GlideKeys): FloatArray {
        val o = t * OUTPUTS
        val r = FloatArray(keys.size + 1)
        r[0] = out[o]
        for (k in 0 until keys.size) {
            var sum = Float.NEGATIVE_INFINITY
            for (spot in 0 until SPOTS) {
                val g = o + 1 + spot * 5
                val sx = out[g + 3].coerceIn(-2.5f, 2f)
                val sy = out[g + 4].coerceIn(-2.5f, 2f)
                val dx = (keys.x[k] - trace.x[t] - out[g + 1]) * exp(-sx)
                val dy = (keys.y[k] - trace.y[t] - out[g + 2]) * exp(-sy)
                sum = logAdd(sum, out[g] - 0.5f * (dx * dx + dy * dy) - sx - sy)
            }
            r[k + 1] = sum
        }
        var top = Float.NEGATIVE_INFINITY
        for (v in r) top = max(top, v)
        var total = 0f
        for (v in r) total += exp(v - top)
        val norm = top + ln(total)
        for (j in r.indices) r[j] -= norm
        return r
    }

    companion object {
        private const val MAGIC = 0x314e4c47 // "GLN1"
        private const val INPUTS = 13
        private const val SPOTS = 2
        private const val OUTPUTS = 1 + SPOTS * 5

        /** Reads what `tools/glide-net/export.py` wrote: a short header and the weights as 16-bit floats. */
        fun load(bytes: ByteArray): GlideNet {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(b.int == MAGIC) { "not a glide network" }
            val width = b.int
            val blocks = b.int
            require(b.int == INPUTS && b.int == OUTPUTS) { "a glide network of another version" }
            val kernels = IntArray(blocks)
            val dilations = IntArray(blocks)
            for (i in 0 until blocks) {
                kernels[i] = b.int
                dilations[i] = b.int
            }
            fun take(n: Int) = FloatArray(n) { halfToFloat(b.short.toInt() and 0xffff) }
            val weights = buildList {
                add(take(3 * INPUTS * width))
                add(take(width))
                for (kernel in kernels) {
                    add(take(kernel * width))
                    add(take(width))
                    repeat(2) {
                        add(take(width * width))
                        add(take(width))
                    }
                }
                add(take(width * OUTPUTS))
                add(take(OUTPUTS))
            }
            require(!b.hasRemaining()) { "a glide network of the wrong size" }
            return GlideNet(width, kernels, dilations, weights)
        }

        private fun halfToFloat(half: Int): Float {
            val sign = half and 0x8000 shl 16
            val exponent = half ushr 10 and 0x1f
            val mantissa = half and 0x3ff
            if (exponent == 0) return (if (sign != 0) -1f else 1f) * mantissa * 5.9604645e-8f
            return Float.fromBits(sign or (exponent + 112 shl 23) or (mantissa shl 13))
        }
    }
}

/** log(exp(a) + exp(b)) */
internal fun logAdd(a: Float, b: Float): Float {
    val high = max(a, b)
    val low = min(a, b)
    return if (high - low > 14f || low == Float.NEGATIVE_INFINITY) high else high + ln(1f + exp(low - high))
}
