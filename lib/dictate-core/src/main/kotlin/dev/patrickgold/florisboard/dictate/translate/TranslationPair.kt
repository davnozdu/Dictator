/*
 * Copyright (C) 2026 Dictator
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.translate

/**
 * The two languages the translate bar goes between: the owner's own, [HOME], and the one of the people around.
 * Codes are those of Raya's translator, see docs/translator-bridge.md in her project.
 */
object TranslationPair {
    const val HOME = "ru"
    const val AWAY = "cs"

    private val COUNTRIES = mapOf("ru" to "RU", "en" to "GB", "cs" to "CZ", "de" to "DE", "nl" to "NL")

    /** Every language there is, in the order they are offered. */
    val ALL: List<String> = listOf("ru", "cs", "en", "de", "nl")

    fun flagOf(code: String): String? = COUNTRIES[code]?.let { country ->
        buildString { for (letter in country) appendCodePoint(0x1F1E6 + (letter - 'A')) }
    }

    /**
     * Where a text goes that turned out to be written in the [target] language already: a Czech message pasted
     * into a bar that writes Czech is there to be understood. [away] is the foreign language used last.
     */
    fun otherThan(target: String, away: String): String =
        if (target != HOME) HOME else away.takeIf { it in ALL && it != HOME } ?: AWAY

    /** The language of a keyboard layout, as `ru-RU`, if the translator knows it. */
    fun codeOf(languageTag: String): String? = languageTag.lowercase().substringBefore('-').takeIf { it in ALL }
}
