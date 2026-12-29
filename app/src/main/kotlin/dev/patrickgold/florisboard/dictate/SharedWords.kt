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

import android.content.Context
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.appContext
import dev.patrickgold.florisboard.dictate.data.prompts.CustomWordList
import dev.patrickgold.florisboard.glideTypingManager
import dev.patrickgold.florisboard.ime.dictionary.DictionaryManager
import dev.patrickgold.florisboard.ime.dictionary.PersonalDictionaryWriter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The names and words of the user that both recognizers, this keyboard's and Raya's, should hear right: the custom words
 * of the dictation and the personal dictionary, which also holds what was learned from typing. The keyboard keeps the
 * list; she gets a copy, and tells it what she was taught. All of it stays on the phone.
 */
internal object SharedWords {
    private val prefs by FlorisPreferenceStore
    private val changing = Mutex()

    /** Not for the main thread: it reads the dictionary. */
    fun all(): List<String> = pick(CustomWordList.parse(prefs.dictate.customWords.get()), personal())

    private fun dictionary() = DictionaryManager.default().run {
        loadUserDictionariesIfNecessary()
        florisUserDictionaryDao()
    }

    private fun personal(): List<String> = runCatching { dictionary()?.queryAll()?.map { it.word } }.getOrNull().orEmpty()

    /** What Raya was taught, or told to forget; the answer is the whole list. */
    suspend fun exchange(context: Context, learn: List<String>, forget: List<String>): List<String> = changing.withLock {
        // Until the settings are read the list looks empty, and writing it then would lose it.
        context.appContext().value.preferenceStoreLoaded.first { it }
        if (learn.isNotEmpty() || forget.isNotEmpty()) {
            val before = prefs.dictate.customWords.get()
            val after = edited(before, learn, forget)
            if (after != before) prefs.dictate.customWords.set(after)
            dictionary()?.let { dao ->
                PersonalDictionaryWriter.addWords(dao, learn.filter { ' ' !in it })
                for (word in forget) dao.query(word).filter { it.word.equals(word, ignoreCase = true) }.forEach(dao::delete)
            }
            context.glideTypingManager().value.invalidateWordData()
        }
        all()
    }

    /** The user's own list first; of the dictionary only what is long enough not to be heard into other words. */
    internal fun pick(custom: List<String>, personal: List<String>): List<String> =
        (custom.filter { it.length >= 3 } + personal.filter { word -> word.length >= 4 && word.all { it.isLetter() || it in "-'’" } })
            .distinctBy { it.lowercase() }.take(MOST)

    /** The list as it is written in the settings, with [learn] added and [forget] taken out; the rest stays as it was typed. */
    internal fun edited(list: String, learn: List<String>, forget: List<String>): String {
        fun same(a: String, b: String) = a.trim().equals(b.trim(), ignoreCase = true)
        var text = list
        if (forget.isNotEmpty()) {
            text = text.lines().map { line ->
                if (line.split(',').none { word -> forget.any { same(it, word) } }) return@map line
                line.split(',').filterNot { word -> forget.any { same(it, word) } }.joinToString(",").trim().ifEmpty { null }
            }.filterNotNull().joinToString("\n")
        }
        val known = CustomWordList.parse(text)
        val new = learn.map { it.replace(',', ' ').trim() }.filter { word -> word.isNotEmpty() && known.none { same(it, word) } }
        return (listOf(text.trimEnd()).filter { it.isNotEmpty() } + new.distinctBy { it.lowercase() }).joinToString("\n")
    }

    /** With more of them the search would lean to one of them everywhere. */
    private const val MOST = 500
}
