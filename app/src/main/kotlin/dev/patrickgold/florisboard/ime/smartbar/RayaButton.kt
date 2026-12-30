package dev.patrickgold.florisboard.ime.smartbar

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.dictate.Raya
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.input.LocalInputFeedbackController
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.keyboardManager
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The voice assistant. It must never be taken for the mic, nor hit instead of anything: it stands at the other end
 * of the row, in the colours of Raya whatever the theme, and answers only within its own circle. Around the circle
 * nothing answers, the widest gap being on the side of its neighbour ([first]: it begins the row).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RowScope.RayaButton(first: Boolean, aboutSelection: Boolean) {
    val context = LocalContext.current
    val feedback = LocalInputFeedbackController.current
    OnlyWhereItIs {
        Box(
            modifier = Modifier
                .align(Alignment.CenterVertically)
                .padding(start = if (first) EDGE else GAP, end = if (first) GAP else EDGE)
                .size(FlorisImeSizing.smartbarHeight * 0.8f)
                .clip(CircleShape)
                .background(COLORS)
                .semantics { contentDescription = "Голосовой помощник Рая" }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        Raya.touch(context)
                    }
                }
                .combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = "Окно для вопроса",
                    onLongClick = {
                        feedback.keyLongPress(TextKeyData.UNSPECIFIED)
                        Raya.ask(context, aboutSelection)
                    },
                    onClick = {
                        feedback.keyPress(TextKeyData.UNSPECIFIED)
                        Raya.talk(context, aboutSelection)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Image(STAR, contentDescription = null, modifier = Modifier.fillMaxSize(0.66f))
        }
    }
}

/**
 * Everything in the field at once, for a prompt or a question to Raya about it; pressed again, nothing. It stands next to
 * her, but no finger should take one for the other: square and blue where she is round and green, with the same gap
 * between them that answers to nobody. [outermost]: she is not there, and this one is at the end of the row.
 */
@Composable
internal fun RowScope.SelectAllButton(first: Boolean, outermost: Boolean) {
    val context = LocalContext.current
    val keyboardManager by context.keyboardManager()
    val editorInstance by context.editorInstance()
    val feedback = LocalInputFeedbackController.current
    val selected by remember(editorInstance) {
        editorInstance.activeContentFlow.map { it.selection.isSelectionMode }.distinctUntilChanged()
    }.collectAsState(initial = editorInstance.activeContent.selection.isSelectionMode)
    val outside = if (outermost) EDGE else 0.dp
    OnlyWhereItIs {
        Box(
            modifier = Modifier
                .align(Alignment.CenterVertically)
                .padding(start = if (first) outside else GAP, end = if (first) GAP else outside)
                .size(FlorisImeSizing.smartbarHeight * 0.8f)
                .clip(RoundedCornerShape(10.dp))
                .background(if (selected) SELECTED else SELECT)
                .semantics { contentDescription = if (selected) "Снять выделение" else "Выделить всё" }
                .clickable(role = Role.Button) {
                    feedback.keyPress(TextKeyData.CLIPBOARD_SELECT_ALL)
                    keyboardManager.inputEventDispatcher.sendDownUp(TextKeyData.CLIPBOARD_SELECT_ALL)
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                if (selected) Icons.Default.Deselect else Icons.Default.SelectAll,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(0.66f),
                colorFilter = ColorFilter.tint(Color.White),
            )
        }
    }
}

/** Compose lends every small button a wider ring that answers for it. Not here. */
@Composable
private fun OnlyWhereItIs(content: @Composable () -> Unit) {
    val usual = LocalViewConfiguration.current
    val exact = remember(usual) {
        object : ViewConfiguration by usual {
            override val minimumTouchTargetSize = DpSize.Zero
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides exact, content = content)
}

private val SELECT = Color(0xFF2F6FED)
private val SELECTED = Color(0xFFD9622B)

private val EDGE = 6.dp
private val GAP = 14.dp
private val COLORS = Brush.linearGradient(listOf(Color(0xFF73F594), Color(0xFF29D978)))

private val STAR: ImageVector = ImageVector.Builder(
    name = "Raya", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
).addPath(
    addPathNodes(
        "M10,4 C10.7,9.6 12.4,11.3 18,12 C12.4,12.7 10.7,14.4 10,20 C9.3,14.4 7.6,12.7 2,12 C7.6,11.3 9.3,9.6 10,4 Z " +
            "M18.5,2.5 C18.8,5 19.5,5.7 22,6 C19.5,6.3 18.8,7 18.5,9.5 C18.2,7 17.5,6.3 15,6 C17.5,5.7 18.2,5 18.5,2.5 Z",
    ),
    fill = SolidColor(Color(0xFF04291A)),
).build()
