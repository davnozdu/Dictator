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

/**
 * Puts together what the GigaAM engine recognises: it answers in token numbers, and [tokens] spells them.
 * The rules are those of the desktop dictation the engine comes from (LLM-dict, `src/gigaam.rs`).
 */
internal class GigaamVocabulary(text: String) {
    /** Every token by its number, with SentencePiece's word mark already turned into a space. */
    val tokens: List<String> = text.lineSequence().filter { it.isNotEmpty() }.mapIndexed { index, line ->
        // The number stands behind the last space: the token itself may contain one.
        val cut = line.lastIndexOf(' ')
        require(cut >= 0 && line.substring(cut + 1).toIntOrNull() == index) { "vocabulary line $index is broken" }
        line.substring(0, cut).replace('\u2581', ' ')
    }.toList()

    /** The text of [ids]. A space survives only in front of a word or an opening bracket, never before a mark. */
    fun textOf(ids: IntArray): String {
        val joined = buildString { for (id in ids) tokens[id].let { if (it != UNKNOWN) append(it) } }
        return buildString(joined.length) {
            for ((i, c) in joined.withIndex()) {
                if (c == ' ') {
                    val next = joined.getOrNull(i + 1)
                    val keep = next != null && (next.isLetterOrDigit() || next == '_' || next in OPENERS)
                    if (!keep || isEmpty()) continue
                }
                append(c)
            }
        }
    }

    private companion object {
        /** What the model writes for something it could not make out. */
        const val UNKNOWN = "<unk>"
        const val OPENERS = "«„“\"([{"
    }
}
