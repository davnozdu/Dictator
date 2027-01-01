/*
 * Copyright (C) 2025 The FlorisBoard Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.patrickgold.florisboard.ime.text.gestures

import android.content.Context
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.ime.nlp.WordSuggestionCandidate
import dev.patrickgold.florisboard.ime.text.keyboard.TextKey
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.nlpManager
import dev.patrickgold.florisboard.subtypeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.florisboard.lib.kotlin.collectLatestIn
import kotlin.math.min
import java.util.concurrent.atomic.AtomicLong

/**
 * Handles the [GlideTypingClassifier]. Basically responsible for linking [GlideTypingGesture.Detector]
 * with [GlideTypingClassifier].
 */
class GlideTypingManager(context: Context) : GlideTypingGesture.Listener {
    companion object {
        private const val MAX_SUGGESTION_COUNT = 8
    }

    private val prefs by FlorisPreferenceStore
    private val keyboardManager by context.keyboardManager()
    private val nlpManager by context.nlpManager()
    private val subtypeManager by context.subtypeManager()

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val planting = Dispatchers.Default.limitedParallelism(1)

    // One at a time, so that two words swiped in quick succession are committed in the order they were swiped.
    private val reading = Dispatchers.Default.limitedParallelism(1)
    private val glideTypingClassifier = NeuralGlideTypingClassifier(context)

    /** For the layouts there is no trained network for. */
    private val outlineClassifier by lazy { StatisticalGlideTypingClassifier(context) }
    // Only previews are disposable. Never skip the completed word from a previous gesture.
    private val previewVersion = AtomicLong()
    private var lastTime = android.os.SystemClock.uptimeMillis()

    init {
        // Switching either personal dictionary off or on changes the vocabulary just as much as editing a
        // word in it does (issue #263). The first emission arrives before anything is built, where
        // invalidateWordData is a no-op by design.
        prefs.dictionary.enableFlorisUserDictionary.asFlow().collectLatestIn(scope) { invalidateWordData() }
        prefs.dictionary.enableSystemUserDictionary.asFlow().collectLatestIn(scope) { invalidateWordData() }
    }

    override fun onGlideComplete(data: GlideTypingGesture.Detector.PointerData) {
        updateSuggestionsAsync(MAX_SUGGESTION_COUNT, true)
    }

    override fun onGlideCancelled() {
        previewVersion.incrementAndGet()
        glideTypingClassifier.clear()
    }

    override fun onGlideAddPoint(point: GlideTypingGesture.Detector.Position) {
        glideTypingClassifier.addGesturePoint(point)

        val time = android.os.SystemClock.uptimeMillis()
        if (prefs.glide.showPreview.get() && time - lastTime > prefs.glide.previewRefreshDelay.get()) {
            updateSuggestionsAsync(1, false)
            lastTime = time
        }
    }

    /**
     * Change the layout of the internal gesture classifier
     */
    fun setLayout(keys: List<TextKey>) {
        if (keys.isEmpty()) return
        val subtype = subtypeManager.activeSubtype
        // In order and off the main thread: the words of a language take a moment to read.
        scope.launch(planting) {
            glideTypingClassifier.setLayout(keys, subtype)
            if (!glideTypingClassifier.ready) outlineClassifier.setLayout(keys, subtype)
        }
    }

    /**
     * Tell the classifier that the vocabulary changed — a personal word was added, edited or removed
     * (issue #263). Without this the index and its pruner are built once per subtype and keep answering from
     * the vocabulary as it was, so a word added without leaving the keyboard could not be swiped.
     *
     * Off the main thread: rebuilding the index walks the whole dictionary. Nothing is being swiped at the
     * moment a word is added, so it does not race with a gesture in practice.
     */
    fun invalidateWordData() {
        scope.launch(planting) {
            glideTypingClassifier.invalidateWordData(subtypeManager.activeSubtype)
            if (!glideTypingClassifier.ready) outlineClassifier.invalidateWordData(subtypeManager.activeSubtype)
        }
    }

    /**
     * Asks gesture classifier for suggestions and then passes that on to the smartbar.
     * Also commits the most confident suggestion if [commit] is set. All happens on an async executor.
     * NB: only fetches [MAX_SUGGESTION_COUNT] suggestions.
     */
    private fun updateSuggestionsAsync(maxSuggestionsToShow: Int, commit: Boolean) {
        // Copied out at once: the next swipe may begin before this one has been read.
        val version = previewVersion.incrementAndGet()
        val points = glideTypingClassifier.points(finished = commit)

        scope.launch(reading) {
            if (!commit && version != previewVersion.get()) return@launch
            val suggestions = if (glideTypingClassifier.ready) {
                // Asked now, not as the finger left: by now the word swiped before this one stands in the text.
                glideTypingClassifier.suggest(points, MAX_SUGGESTION_COUNT, keyboardManager.textBeforeCursor())
            } else if (outlineClassifier.ready) {
                outlineClassifier.clear()
                points.positions().forEach(outlineClassifier::addGesturePoint)
                outlineClassifier.suggest(MAX_SUGGESTION_COUNT, keyboardManager.textBeforeCursor())
            } else {
                return@launch
            }

            withContext(Dispatchers.Main) {
                if (!commit && version != previewVersion.get()) return@withContext
                val suggestionList = buildList {
                    suggestions.subList(
                        1.coerceAtMost(min(commit.compareTo(false), suggestions.size)),
                        maxSuggestionsToShow.coerceAtMost(suggestions.size)
                    ).map { keyboardManager.fixCase(it) }.forEach {
                        add(WordSuggestionCandidate(it, confidence = 1.0))
                    }
                }

                // On completion, keep the alternatives in the suggestion strip: holdNext makes the
                // resetSuggestions that the commit below triggers a no-op, so they aren't wiped (issue #127).
                nlpManager.suggestDirectly(suggestionList, holdNext = commit)
                if (commit && suggestions.isNotEmpty()) {
                    keyboardManager.commitGesture(suggestions.first())
                }
            }
        }
    }
}
