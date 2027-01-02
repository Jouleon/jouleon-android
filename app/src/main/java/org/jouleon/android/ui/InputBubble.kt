package org.jouleon.android.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.jouleon.android.ui.theme.CyberPalette
import org.jouleon.android.voice.NanoStatus
import kotlin.math.roundToInt

/** What the input bubble offers. One of them is the default that a tap on the bubble starts. */
enum class BubbleAction(val icon: ImageVector) {
    VOICE(Icons.Rounded.Mic),
    TYPE(Icons.Rounded.Keyboard),
    PHOTO(Icons.Rounded.CameraAlt),
    UNDO(Icons.AutoMirrored.Rounded.Undo),
    EXPLAIN(Icons.AutoMirrored.Rounded.MenuBook),
    HELP(Icons.AutoMirrored.Rounded.HelpOutline),
    ;

    fun label(s: AppStrings): String = when (this) {
        VOICE -> s.bubbleVoice
        TYPE -> s.bubbleType
        PHOTO -> s.bubblePhoto
        UNDO -> s.undoCd
        EXPLAIN -> s.encyclopediaTitle
        HELP -> s.helpCd
    }
}

/** Default action and place of the bubble, kept between two starts of the app. */
object BubblePrefs {
    private const val PREFS_NAME = "jouleon_prefs"
    private const val KEY_ACTION = "bubble_action"
    private const val KEY_X = "bubble_x"
    private const val KEY_Y = "bubble_y"

    /** On the right edge, above the lowest lines of the plot and the schematic. */
    private val START = Offset(1f, 0.86f)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun action(context: Context): BubbleAction =
        prefs(context).getString(KEY_ACTION, null).let { name -> BubbleAction.entries.find { it.name == name } } ?: BubbleAction.VOICE

    fun saveAction(context: Context, action: BubbleAction) =
        prefs(context).edit().putString(KEY_ACTION, action.name).apply()

    /** Place as a fraction of the free way in x and y, see [BubblePlacement]. */
    fun place(context: Context): Offset =
        prefs(context).let { Offset(it.getFloat(KEY_X, START.x), it.getFloat(KEY_Y, START.y)) }

    fun savePlace(context: Context, place: Offset) =
        prefs(context).edit().putFloat(KEY_X, place.x).putFloat(KEY_Y, place.y).apply()
}

/** Side of the whole control: the round button with the small menu button on its upper left rim. */
private val BUBBLE = 68.dp
private val BUTTON = 56.dp
private val MORE = 28.dp
private val MARGIN = 8.dp
private val MENU_WIDTH = 268.dp

/** Time in ms for which a new message stays beside the bubble. */
private const val MESSAGE_MS = 4500L

/**
 * Movable bubble over the whole screen of the app. A tap starts the default action, the small button on
 * it (or a long press) opens the menu with all actions, where a star sets the default. New messages
 * appear beside the bubble for a few seconds and stay in the menu.
 */
