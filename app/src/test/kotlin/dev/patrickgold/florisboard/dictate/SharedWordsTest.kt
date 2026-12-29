/*
 * Copyright (C) 2026 davnozdu (Dictator)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate

import kotlin.test.Test
import kotlin.test.assertEquals

class SharedWordsTest {
    @Test
    fun `what she was taught is added once, and the list stays as it was typed`() {
        assertEquals("Кучера", SharedWords.edited("", listOf("Кучера"), emptyList()))
        assertEquals("OAuth, Renée\nКучера", SharedWords.edited("OAuth, Renée\n", listOf("Кучера", "renée", "кучера"), emptyList()))
    }

    @Test
    fun `what she was told to forget goes, and nothing else`() {
        assertEquals("OAuth, Kubernetes", SharedWords.edited("OAuth, Renée, Kubernetes", emptyList(), listOf("renée")))
        assertEquals("OAuth\nKubernetes", SharedWords.edited("OAuth\nRenée\nKubernetes", emptyList(), listOf("Renée")))
        assertEquals("OAuth", SharedWords.edited("OAuth", emptyList(), listOf("Auth")))
    }

    @Test
    fun `short words of the dictionary are left out, for they would be heard everywhere`() {
        assertEquals(listOf("Яна", "Кучера"), SharedWords.pick(listOf("Яна", "ок"), listOf("щас", "Кучера", "яна", "a1b2")))
    }
}
