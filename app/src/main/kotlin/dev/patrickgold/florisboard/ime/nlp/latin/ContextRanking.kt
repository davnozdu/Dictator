/*
 * Copyright (C) 2026 davnozdu (Dictator)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.ime.nlp.latin

import dev.patrickgold.florisboard.ime.nlp.WordContext

/**
 * What the strip offers and a slip is read as where a [WordContext] knows the language. It takes the place of the
 * tables of word pairs, which stay for the languages without one. Frequencies are the dictionary's, 128..255 and
 * linear in the logarithm.
 *
 * What it is worth on real Russian sentences is in `tools/word-context/README.md`.
 */
internal object ContextRanking {
    /** What the whole range of frequencies is worth, in nats, and how much the words before count against it. */
    private const val FREQUENCY_SPAN = 9f
    private const val WEIGHT = 0.7f

    /** In the scale of [TouchScoring], where the taps have the last word. */
    private const val CORRECTION_WEIGHT = 0.4

    /** So many of the commonest words with a prefix are looked at, and so many of all words for the next one. */
    const val COMPLETIONS_CONSIDERED = 400
    const val NEXT_WORDS_CONSIDERED = 8000

    private fun rank(frequency: Int, context: Float) = (frequency - 128) / 127f * FREQUENCY_SPAN + WEIGHT * context

    /** The [max] best of [words], which all begin with what was typed. */
    fun <T> completions(
        words: List<T>,
        expected: WordContext.Expected,
        max: Int,
        text: (T) -> String,
        frequency: (T) -> Int,
    ): List<T> = words.map { it to rank(frequency(it), expected.score(text(it))) }
        .sortedByDescending { it.second }.take(max).map { it.first }

    /** The [max] likeliest next words out of [vocabulary], whose [frequencies] stand in the same order. */
    fun nextWords(
        vocabulary: WordContext.Vocabulary,
        frequencies: IntArray,
        expected: WordContext.Expected,
        max: Int,
    ): List<String> {
        val best = ArrayList<Pair<Int, Float>>(max + 1)
        for (i in frequencies.indices) {
            val rank = rank(frequencies[i], expected.score(vocabulary, i))
            if (best.size == max && rank <= best[max - 1].second) continue
            best.add(best.indexOfFirst { it.second < rank }.let { if (it < 0) best.size else it }, i to rank)
            if (best.size > max) best.removeAt(max)
        }
        return best.map { vocabulary.words[it.first] }
    }

    /** For [CorrectionReaders]: what the words before add to the score of a candidate. */
    fun correctionScore(expected: WordContext.Expected): (String) -> Double = { CORRECTION_WEIGHT * expected.score(it) }
}