@Composable
fun InputBubble(
    isListening: Boolean,
    isProcessing: Boolean,
    rmsDb: Float,
    transcript: String,
    message: String,
    messageCount: Int,
    nanoStatus: NanoStatus,
    lastTranscript: String,
    onOpenCommandPopover: (prefillLast: Boolean) -> Unit,
    onVoiceClick: () -> Unit,
    onPhotoImportClick: () -> Unit,
    onUndoClick: () -> Unit,
    onExplain: () -> Unit,
    onOpenHelp: () -> Unit,
    onQuickPhrase: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalAppStrings.current
    val context = LocalContext.current.applicationContext
    val density = LocalDensity.current
    var default by remember { mutableStateOf(BubblePrefs.action(context)) }
    var place by remember { mutableStateOf(BubblePrefs.place(context)) }
    var dragStart by remember { mutableStateOf(place) }
    var area by remember { mutableStateOf(Size.Zero) }
    var isOpen by rememberSaveable { mutableStateOf(false) }

    val status = when {
        isListening && transcript.isNotBlank() -> "“$transcript”"
        isListening -> s.listeningBanner
        isProcessing -> s.processingBanner
        else -> message
    }
    // The number of the last message that was shown, so that a turn of the device does not repeat it.
    var shownCount by rememberSaveable { mutableIntStateOf(-1) }
    var isFresh by remember { mutableStateOf(false) }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(messageCount) {
        if (messageCount == shownCount) return@LaunchedEffect
        shownCount = messageCount
        isFresh = true
        delay(accessibility?.calculateRecommendedTimeoutMillis(MESSAGE_MS, containsIcons = false, containsText = true) ?: MESSAGE_MS)
        isFresh = false
    }

    val run = { action: BubbleAction ->
        isOpen = false
        when (action) {
            BubbleAction.VOICE -> onVoiceClick()
            BubbleAction.TYPE -> onOpenCommandPopover(false)
            BubbleAction.PHOTO -> onPhotoImportClick()
            BubbleAction.UNDO -> onUndoClick()
            BubbleAction.EXPLAIN -> onExplain()
            BubbleAction.HELP -> onOpenHelp()
        }
    }

    BackHandler(enabled = isOpen) { isOpen = false }
    if (isOpen) {
        // A tap beside the menu closes it and does nothing else.
        Box(
            Modifier.fillMaxSize()
                .background(CyberPalette.VoidBg.copy(alpha = 0.45f))
                .pointerInput(Unit) { detectTapGestures { isOpen = false } },
        )
    }

    val bubblePx = with(density) { BUBBLE.toPx() }
    val marginPx = with(density) { MARGIN.toPx() }
    Layout(
        modifier = modifier.fillMaxSize().onSizeChanged { area = Size(it.width.toFloat(), it.height.toFloat()) },
        content = {
            if (isOpen) {
                BubbleMenu(
                    default = default,
                    status = status,
                    nanoStatus = nanoStatus,
                    onRun = run,
                    onSetDefault = {
                        default = it
                        BubblePrefs.saveAction(context, it)
                    },
                    onStatusClick = {
                        isOpen = false
                        onOpenCommandPopover(lastTranscript.isNotBlank())
                    },
                    onQuickPhrase = {
                        isOpen = false
                        onQuickPhrase(it)
                    },
                    modifier = Modifier.layoutId("menu"),
                )
            }
            // The box is always there, so that a screen reader speaks each change of its text. It takes no
            // touches: the sheet and the plot below stay usable.
            Box(
                Modifier
                    .layoutId("message")
                    .widthIn(max = 300.dp)
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            ) {
                if (!isOpen && (isListening || isProcessing || isFresh)) {
                    Text(
                        text = status,
                        color = if (isListening) CyberPalette.NeonCyan else CyberPalette.TextPrimary,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(CyberPalette.PanelElevated.copy(alpha = 0.96f))
                            .border(1.dp, CyberPalette.BorderGlow, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                }
            }
            Bubble(
                action = default,
                isOpen = isOpen,
                isListening = isListening,
                isProcessing = isProcessing,
                rmsDb = rmsDb,
                // While it listens, a tap always stops, whatever the default is.
                onTap = { if (isListening) onVoiceClick() else if (isOpen) isOpen = false else run(default) },
                onMenu = { isOpen = !isOpen },
                onDragStart = { dragStart = place },
                onDrag = { place = BubblePlacement.dragged(dragStart, it, area, bubblePx, marginPx) },
                onDragEnd = { BubblePrefs.savePlace(context, place) },
                onOtherSide = {
                    place = Offset(if (place.x < 0.5f) 1f else 0f, place.y)
                    BubblePrefs.savePlace(context, place)
                },
                modifier = Modifier.layoutId("bubble"),
            )
        },
    ) { measurables, constraints ->
        val margin = MARGIN.toPx()
        val side = BUBBLE.roundToPx()
        val full = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val loose = constraints.copy(
            minWidth = 0,
            minHeight = 0,
            maxWidth = (constraints.maxWidth - 2 * margin.toInt()).coerceAtLeast(0),
            maxHeight = (constraints.maxHeight - 2 * margin.toInt()).coerceAtLeast(0),
        )
        val placeables = measurables.map { it.layoutId to it.measure(loose) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val at = BubblePlacement.corner(place, full, side.toFloat(), margin)
            for ((id, item) in placeables) {
                val size = Size(item.width.toFloat(), item.height.toFloat())
                val corner = when (id) {
                    "menu" -> BubblePlacement.menu(at, size, full, side.toFloat(), margin)
                    "message" -> BubblePlacement.aboveOrBelow(at, size, full, side.toFloat(), margin)
                    else -> at
                }
                // Where there is no room beside the bubble, the menu lies over it.
                item.place(corner.x.roundToInt(), corner.y.roundToInt(), zIndex = if (id == "menu") 1f else 0f)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    action: BubbleAction,
    isOpen: Boolean,
    isListening: Boolean,
    isProcessing: Boolean,
    rmsDb: Float,
    onTap: () -> Unit,
    onMenu: () -> Unit,
    onDragStart: () -> Unit,
    /** Gets the whole way from the start of the drag in px. */
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onOtherSide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalAppStrings.current
    val pulse by rememberInfiniteTransition(label = "bubbleIdle").animateFloat(
        initialValue = 0.92f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse",
    )
    val level by animateFloatAsState(1f + rmsDb * 0.45f, tween(90), label = "level")
    val color = when {
        isListening -> CyberPalette.NeonMagenta
        isProcessing -> CyberPalette.WireBlue
        else -> CyberPalette.NeonCyan
    }
    val holder = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)

    Box(
        modifier = modifier
            .size(BUBBLE)
            // At the edge of the screen a drag must not become the back gesture of the system.
            .systemGestureExclusion()
            .onGloballyPositioned { holder[0] = it }
            .pointerInput(Unit) {
                // The bubble moves under the finger, so the way is measured on the screen, not in the bubble.
                fun onScreen(position: Offset) = holder[0]?.takeIf { it.isAttached }?.localToRoot(position)
                var start: Offset? = null
                detectDragGestures(
                    onDragStart = {
                        start = onScreen(it)
                        currentOnDragStart()
                    },
                    onDragEnd = { currentOnDragEnd() },
                    onDragCancel = { currentOnDragEnd() },
                ) { change, _ ->
                    change.consume()
                    val from = start
                    val now = onScreen(change.position)
                    if (from != null && now != null) currentOnDrag(now - from)
                }
            },
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(BUTTON)
                .shadow(8.dp, CircleShape)
                .clip(CircleShape)
                .background(CyberPalette.PanelElevated)
                .combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = s.bubbleMenuCd,
                    onLongClick = onMenu,
                    onClick = onTap,
                )
                .semantics { customActions = listOf(CustomAccessibilityAction(s.bubbleMoveCd) { onOtherSide(); true }) },
            contentAlignment = Alignment.Center,
        ) {
            BubbleGlow(color) { if (isListening) level else pulse }
            Icon(
                imageVector = when {
                    isListening -> Icons.Rounded.Stop
                    isOpen -> Icons.Rounded.Close
                    else -> action.icon
                },
                contentDescription = when {
                    isListening -> s.bubbleStopCd
                    isOpen -> s.closeCd
                    else -> action.label(s)
                },
                tint = color,
                modifier = Modifier.size(26.dp),
            )
        }
        if (!isOpen && !isListening) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .size(MORE)
                    .clip(CircleShape)
                    .clickable(onClick = onMenu),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreHoriz,
                    contentDescription = s.bubbleMenuCd,
                    tint = CyberPalette.VoidBg,
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(CyberPalette.NeonCyan)
                        .padding(2.dp),
                )
            }
        }
    }
}

