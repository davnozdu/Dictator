/*
 * Copyright (C) 2026 davnozdu (Dictator)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.provider

import kotlin.math.exp
import kotlin.math.ln1p
import kotlin.math.max
import kotlin.math.min

/** The decoder of a transducer, step by step. */
internal interface Transducer<S> {
    val frames: Int
    val blank: Int

    /** The state after [token]; `null`: the beginning of the phrase. */
    fun predict(state: S?, token: Int): S

    /** Logarithms of the probabilities, valid until the next call. */
    fun odds(frame: Int, state: S): FloatArray
}

/**
 * The user's own words as a tree of letters, because the model may build the same word of different pieces. The same as
 * in Raya (`speech/Guesses.kt`) and in the desktop dictation (`src/beam.rs` of LLM-dict).
 */
internal class OwnWords(words: List<String>, tokens: List<String>) {
    private class Node {
        val next = HashMap<Char, Int>()
        var end = false
    }

    /** Where a guess is inside a word. [node] below zero: in the middle of another word. */
    class Place(val node: Int, val pending: Float)

    private val nodes = arrayListOf(Node())
    private val pieces = tokens.map { token -> CharArray(token.length) { fold(token[it]) } }

    init {
        for (word in words) {
            var at = 0
            for (c in word.trim()) at = nodes[at].next.getOrPut(fold(c)) { nodes += Node(); nodes.lastIndex }
            if (at != 0) nodes[at].end = true
        }
    }

    /** The most that each token can add. */
    val most = FloatArray(pieces.size) { pieces[it].size * BONUS }

    /** The place after [token] and what it adds to the score. */
    fun advance(from: Place, token: Int): Pair<Place, Float> {
        var node = from.node
        var pending = from.pending
        var gain = 0f
        for (c in pieces[token]) {
            if (node >= 0) {
                if (node == 0 && c == ' ') continue
                val next = nodes[node].next[c]
                if (next != null) {
                    gain += BONUS
                    pending += BONUS
                    node = next
                    // The word is said; an ending after it takes nothing back.
                    if (nodes[next].end) pending = 0f
                    continue
                }
                gain -= pending
                pending = 0f
            }
            // A word begins only where a word begins.
            node = if (c.isLetterOrDigit()) -1 else 0
        }
        return Place(node, pending) to gain
    }

    companion object {
        const val BONUS = 0.6f
        val START = Place(0, 0f)

        private fun fold(c: Char) = when (val lower = c.lowercaseChar()) {
            'ё' -> 'е'
            '\u2581' -> ' '
            else -> lower
        }
    }
}

/** Follows four guesses at once and takes the likeliest, leaning a little to the user's own words. */
internal object NameSearch {
    private const val BEAM = 4

    private class Guess<S>(val tokens: IntArray, var score: Float, val state: S, val place: OwnWords.Place)

    private class Step(val from: Int, val token: Int, val score: Float, val place: OwnWords.Place)

    /** [most]: tokens in one frame, as the model was trained. */
    fun <S> search(model: Transducer<S>, words: OwnWords, most: Int): IntArray {
        val blank = model.blank
        var beam = listOf(Guess(IntArray(0), 0f, model.predict(null, blank), OwnWords.START))
        for (frame in 0 until model.frames) {
            val done = ArrayList<Guess<S>>()
            var active = beam
            for (step in 0..most) {
                // Only the best few are kept, the best first: what cannot come among them is not even looked at.
                val grown = ArrayList<Step>(BEAM + 1)
                active.forEachIndexed { i, guess ->
                    val odds = model.odds(frame, guess.state)
                    finish(done, guess, guess.score + odds[blank])
                    if (step < most) {
                        for (token in odds.indices) {
                            val odd = odds[token]
                            if (token == blank || grown.size == BEAM &&
                                guess.score + odd + words.most[token] <= grown[BEAM - 1].score
                            ) {
                                continue
                            }
                            val (place, gain) = words.advance(guess.place, token)
                            val score = guess.score + odd + gain
                            val at = grown.indexOfFirst { it.score < score }.let { if (it < 0) grown.size else it }
                            if (at == BEAM) continue
                            grown.add(at, Step(i, token, score, place))
                            if (grown.size > BEAM) grown.removeAt(BEAM)
                        }
                    }
                }
                done.sortByDescending { it.score }
                val bar = if (done.size >= BEAM) done[BEAM - 1].score else Float.NEGATIVE_INFINITY
                val before = active
                active = grown.filter { it.score > bar }.map {
                    val from = before[it.from]
                    Guess(from.tokens + it.token, it.score, model.predict(from.state, it.token), it.place)
                }
                if (active.isEmpty()) break
            }
            done.sortByDescending { it.score }
            beam = done.take(BEAM)
        }
        return beam.maxByOrNull { it.score - it.place.pending }?.tokens ?: IntArray(0)
    }

    /** The same words found in two ways are twice as likely. */
    private fun <S> finish(done: ArrayList<Guess<S>>, guess: Guess<S>, score: Float) {
        val same = done.find { it.tokens.contentEquals(guess.tokens) }
        if (same == null) {
            done += Guess(guess.tokens, score, guess.state, guess.place)
            return
        }
        val high = max(same.score, score)
        val low = min(same.score, score)
        same.score = high + ln1p(exp(low - high))
    }
}
