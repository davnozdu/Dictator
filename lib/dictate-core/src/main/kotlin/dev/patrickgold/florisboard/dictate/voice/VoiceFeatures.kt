package dev.patrickgold.florisboard.dictate.voice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The input of the speaker model: how loud each of 80 bands of the voice is, every hundredth of a second, the
 * way Kaldi computes it, less the average of each band. From 16 kHz mono audio between -1 and 1.
 */
object VoiceFeatures {
    const val BANDS = 80
    private const val FRAME = 400
    private const val HOP = 160
    private const val SIZE = 512

    private val window = FloatArray(FRAME) { (0.54 - 0.46 * cos(2 * PI * it / (FRAME - 1))).toFloat() }
    private val cosines = FloatArray(SIZE / 2) { cos(2 * PI * it / SIZE).toFloat() }
    private val sines = FloatArray(SIZE / 2) { -sin(2 * PI * it / SIZE).toFloat() }
    private val reversed = IntArray(SIZE) { Integer.reverse(it) ushr (32 - 9) }

    /** First bin and weights of each band. */
    private val bands: List<Pair<Int, FloatArray>> = run {
        fun mel(hz: Double) = 1127.0 * ln(1.0 + hz / 700.0)
        val low = mel(20.0)
        val step = (mel(8000.0) - low) / (BANDS + 1)
        List(BANDS) { band ->
            val left = low + band * step
            val weights = (0 until SIZE / 2).map { bin ->
                val at = mel(bin * 16000.0 / SIZE)
                min((at - left) / step, (left + 2 * step - at) / step).toFloat()
            }
            val first = weights.indexOfFirst { it > 0f }
            first to weights.subList(first, weights.indexOfLast { it > 0f } + 1).toFloatArray()
        }
    }

    /** Frame after frame, [BANDS] values each; empty when [audio] is shorter than one frame. */
    fun of(audio: FloatArray, from: Int = 0, to: Int = audio.size): FloatArray {
        if (to - from < FRAME) return FloatArray(0)
        val frames = 1 + (to - from - FRAME) / HOP
        val out = FloatArray(frames * BANDS)
        val re = FloatArray(SIZE)
        val im = FloatArray(SIZE)
        val average = DoubleArray(BANDS)
        for (t in 0 until frames) {
            val start = from + t * HOP
            var sum = 0f
            for (i in 0 until FRAME) sum += audio[start + i]
            val mean = sum / FRAME
            re.fill(0f)
            im.fill(0f)
            var previous = (audio[start] - mean) * 32768f
            for (i in 0 until FRAME) {
                val sample = (audio[start + i] - mean) * 32768f
                re[reversed[i]] = (sample - 0.97f * previous) * window[i]
                previous = sample
            }
            transform(re, im)
            for ((band, weighted) in bands.withIndex()) {
                val (first, weights) = weighted
                var energy = 0f
                for (i in weights.indices) energy += weights[i] * (re[first + i] * re[first + i] + im[first + i] * im[first + i])
                val value = ln(max(energy, 1.1920929e-7f))
                out[t * BANDS + band] = value
                average[band] += value.toDouble()
            }
        }
        for (i in out.indices) out[i] -= (average[i % BANDS] / frames).toFloat()
        return out
    }

    /** Fourier transform in place; the input is in bit-reversed order already. */
    private fun transform(re: FloatArray, im: FloatArray) {
        var half = 1
        while (half < SIZE) {
            val stride = SIZE / (2 * half)
            for (group in 0 until SIZE step 2 * half) for (k in 0 until half) {
                val a = group + k
                val b = a + half
                val c = cosines[k * stride]
                val s = sines[k * stride]
                val x = re[b] * c - im[b] * s
                val y = re[b] * s + im[b] * c
                re[b] = re[a] - x
                im[b] = im[a] - y
                re[a] += x
                im[a] += y
            }
            half *= 2
        }
    }
}