@Composable
private fun BubbleGlow(color: Color, scale: () -> Float) {
    Canvas(Modifier.fillMaxSize()) {
        val r = size.minDimension * 0.4f
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.3f), Color.Transparent)), radius = r)
        drawCircle(color.copy(alpha = 0.45f), (r * scale() * 1.1f).coerceAtMost(size.minDimension * 0.49f), style = Stroke(1.dp.toPx()))
        drawCircle(color, radius = r, style = Stroke(1.2.dp.toPx()))
    }
}

@Composable
private fun BubbleMenu(
    default: BubbleAction,
    status: String,
    nanoStatus: NanoStatus,
    onRun: (BubbleAction) -> Unit,
    onSetDefault: (BubbleAction) -> Unit,
    onStatusClick: () -> Unit,
    onQuickPhrase: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalAppStrings.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .width(MENU_WIDTH)
            .shadow(12.dp, shape)
            .clip(shape)
            .background(CyberPalette.PanelSurface)
            .border(1.dp, CyberPalette.NeonCyan.copy(alpha = 0.6f), shape)
            // Keeps a tap between the rows from closing the menu.
            .pointerInput(Unit) { detectTapGestures { } }
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = s.editLastCommandCd, onClick = onStatusClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = status.ifBlank { s.idleBanner },
                color = CyberPalette.TextPrimary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.Rounded.Edit, contentDescription = null, tint = CyberPalette.TextSecondary, modifier = Modifier.size(14.dp))
            Text(
                text = when (nanoStatus) {
                    NanoStatus.AVAILABLE, NanoStatus.DOWNLOADABLE -> "NANO"
                    NanoStatus.DOWNLOADING -> s.engineLoading
                    NanoStatus.CHECKING -> "…"
                    NanoStatus.UNAVAILABLE -> s.engineLocal
                },
                color = if (nanoStatus == NanoStatus.AVAILABLE) CyberPalette.MatrixEmerald else CyberPalette.TextMuted,
                style = MaterialTheme.typography.labelMedium,
                fontSize = 9.sp,
                maxLines = 1,
            )
        }

        BubbleAction.entries.forEach { action ->
            val isDefault = action == default
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clickable(role = Role.Button) { onRun(action) }
                        .padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(action.icon, contentDescription = null, tint = CyberPalette.NeonCyan, modifier = Modifier.size(22.dp))
                    Text(
                        text = action.label(s),
                        color = CyberPalette.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .toggleable(value = isDefault, role = Role.RadioButton) { onSetDefault(action) }
                        .semantics { contentDescription = s.bubbleDefaultCd(action.label(s)) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isDefault) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = null,
                        tint = if (isDefault) CyberPalette.NeonCyan else CyberPalette.TextMuted,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        Text(
            text = s.bubbleDefaultHint,
            color = CyberPalette.TextSecondary,
            style = MaterialTheme.typography.labelMedium,
            fontSize = 10.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            s.quickPhrases.forEach { phrase ->
                Text(
                    text = "“$phrase”",
                    color = CyberPalette.TextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(CyberPalette.VoidBg)
                        .border(1.dp, CyberPalette.BorderGlow.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                        .clickable { onQuickPhrase(phrase) }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                )
            }
        }
    }
}
