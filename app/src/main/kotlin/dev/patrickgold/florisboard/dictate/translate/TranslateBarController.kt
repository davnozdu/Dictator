/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 * Modified for Dictator: the translator was removed, this is what is left of its controller.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.translate

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The seam where Dictate's translate bar was. Dictator has no translator, but KeyboardManager, which the author
 * changes in almost every release, asks this class about it in some twenty places. Keeping those lines as they are
 * is what lets a new version of Dictate be merged; nothing opens the bar, so none of it ever runs.
 */
@Suppress("UNUSED_PARAMETER")
class TranslateBarController(
    context: Context,
    query: MutableStateFlow<String?>,
    cursor: MutableStateFlow<Int>,
    focused: MutableStateFlow<Boolean>,
    selection: MutableStateFlow<IntRange?>,
) {
    fun open() = Unit
    fun close(finish: Boolean = true) = Unit
    fun submit(sendEnter: () -> Unit) = Unit
    fun unfocus() = Unit
    fun onSelectionChanged(oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int) = Unit

    companion object {
        /** How long after our own edit a selection change in the app is still ours; the emoji search uses it. */
        const val OWN_EDIT_WINDOW_MS = 800L

        /** Whether the next letter typed into one of the keyboard's own fields starts a sentence. */
        fun startsSentence(query: String): Boolean =
            query.isBlank() || Regex("""(?:[.!?…]\s+|\n\s*)$""").containsMatchIn(query)
    }
}
