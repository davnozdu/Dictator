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
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertContentEquals

class NameSearchTest {
    /** One token for every frame, then the blank. */
    private class Table(vararg val rows: FloatArray) : Transducer<Int> {
        override val frames = rows.size
        override val blank = rows[0].size - 1
        override fun predict(state: Int?, token: Int) = state?.plus(1) ?: 0
        override fun odds(frame: Int, state: Int) = rows[frame].copyOf().also { row ->
            if (state > frame) row[blank] = 20f
            val sum = ln(row.sumOf { exp(it.toDouble()) }).toFloat()
            for (i in row.indices) row[i] -= sum
        }
    }

    private val heard = Table(floatArrayOf(6f, 0f, 0f, 0f, 0f), floatArrayOf(0f, 5f, 4f, 0f, 0f))
    private val pieces = listOf(" ко", "мит", "ммит", " дом", "<blk>")

    private fun search(vararg words: String) = NameSearch.search(heard, OwnWords(words.toList(), pieces), 3)

    @Test
    fun `a word of the user is preferred to one that sounds almost the same`() {
        assertContentEquals(intArrayOf(0, 1), search())
        assertContentEquals(intArrayOf(0, 2), search("Коммит"))
        assertContentEquals(intArrayOf(0, 1), search("дом"))
    }

    @Test
    fun `a word that was only begun gives nothing`() {
        assertContentEquals(intArrayOf(0, 1), search("коммитикс"))
    }
}
