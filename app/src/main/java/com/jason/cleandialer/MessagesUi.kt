package com.jason.cleandialer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** Looks up the saved contact for a phone number. Sender names such as "MTN" never match a contact. */
class ContactIndex(contacts: List<Contact>) {
    private val map = HashMap<String, Contact>()

    init {
        for (c in contacts) {
            val k = c.number.filter { it.isDigit() }.takeLast(9)
            if (k.length >= 5 && !map.containsKey(k)) map[k] = c
        }
    }

    fun find(address: String): Contact? {
        if (address.any { it.isLetter() }) return null
        val k = address.filter { it.isDigit() }.takeLast(9)
        return if (k.length < 5) null else map[k]
    }
}

/** Screens of the Messages app that open on top of the conversation list. */
sealed interface MsgScreen {
    data class Chat(val address: String, val threadId: Long?, val prefill: String = "") : MsgScreen
    data class NewMessage(val prefill: String = "") : MsgScreen
    data class Info(val address: String, val threadId: Long?) : MsgScreen
    object Blocked : MsgScreen
    object Display : MsgScreen
}

/** Slides a screen in from the right when it opens. */
@Composable
fun SlideIn(content: @Composable () -> Unit) {
    val state = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        visibleState = state,
        enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
        exit = ExitTransition.None,
    ) {
        Box(Modifier.fillMaxSize().background(colors.background)) { content() }
    }
}

/** Round glass button used in the top bars. */
@Composable
fun GlassCircle(icon: ImageVector, description: String, size: Dp = 42.dp, tint: Color = colors.text, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .glass(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, tint = tint) }
}

/** Two-option switcher such as "Messages | Promotions". */
@Composable
fun SegmentedTabs(options: List<String>, selected: Int, badges: List<Int>, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(colors.surface)
            .padding(4.dp),
    ) {
        options.forEachIndexed { i, label ->
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .background(if (i == selected) colors.key else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                val badge = badges.getOrElse(i) { 0 }
                if (badge > 0) {
                    Box(
                        Modifier
                            .padding(start = 6.dp)
                            .clip(CircleShape)
                            .background(colors.accent)
                            .padding(horizontal = 7.dp, vertical = 1.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (badge > 99) "99+" else badge.toString(), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

class SheetAction(val label: String, val destructive: Boolean = false, val onClick: () -> Unit)

/** A simple list of choices in a dialog (long-press menus). */
@Composable
fun ActionDialog(title: String, actions: List<SheetAction>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(title, color = colors.text, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                actions.forEach { a ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.key)
                            .clickable {
                                onDismiss()
                                a.onClick()
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        Text(
                            a.label,
                            color = if (a.destructive) colors.red else colors.text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = colors.accent) } },
    )
}

/** Yes/No dialog for destructive actions. */
@Composable
fun ConfirmDialog(title: String, message: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text(title, color = colors.text, fontWeight = FontWeight.Bold) },
        text = { Text(message, color = colors.secondary) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(confirmLabel, color = colors.red, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = colors.accent) } },
    )
}

/**
 * A row that slides to the left to reveal buttons behind it (like swiping a chat in iOS Messages).
 * [actions] draws the buttons; call the function it receives to slide the row shut again.
 */
@Composable
fun SwipeRow(
    actionWidth: Dp,
    actions: @Composable (close: () -> Unit) -> Unit,
    content: @Composable () -> Unit,
) {
    val maxPx = with(LocalDensity.current) { actionWidth.toPx() }
    var offset by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val animated by animateFloatAsState(
        targetValue = offset,
        animationSpec = if (dragging) snap() else spring(stiffness = Spring.StiffnessMediumLow),
        label = "swipe",
    )

    Box(Modifier.fillMaxWidth()) {
        Row(Modifier.matchParentSize(), horizontalArrangement = Arrangement.End) {
            Box(Modifier.width(actionWidth).fillMaxHeight()) { actions { offset = 0f } }
        }
        Box(
            Modifier
                .offset { IntOffset(animated.roundToInt(), 0) }
                .background(colors.background)
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta -> offset = (offset + delta).coerceIn(-maxPx, 0f) },
                    onDragStarted = { dragging = true },
                    onDragStopped = {
                        dragging = false
                        offset = if (offset < -maxPx * 0.4f) -maxPx else 0f
                    },
                ),
        ) { content() }
    }
}
