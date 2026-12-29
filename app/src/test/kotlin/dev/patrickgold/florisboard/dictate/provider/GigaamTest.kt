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

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GigaamTest {
    private val vocabulary = GigaamVocabulary(
        listOf("<unk>", "\u2581при", "вет", "\u2581.", "\u2581«", "мир", "»", "\u2581мир", ",", "<blk>")
            .withIndex().joinToString("\n") { (i, token) -> "$token $i" },
    )

    @Test
    fun `tokens become words, and marks stand against them`() {
        assertEquals("привет, мир.", vocabulary.textOf(intArrayOf(1, 2, 8, 7, 3)))
        assertEquals("привет «мир».", vocabulary.textOf(intArrayOf(1, 2, 4, 5, 6, 3)))
    }

    @Test
    fun `what the model could not make out is left out`() {
        assertEquals("привет", vocabulary.textOf(intArrayOf(0, 1, 2, 0)))
        assertEquals("", vocabulary.textOf(intArrayOf()))
    }

    @Test
    fun `a vocabulary with a gap is refused`() {
        assertFailsWith<IllegalArgumentException> { GigaamVocabulary("a 0\nb 2") }
    }

    @Test
    fun `only the fast cores work, and never fewer than two`() {
        assertEquals(8, BatchThreads.countFast(List(6) { 3_628_800L } + List(2) { 4_608_000L }))
        assertEquals(4, BatchThreads.countFast(List(4) { 1_800_000L } + List(3) { 2_400_000L } + 2_840_000L))
        assertEquals(2, BatchThreads.countFast(List(8) { null }))
    }

    @Test
    fun `a matrix is turned over and squeezed into int8`() {
        val floats = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        for (v in floatArrayOf(1f, 0f, -2f, 0f)) floats.putFloat(v)
        val q = GigaamDevWeights.quantize(floats.array(), 0, inputs = 2, outputs = 2)
        // 1 / (2 / 127) is 63.5, which goes away from zero.
        assertContentEquals(byteArrayOf(64, -127, 0, 0), q.copyOf(4))
        val scales = ByteBuffer.wrap(q).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(2f / 127f, scales.getFloat(4))
        assertEquals(1f, scales.getFloat(8))
        assertContentEquals(ByteArray(8), q.copyOfRange(12, 20))
    }
}
