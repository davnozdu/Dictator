package dev.patrickgold.florisboard.ime.smartbar

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import dev.patrickgold.florisboard.ime.input.LocalInputFeedbackController
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData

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
    val usual = LocalViewConfiguration.current
    // Compose lends every small button a wider ring that answers for it. Not here.
    val exact = remember(usual) {
        object : ViewConfiguration by usual {
            override val minimumTouchTargetSize = DpSize.Zero
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides exact) {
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
