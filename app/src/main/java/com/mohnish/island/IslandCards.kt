package com.mohnish.island

import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.app.ActivityOptions
import android.app.PendingIntent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

@Composable
internal fun Modifier.noRippleClick(
    id: String = "card_tap",
    interactionSource: MutableInteractionSource? = null,
    onClick: () -> Unit
): Modifier {
    val context = androidx.compose.ui.platform.LocalContext.current
    val ownSource = remember { MutableInteractionSource() }
    return this.clickable(
        interactionSource = interactionSource ?: ownSource,
        indication = null
    ) {
        Actions.haptic(context)
        DiagLog.log(DiagLog.STATE, "button tap id=$id")
        onClick()
    }
}

/** Press feedback for message/call buttons: quick scale dip while
 *  held (graphicsLayer only, layout never moves). */
@Composable
internal fun Modifier.pressScale(
    interaction: MutableInteractionSource,
    pressedScale: Float = 0.96f
): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    // Phase-deferred: scale state is read inside the layer
    // lambda, so press frames never recompose the host.
    val scale = animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = tween(
            if (pressed) 90 else 160, easing = FastOutSlowIn
        ),
        label = "pressScale"
    )
    return this.graphicsLayer {
        scaleX = scale.value; scaleY = scale.value
    }
}

@Composable
internal fun cardText(
    size: Float,
    weight: FontWeight = FontWeight.SemiBold,
    color: Color = Color.White,
    tabular: Boolean = false
): TextStyle {
    val resolved = LocalAlertColours.current
    val c = if (resolved != null) {
        color.dimForPureBlack(resolved)
    } else color
    return TextStyle(
        fontFamily = IslandFont, fontSize = size.sp,
        fontWeight = weight, color = c,
        fontFeatureSettings = if (tabular) "tnum" else null
    )
}

/**
 * Shared text-input focus owner for every island field
 * (Countdown/Timer/Pomodoro name, Pin note, inline reply).
 *
 * Root cause this replaces: each HUD hand-rolled
 * tap -> setReplyCard("toolbox") -> delay(90) -> one
 * requestFocus(), with the tap handler on the container Box
 * UNDER the BasicTextField that covers it — a centre tap on
 * the placeholder hit the field, never the handler, the
 * window stayed FLAG_NOT_FOCUSABLE (270) and the keyboard
 * silently never opened. Done/dispose only nulled replyCard,
 * leaving focus + IME behind.
 *
 * Now: tap AND onFocusChanged both trigger
 * OverlayController.setTextInputActive (synchronous 270->262
 * flip), then keyboard show retries at 0/50/150/300ms until
 * the IME inset proves the keyboard is up. Every exit —
 * Done, dispose, toolbox close, back (key or IME inset
 * falling) — funnels into dismiss(): hide keyboard,
 * clearFocus, replyCard null, flags restored.
 */
internal class HudTextFocusState(
    val replyId: String,
    val ownerKey: String
) {
    val focusRequester = FocusRequester()
    var focused by mutableStateOf(false)
        private set
    var active by mutableStateOf(false)
        private set

    // Wired by rememberHudTextFocus each composition.
    internal var scope: CoroutineScope? = null
    internal var keyboard: SoftwareKeyboardController? = null
    internal var clearComposeFocus: (() -> Unit)? = null
    internal var imeBottomPx: () -> Int = { 0 }

    private var retryJob: Job? = null
    private var imeHideJob: Job? = null
    private var imeSeen = false
    private var dismissing = false

    fun request(reason: String = "tap") {
        if (dismissing) return
        val alreadyActive = active &&
            OverlayController.isTextInputOwner(ownerKey)
        active = true
        if (!alreadyActive) imeSeen = imeBottomPx() > 0
        // Deterministic flag flip FIRST (262), before any
        // requestFocus/show() can race a non-focusable window.
        OverlayController.setTextInputActive(
            true, replyId, ownerKey, reason)
        OverlayController.registerTextInputDismissHandler(
            ownerKey) { dismiss(it) }
        // v4.2.76 checklist Enter: keyboard already up from
        // the previous line made the retry loop exit before
        // requestFocus, so focus stayed on the upper line.
        // Always move focus to THIS field first.
        try { focusRequester.requestFocus() }
        catch (e: Exception) { /* retries below */ }
        if (retryJob?.isActive == true) return
        val scope = scope ?: return
        retryJob = scope.launch {
            var elapsed = 0L
            for (offset in
                WindowSpec.KEYBOARD_SHOW_RETRY_OFFSETS_MS) {
                if (offset > elapsed) delay(offset - elapsed)
                elapsed = offset
                if (!active || dismissing) return@launch
                val ime = imeBottomPx()
                if (ime > 0) {
                    imeSeen = true
                    DiagLog.log(
                        DiagLog.WINDOW,
                        "textInput keyboard up owner=$replyId " +
                            "offset=${offset}ms imeBottom=$ime")
                    return@launch
                }
                try { focusRequester.requestFocus() }
                catch (e: Exception) { /* next retry */ }
                try { keyboard?.show() }
                catch (e: Exception) { /* next retry */ }
                DiagLog.log(
                    DiagLog.WINDOW,
                    "textInput show retry owner=$replyId " +
                        "offset=${offset}ms focused=$focused " +
                        "imeBottom=$ime")
            }
            // Last offset fired; inset may still be animating
            // in. The IME observer marks imeSeen when it lands;
            // no further show() spam.
            if (imeBottomPx() > 0) imeSeen = true
        }
    }

    fun onFocusChanged(state: FocusState) {
        focused = state.isFocused
        if (state.isFocused) {
            // Centre tap lands on the field itself: this is
            // the trigger that flips the window focusable.
            if (!active ||
                !OverlayController.isTextInputOwner(ownerKey)
            ) {
                request("focus")
            } else if (imeBottomPx() <= 0 &&
                retryJob?.isActive != true
            ) {
                request("focus-reshow")
            }
        } else if (active && !dismissing &&
            OverlayController.isTextInputOwner(ownerKey)
        ) {
            // Focus genuinely left (not to a successor field,
            // which would already own the keyboard): never
            // leave a focusable window + IME orphaned.
            dismiss("focus-lost")
        }
    }

    /** IME inset feed (snapshotFlow, no recomposition). */
    internal fun onImeBottom(bottomPx: Int) {
        if (bottomPx > 0) {
            imeSeen = true
            imeHideJob?.cancel()
            imeHideJob = null
            return
        }
        if (!WindowSpec.imeHiddenDismiss(
                active, imeSeen, bottomPx) || dismissing
        ) return
        if (imeHideJob?.isActive == true) return
        // Back/swipe-down: IME consumed the gesture, inset
        // fell. Grace period covers keyboard-switch transients.
        imeHideJob = scope?.launch {
            delay(350L)
            if (WindowSpec.imeHiddenDismiss(
                    active, imeSeen, imeBottomPx()) &&
                !dismissing
            ) {
                dismiss("back-ime-hidden")
            }
        }
    }

    fun dismiss(reason: String = "dismiss") {
        if (dismissing) return
        val owns = OverlayController.isTextInputOwner(ownerKey)
        if (!active && !focused && !owns) return
        dismissing = true
        active = false
        retryJob?.cancel(); retryJob = null
        imeHideJob?.cancel(); imeHideJob = null
        imeSeen = false
        try { keyboard?.hide() } catch (e: Exception) { }
        try { clearComposeFocus?.invoke() }
        catch (e: Exception) { }
        focused = false
        // IMM hide + view clearFocus + replyCard null +
        // deterministic 262->270/280 restore (stale-owner safe).
        OverlayController.setTextInputActive(
            false, replyId, ownerKey, reason)
        dismissing = false
    }

    companion object {
        private val ownerSeq =
            java.util.concurrent.atomic.AtomicInteger(0)
        internal fun nextOwnerId(): Int =
            ownerSeq.incrementAndGet()
    }

    internal fun onDispose() {
        if (active || focused ||
            OverlayController.isTextInputOwner(ownerKey)
        ) {
            dismiss("dispose")
        } else {
            OverlayController
                .unregisterTextInputDismissHandler(ownerKey)
        }
    }
}

@Composable
internal fun rememberHudTextFocus(
    replyId: String,
    autoFocus: Boolean = false
): HudTextFocusState {
    val state = remember(replyId) {
        HudTextFocusState(
            replyId,
            replyId + "#" +
                HudTextFocusState.nextOwnerId())
    }
    state.scope = rememberCoroutineScope()
    state.keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    state.clearComposeFocus = {
        focusManager.clearFocus(force = true)
    }
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    state.imeBottomPx = {
        // Overlay inset is authoritative when attached; the
        // Compose inset covers pre-attach / screenshot tests.
        maxOf(
            OverlayController.imeBottomPx(),
            imeInsets.getBottom(density))
    }
    // IME up/down without recomposing the HUD per inset frame
    // (the v4.2.32 pin-typing freeze lesson).
    LaunchedEffect(state, density) {
        snapshotFlow { imeInsets.getBottom(density) }
            .distinctUntilChanged()
            .collect { state.onImeBottom(it) }
    }
    LaunchedEffect(state, autoFocus) {
        if (autoFocus) state.request("auto")
    }
    DisposableEffect(state) {
        onDispose { state.onDispose() }
    }
    return state
}

/**
 * One name/reply field for every HUD. The placeholder sits
 * UNDER the BasicTextField (centre tap hits the field ->
 * onFocusChanged -> flag flip + show retries); the container
 * click covers the padding/icon ring. Focused border is the
 * accent; unfocused visuals are each caller's existing ones.
 */
@Composable
internal fun HudNameField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    accent: Color,
    focus: HudTextFocusState,
    modifier: Modifier = Modifier,
    height: Dp = 44.dp,
    corner: Dp = 22.dp,
    backgroundAlpha: Float = 0.08f,
    unfocusedBorder: Color = Color.White.copy(alpha = 0.14f),
    borderWidth: Dp = 1.dp,
    horizontalPadding: Dp = 16.dp,
    textSize: Float = 14f,
    placeholderSize: Float = 14f,
    placeholderAlpha: Float = 0.45f,
    maxChars: Int = Int.MAX_VALUE,
    testTag: String = "hud_name",
    onDone: () -> Unit = { focus.dismiss("done") },
    leading: (@Composable () -> Unit)? = null
) {
    val borderColour by animateColorAsState(
        targetValue = if (focus.focused) {
            accent.copy(alpha = 0.70f)
        } else unfocusedBorder,
        animationSpec = tween(200, easing = FastOutSlowIn),
        label = "hudNameBorder"
    )
    Box(
        modifier.height(height)
            .clip(RoundedCornerShape(corner))
            .background(alertFill(backgroundAlpha))
            .border(
                borderWidth, borderColour,
                RoundedCornerShape(corner))
            .testTag(testTag)
            .noRippleClick(testTag) { focus.request("tap") }
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(10.dp))
            }
            Box(Modifier.weight(1f)) {
                if (value.text.isEmpty()) {
                    Text(
                        placeholder,
                        style = cardText(
                            placeholderSize, FontWeight.Medium,
                            Color.White.copy(
                                alpha = placeholderAlpha)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .testTag(testTag + "_placeholder")
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = {
                        onValueChange(
                            if (it.text.length <= maxChars) it
                            else it.copy(
                                text = it.text.take(maxChars)))
                    },
                    singleLine = true,
                    textStyle = cardText(
                        textSize, FontWeight.Medium,
                        Color.White.copy(alpha = 0.96f)),
                    cursorBrush = SolidColor(accent),
                    keyboardOptions = KeyboardOptions(
                        imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = { onDone() }),
                    modifier = Modifier.fillMaxWidth()
                        // Observe (never consume) field taps:
                        // a re-tap while already focused fires
                        // no onFocusChanged, so without this a
                        // failed first show could never retry
                        // from the placeholder centre.
                        .pointerInput(focus) {
                            awaitEachGesture {
                                awaitFirstDown(
                                    requireUnconsumed = false,
                                    pass = PointerEventPass.Initial)
                                focus.request("field-tap")
                            }
                        }
                        .testTag(testTag + "_field")
                        .focusRequester(focus.focusRequester)
                        .onFocusChanged {
                            focus.onFocusChanged(it)
                        }
                )
            }
        }
    }
}

/** Reactive pure-black flag for the surface being composed:
 *  the resolved alert colour when inside a card/pill (so a
 *  per-group Pure black works with the toggle off, and an
 *  explicit Default beats the toggle), else the toggle. */
@Composable
fun pureBlackIslandOn(): Boolean {
    val local = LocalAlertColours.current
    val v by remember {
        IslandState.state.map { it.pureBlackIsland }
            .distinctUntilChanged()
    }.collectAsState(
        initial = IslandState.state.value.pureBlackIsland
    )
    return local?.pureBlack ?: v
}

/** Neutral inner border colour, pure-black gated; accent
 *  tint under accent/Material You choices. */
@Composable
fun pureBlackInnerBorder(alpha: Float): Color {
    val local = LocalAlertColours.current
    if (local != null && !local.isDefault && !local.pureBlack) {
        return (local.accent ?: Color.White)
            .copy(alpha = alpha)
    }
    return Color(PureBlackLogic.innerBorderArgb(
        pureBlackIslandOn(), alpha))
}

@Composable
fun CardShell(
    card: CardData,
    condensed: Boolean,
    modifier: Modifier = Modifier,
    bg: Color = Tokens.CardBg,
    radiusDp: Int = DesignTokens.CardRadiusDp,
    outline: Boolean = false,
    maxWidthDp: Int = 0,
    content: @Composable () -> Unit
) {
    // Alert colours (v4.2.62): resolved bg wins over the
    // caller's bg; Default keeps the caller bg exactly.
    // Charging: this tints the shell only — band arc /
    // percent / watt inside are untouched.
    val fallback = rememberAlertColours(
        AlertColours.groupForCard(card)
    )
    val resolved = LocalAlertColours.current ?: fallback
    val pureBlack = resolved.pureBlack
    Box(
        modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            Modifier
                .then(
                    if (maxWidthDp > 0) {
                        Modifier.widthIn(max = maxWidthDp.dp)
                            .fillMaxWidth()
                    } else Modifier.fillMaxWidth()
                )
                .height(cardHeightDp(card, condensed).dp)
                .clip(RoundedCornerShape(radiusDp.dp))
                .background(resolved.bg ?: bg)
                .then(
                    if (outline && !pureBlack) {
                        Modifier.border(
                            1.dp, pureBlackInnerBorder(0.12f),
                            RoundedCornerShape(radiusDp.dp)
                        )
                    } else Modifier
                )
        ) { content() }
    }
}

/**
 * v4.2.54 pet worker: real work at the DATA anchor of each
 * card (seekbar, progress bar, nav arrow, stage track, slider,
 * score row…), never stuck in a corner. PetChoreo454 is the
 * allowlist — RED surfaces (OTP/payment/call/message/MyQR/
 * scanner camera+UPI/pin HUD/widget) return null by
 * construction. Touch-transparent, no semantics: tap-to-open,
 * seek, sliders and swipe-dismiss are untouched. Charging has
 * its own in-row ring worker. Preview cards show the work too
 * (test previews); real alerts are never touched by previews.
 */
@Composable
fun androidx.compose.foundation.layout.BoxScope.PetWorkerSlot(
    card: CardData, condensed: Boolean
) {
    if (!Prefs.petEnabled) return
    if (card.type == CardType.CHARGING) return // chevron-circle worker
    // Volume/brightness pet rides the fill edge inside the
    // card (local fraction, feet on track) — never the
    // BottomCenter head-in-slider overlay of v457.
    if (card.type == CardType.VOLUME ||
        card.type == CardType.BRIGHTNESS) return
    val choreo = PetChoreo454.forCard(card)
    val work = choreo.expandedWork ?: return
    val sizeDp = when {
        work == PetWork.GREET -> 30
        condensed -> 32
        card.type == CardType.SCREEN_RECORDING ||
            card.type == CardType.VOICE -> 30
        else -> 40
    }
    // Anchor -> safe box beside/on its data element. No
    // BottomEnd/TopEnd corner default anywhere.
    val align = when (choreo.anchor) {
        PetAnchor.SEEK_BAR, PetAnchor.SCORE_ROW,
        PetAnchor.ICON_PATH -> Alignment.BottomStart
        PetAnchor.PROGRESS_BAR, PetAnchor.STAGE_TRACK,
        PetAnchor.SLIDER, PetAnchor.WAVEFORM,
        PetAnchor.RESULT_STRIP -> Alignment.BottomCenter
        PetAnchor.NAV_ARROW -> Alignment.TopStart
        // Recording timer is top-left: pet never covers its
        // first digit (v455 video defect).
        PetAnchor.REC_DOT -> Alignment.BottomCenter
        PetAnchor.TIME_ROW, PetAnchor.DATE_ROW,
        PetAnchor.TIMER_RING, PetAnchor.BEAM ->
            Alignment.CenterEnd
        PetAnchor.TOP_RIM -> Alignment.TopCenter
        PetAnchor.RING, PetAnchor.PET_HOME, PetAnchor.NONE ->
            Alignment.Center
    }
    val progressFrac = when {
        card.progress >= 0f -> card.progress.coerceIn(0f, 1f)
        card.percent in 0..100 -> card.percent / 100f
        else -> -1f
    }
    BoxWithConstraints(Modifier.matchParentSize()) {
        // Bar/track anchors ride the real fill edge.
        val rideX = if (choreo.anchor ==
            PetAnchor.PROGRESS_BAR ||
            choreo.anchor == PetAnchor.STAGE_TRACK
        ) {
            val f = if (progressFrac >= 0f) progressFrac else 0.5f
            ((maxWidth.value - 72f) * f - (maxWidth.value - 72f) / 2f)
                .coerceIn(-maxWidth.value / 2f + 24f,
                    maxWidth.value / 2f - 24f)
        } else 0f
        PetCanvas(
            kind = PetKind.fromName(Prefs.petKind),
            mood = PetWorkLogic.moodFor(work, card.percent),
            modifier = Modifier.align(align)
                .offset(x = rideX.dp)
                .padding(
                    start = if (align == Alignment.BottomStart ||
                        align == Alignment.TopStart
                    ) 14.dp else 0.dp,
                    end = if (align == Alignment.CenterEnd)
                        64.dp else 0.dp,
                    top = if (align == Alignment.TopStart ||
                        align == Alignment.TopCenter
                    ) 4.dp else 0.dp,
                    bottom = if (align == Alignment.BottomStart ||
                        align == Alignment.BottomCenter
                    ) 4.dp else 0.dp)
                .size(sizeDp.dp),
            colour = PetColour.fromName(Prefs.petColour),
            expression = when (work) {
                PetWork.MUSIC_DANCE -> PetExpression.DANCE
                PetWork.STAMP_DOC, PetWork.SWEEP_DUSTBIN,
                PetWork.FLAG_CHEER, PetWork.BOX_CHECK ->
                    PetExpression.HAPPY_EYES
                PetWork.TRIP_SPILL, PetWork.SPIN_SIGN ->
                    PetExpression.DIZZY
                else -> PetExpression.NORMAL
            },
            work = work,
            progress = progressFrac,
            expanded = true
        )
    }
}

/**
 * Slider pet: feet on the track top, centre riding the fill
 * edge exactly (0% = left edge, never a false mid-track
 * thumb). Follows the finger 1:1 while dragging, glides on
 * external changes. No mini slider of its own.
 */
@Composable
private fun SliderPet(
    fraction: Float, trackWidthDp: Float,
    interacting: Boolean, topOffsetDp: Float
) {
    if (!Prefs.petEnabled) return
    val shown by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = if (interacting) tween(1)
        else spring(dampingRatio = 0.82f, stiffness = 420f),
        label = "sliderPet")
    val x = (shown * trackWidthDp - 17f)
        .coerceIn(-8f, (trackWidthDp - 26f).coerceAtLeast(-8f))
    PetCanvas(
        kind = PetKind.fromName(Prefs.petKind),
        mood = PetMood.HAPPY,
        modifier = Modifier.offset(x = x.dp, y = topOffsetDp.dp)
            .size(34.dp),
        colour = PetColour.fromName(Prefs.petColour),
        expression = PetExpression.NORMAL,
        work = PetWork.SLIDER_PUSH,
        progress = shown,
        expanded = true,
        interacting = interacting
    )
}

@Composable
fun IslandCard(card: CardData, condensed: Boolean, isTop: Boolean) {
    // v4.2.55 screen 1: thin-strip story preview replaces the
    // full card while the pet story plays.
    if (!condensed && isTop && Prefs.petEnabled &&
        IslandState.state.value.previewStripCardId == card.id
    ) {
        CardShell(
            card, condensed, bg = Color.Black,
            radiusDp = StoryGeometry457.RADIUS_DP.toInt()
        ) { StoryStripCard(card) }
        return
    }
    val resolvedColours = rememberAlertColours(
        AlertColours.groupForCard(card)
    )
    androidx.compose.runtime.CompositionLocalProvider(
        LocalAlertColours provides resolvedColours
    ) {
    Box {
    when (card.type) {
        CardType.MEDIA -> MediaCard(card, condensed)
        CardType.CHARGING -> ChargingCard(card, condensed)
        CardType.FLASHLIGHT -> FlashlightCard(card)
        CardType.CLOCK -> ClockCard(card, condensed)
        CardType.SCREEN_RECORDING -> ScreenRecordingCard(card, condensed)
        CardType.VOICE -> VoiceCard(card, condensed)
        CardType.NAVIGATION -> NavigationCard(card, condensed)
        CardType.PROGRESS -> ProgressCard(card, condensed)
        CardType.UNINSTALL -> UninstallCard(card, condensed)
        CardType.SPORTS -> SportsCard(card, condensed)
        CardType.VOLUME -> VolumeCard(card)
        CardType.BRIGHTNESS -> BrightnessCard(card)
        CardType.GRAVL -> if (RestTimerLogic.isRestCard(card)) {
            RestTimerCard(card, condensed)
        } else {
            NotificationCard(card, condensed)
        }
        CardType.WIDGET -> WidgetCard(card)
        CardType.OTP -> OtpCard(card, condensed)
        CardType.PAYMENT -> PaymentCard(card, condensed)
        CardType.LIVE_UPDATE -> LiveUpdateCard(card, condensed)
        CardType.TOOLBOX -> ToolboxCard(card, condensed)
        CardType.COUNTDOWN -> CountdownCard(card, condensed)
        CardType.SCANNER -> ScannerCard(card, condensed)
        CardType.IDLE -> IdleCard(card, condensed)
        CardType.MYQR -> MyQrIslandCard(card, condensed)
    }
    if (isTop) PetWorkerSlot(card, condensed)
    }
    }
}

/**
 * v4.2.49 idle home, expanded: pet card when the pet is on,
 * else plain time + battery. Snapshot (time/battery/charging)
 * rides the card from the overlay; pet kind/bond read Prefs
 * here so Feed/Pet/Play persist through [PetBondStore].
 */
@Composable
fun IdleCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    // v4.2.50: percent=-1 means unknown — hide %, neutral mood,
    // never fake 0% or 100%.
    var minuteTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(card.id) {
        while (true) {
            val now = System.currentTimeMillis()
            delay(60_000L - (now % 60_000L) + 50L)
            minuteTick++
        }
    }
    @Suppress("UNUSED_EXPRESSION") minuteTick
    val liveSnap = remember(card.id, minuteTick) {
        BatterySnapshot.read(context)
    }
    val batteryPct: Int? = card.percent.takeIf { it >= 0 }
        ?: liveSnap?.first
    val charging = card.extra["charging"] == "true" || card.isOn ||
        (liveSnap?.second ?: false)
    val timeText = card.extra["timeText"]
        ?.takeIf { it.isNotBlank() } ?: card.title
    val lastInteraction by PetBondStore.lastInteractionMs
        .collectAsState()
    @Suppress("UNUSED_EXPRESSION") lastInteraction
    CardShell(card, condensed) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    alertGradient(listOf(
                        Color(0xFF14101E), Color(0xFF05070D)
                    ))
                )
            )
        )
        // Network speed full pair on expanded idle
        // (v4.2.78; pill wings carry the compact form).
        val idleNetworkText by NetworkSpeedSource.pillText
            .collectAsState()
        if (idleNetworkText != null) {
            Box(
                Modifier.fillMaxSize()
                    .padding(bottom = 10.dp),
                contentAlignment = Alignment.BottomCenter
            ) {
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(
                        1.dp, pureBlackInnerBorder(0.16f),
                        CircleShape)
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    idleNetworkText!!,
                    style = cardText(
                        13f, FontWeight.Bold,
                        Color(0xFF64D2FF), tabular = true),
                    maxLines = 1, softWrap = false)
            }
            }
        }
        if (Prefs.petEnabled) {
            // Mood re-derived each minute tick + interaction.
            val mood = remember(minuteTick, lastInteraction, batteryPct, charging) {
                PetBondStore.mood(batteryPct, charging)
            }
            PetHomeCard(
                petKind = PetKind.fromName(Prefs.petKind),
                mood = mood,
                batteryPct = batteryPct,
                charging = charging
            )
        } else {
            Row(
                Modifier.fillMaxSize()
                    .padding(horizontal = 22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        timeText.ifBlank { "--:--" },
                        style = cardText(40f, FontWeight.Bold)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (charging) "Charging" else "Battery",
                        style = cardText(
                            14f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.65f)
                        )
                    )
                }
                if (batteryPct != null) {
                    Column(
                        horizontalAlignment = Alignment.End
                    ) {
                        Text(
                            IdleLogic.batteryText(batteryPct),
                            style = cardText(
                                28f, FontWeight.Bold,
                                Color(
                                    IdleLogic
                                        .bandColorArgb(batteryPct)
                                )
                            )
                        )
                        Spacer(Modifier.height(6.dp))
                        BatteryIcon(
                            batteryPct, charging,
                            Modifier.size(44.dp, 22.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * QR display (v4.2.62): island only shows the saved QR;
 * one QR button opens the app QR page (BAL-safe).
 */
@Composable
fun MyQrIslandCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    val qrs = remember(card.updatedAt, card.extra["qrId"]) {
        QrLibrary.load()
    }
    val initialId = qrs.firstOrNull {
        it.id == card.extra["qrId"]
    }?.id ?: qrs.firstOrNull {
        it.id == Prefs.qrSelectedId
    }?.id ?: qrs.firstOrNull()?.id
    CardShell(card, condensed) {
        QrIslandDisplay(
            qrs = qrs,
            initialId = initialId,
            onSelect = { Prefs.qrSelectedId = it.id },
            categories = QrLibrary.categories()
        ) {
            IslandState.removeCardNow(card.id)
            if (IslandState.state.value.cards.isEmpty()) {
                IslandState.setExpanded(false)
            }
            OverlayController.refreshVisibility()
            V449Cards.openQrPage(context)
        }
    }
}

// ---------------- Media ----------------
/**
 * Media card rebuilt v4.2.2 to FIX422-MEDIA-CARDS measured values:
 * 232dp full (taller than nav 219) / 152 condensed, background = smooth 3-band artwork
 * gradient (never the bitmap — placeholder disc became a giant
 * pixelated target), 66dp r16 art, title 16 / artist 13.5, seek
 * amp 2.6 wavelength 42, prev/next 42, play 54 white 92%, EQ-bars
 * glyph right (not queue), paused desaturation. Seek/transport
 * wiring unchanged.
 */
@Composable
fun MediaCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    // v4.2.76 redesign: body is MediaRedesignCard (vinyl /
    // art tint / history / custom slot). The seek state block
    // below is the existing one, untouched: scrubFraction /
    // pendingFraction / displayFraction feed the redesign's
    // fractionState + onScrubChange/onSeek exactly as they
    // fed MediaSeekSection.
    // v4.2.3 seek (FIX423-SEEK): scrub fraction hoisted so time
    // labels follow the finger; displayed fraction interpolates
    // between 1s session polls instead of stepping.
    var scrubFraction by remember { mutableStateOf<Float?>(null) }
    // Scrub dispose leak (v4.2.43): leaving composition mid-drag
    // must not pin the island at the scrub position forever.
    DisposableEffect(Unit) {
        onDispose { MediaSource.setScrubbing(null) }
    }
    // v4.2.41 atomic scrub->pending in UI: release sets pending
    // BEFORE scrub clears, so display never falls back to the
    // stale poll position (null-scrub gap snap-back).
    var pendingFraction by remember { mutableStateOf<Float?>(null) }
    var pendingSinceMs by remember { mutableLongStateOf(0L) }
    var pendingTitle by remember { mutableStateOf("") }
    val displayFraction = remember {
        Animatable(if (card.progress >= 0f) card.progress else 0f)
    }
    // Buffering freezes the timeline (publish() already
    // freezes positionMs); the card must not predict through
    // it. Speed scales prediction (YT Music 2x / tempo).
    val buffering = card.extra["buffering"] == "true"
    val speed = card.extra["speed"]?.toFloatOrNull() ?: 1f
    LaunchedEffect(
        card.positionMs, card.isPlaying, scrubFraction,
        pendingFraction, card.durationMs, card.title,
        card.extra["seekState"], card.extra["seekDead"],
        buffering, speed
    ) {
        val scrub = scrubFraction
        val base = if (card.progress >= 0f) card.progress else 0f
        val trackChanged = pendingFraction != null &&
            pendingTitle.isNotEmpty() && pendingTitle != card.title
        if (trackChanged) pendingFraction = null
        val pending = pendingFraction
        if (pending != null && scrub == null) {
            // Single display truth (v4.2.43): SeekEngine decides.
            // Never confirm pending by comparing card.positionMs
            // (the optimistic guess) to the target — that was the
            // deterministic false-display lie. Failure, approx,
            // dead and hold-expiry revert to the real position.
            val age = System.currentTimeMillis() - pendingSinceMs
            when (card.extra["seekState"]) {
                "confirmed" -> pendingFraction = null
                "approx", "failed", "dead", "reverting" -> {
                    pendingFraction = null
                    displayFraction.snapTo(base)
                }
                else -> if (age > SeekScrubLogic.PENDING_MAX_MS) {
                    pendingFraction = null
                    displayFraction.snapTo(base)
                }
            }
        }
        when {
            scrub != null -> displayFraction.snapTo(scrub)
            pendingFraction != null -> {
                // Hold monotonic at/after release point; poll
                // behind pending never animates the thumb back.
                val hold = SeekScrubLogic.monotonicFraction(
                    displayFraction.value, base, pendingFraction,
                    trackChanged = false) ?: pendingFraction!!
                if (card.isPlaying && !buffering) {
                    displayFraction.animateTo(
                        maxOf(hold, SeekScrubLogic.predictionFraction(
                            hold, card.durationMs, playing = true,
                            scrubbingOrPending = false,
                            speed = speed, horizonMs = 1200L)),
                        tween(1200, easing =
                            androidx.compose.animation.core.LinearEasing)
                    )
                } else displayFraction.snapTo(hold)
            }
            card.isPlaying && !buffering -> {
                val mono = SeekScrubLogic.monotonicFraction(
                    displayFraction.value, base, null,
                    trackChanged = trackChanged)
                when {
                    mono == null -> {
                        // Real position >2% behind display with no
                        // pending seek: honest revert to real,
                        // never predict a false timeline forward.
                        displayFraction.snapTo(base)
                        displayFraction.animateTo(
                            SeekScrubLogic.predictionFraction(
                                base,
                                card.durationMs, playing = true,
                                scrubbingOrPending = false,
                                speed = speed, horizonMs = 1200L),
                            tween(1200, easing =
                                androidx.compose.animation.core
                                    .LinearEasing))
                    }
                    kotlin.math.abs(displayFraction.value - mono) >
                        0.02f -> displayFraction.snapTo(mono)
                }
                if (mono != null) {
                    displayFraction.animateTo(
                        maxOf(displayFraction.value,
                            SeekScrubLogic.predictionFraction(
                                mono, card.durationMs, playing = true,
                                scrubbingOrPending = false,
                                speed = speed, horizonMs = 1200L)),
                        tween(1200, easing =
                            androidx.compose.animation.core.LinearEasing)
                    )
                }
            }
            else -> displayFraction.snapTo(base)
        }
    }
    fun openMedia() { // "music_card_open" whole-card tap
        if (card.isPreview) IslandState.setExpanded(false)
        else MediaSource.openApp(context, card.packageName)
    }
    // Battery Saver: decorative vinyl spin off while active
    // (blur/motion gate); transport/seek untouched.
    val saverPolicy by BatterySaverSource.policyFlow
        .collectAsState()
    val saverActive = saverPolicy?.active
        ?: BatterySaverSource.policy(context).active
    // Real custom action only: MediaSource publishes the
    // session's like/save (custom action or rating) in extra;
    // absent = null slot, nothing rendered, no fake Save.
    val customAction = when (card.extra["customKind"]) {
        MediaCustomActionKind.LIKE.name -> MediaCustomAction(
            MediaCustomActionKind.LIKE,
            active = card.extra["customActive"] == "true")
        MediaCustomActionKind.SAVE.name -> MediaCustomAction(
            MediaCustomActionKind.SAVE,
            active = card.extra["customActive"] == "true")
        else -> null
    }
    MediaRedesignCard(
        card = card,
        condensed = condensed,
        onPrevious = {
            if (!card.isPreview) MediaSource.previous(context)
        },
        onPlayPause = {
            if (!card.isPreview) MediaSource.playPause(context)
        },
        onNext = {
            if (!card.isPreview) MediaSource.next(context)
        },
        onOpen = { openMedia() },
        history = if (card.isPreview) emptyList()
            else MediaSource.history(),
        customAction = if (card.isPreview) null
            else customAction,
        onCustomAction = if (card.isPreview ||
            customAction == null) null else ({
            MediaSource.performCustomAction(context)
        }),
        onHistoryTrack = { track ->
            // No queue API: open that track's app honestly
            // instead of pretending to play it here.
            if (!card.isPreview) {
                MediaSource.openApp(context, track.packageName)
            }
        },
        // Animatable is not a State: expose its value as one
        // (read in the redesign's seek leaf, not here).
        fractionState = remember {
            androidx.compose.runtime.derivedStateOf {
                displayFraction.value
            }
        },
        onScrubChange = {
            scrubFraction = it
            MediaSource.setScrubbing(it)
        },
        // No seek without a duration (live/unknown) or on a
        // proven-dead session: onSeek null, tap opens the app.
        onSeek = if (card.extra["seekDead"] == "true" ||
            card.durationMs <= 0L || card.isPreview
        ) {
            null
        } else ({ f ->
            // Pending first, scrub clears after (atomic).
            pendingFraction = f
            pendingSinceMs = System.currentTimeMillis()
            pendingTitle = card.title
            MediaSource.seekFraction(f, card.packageName)
        }),
        vinylEnabled = if (saverActive) false else null
    )
}

/**
 * Album-tint background leaf (Xiaomi-style tint, Apple-deep
 * glow): crossfade frames recompose only these two boxes.
 */
@Composable
private fun MediaTintBackground(
    rawBandColours: List<Color>,
    isYouTube: Boolean,
    accentRed: Color
) {
    // Alert colours: a chosen bg replaces the art tint
    // (artwork itself is never recoloured); pure black
    // keeps the shell black exactly as before.
    val resolvedColours = LocalAlertColours.current
    if (resolvedColours?.pureBlack == true) return
    if (resolvedColours != null && !resolvedColours.isDefault) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    alertGradient(
                        listOf(Tokens.MediaLayer1, Tokens.MediaLayer2)
                    )
                )
            )
        )
        return
    }
    val band0 by animateColorAsState(
        rawBandColours.getOrElse(0) { Tokens.MediaLayer1 },
        tween(
            DesignTokens.AlbumTintCrossfadeMs,
            easing = FastOutSlowIn
        ), label = "band0"
    )
    val band1 by animateColorAsState(
        rawBandColours.getOrElse(1) { Tokens.MediaLayer2 },
        tween(
            DesignTokens.AlbumTintCrossfadeMs,
            easing = FastOutSlowIn
        ), label = "band1"
    )
    val band2 by animateColorAsState(
        rawBandColours.getOrElse(2) { Tokens.MediaLayer2 },
        tween(
            DesignTokens.AlbumTintCrossfadeMs,
            easing = FastOutSlowIn
        ), label = "band2"
    )
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(band0, band1, band2))
        )
    )
    if (isYouTube) {
        // Soft red glow top-left, tasteful accent.
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    listOf(
                        accentRed.copy(alpha = 0.16f),
                        Color.Transparent
                    )
                )
            )
        )
    }
}

/** Artwork + title leaf: crossfade/desaturation frames stay here. */
@Composable
private fun MediaArtworkRow(
    card: CardData,
    condensed: Boolean,
    isYouTube: Boolean,
    accentRed: Color,
    onOpen: () -> Unit
) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.noRippleClick("music_open") {
                    onOpen()
                }
            ) {
                // Paused desaturation tweens 300ms (§7); leaf
                // only, never the whole card.
                val saturation by animateFloatAsState(
                    targetValue = if (card.isPlaying) 1f else 0.38f,
                    animationSpec = tween(300, easing = FastOutSlowIn),
                    label = "artSaturation"
                )
                // Content delay + blur (spec): shell/tint land
                // first, artwork+title follow after 90ms with
                // a 6dp blur clearing as alpha lands.
                val artAlpha = remember { Animatable(1f) }
                var previousTitle by remember { mutableStateOf(card.title) }
                LaunchedEffect(card.title) {
                    if (previousTitle != card.title) {
                        previousTitle = card.title
                        artAlpha.snapTo(0.25f)
                        delay(DesignTokens.ContentDelayMs.toLong())
                        artAlpha.animateTo(
                            1f, tween(
                                DesignTokens.ArtCrossfadeMs,
                                easing = FastOutSlowIn
                            )
                        )
                    }
                }
                // Wide art (>1.3 aspect) gets the wide box
                // from any app; square art stays square.
                val artW = ArtworkBoxLogic.widthDp(
                    card.packageName, condensed,
                    card.artBitmap?.width ?: 0,
                    card.artBitmap?.height ?: 0
                ).dp
                val artH = ArtworkBoxLogic.heightDp(
                    card.packageName, condensed,
                    card.artBitmap?.width ?: 0,
                    card.artBitmap?.height ?: 0
                ).dp
                if (card.artBitmap != null) {
                    Image(
                        bitmap = card.artBitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        colorFilter = remember(saturation) {
                            androidx.compose.ui.graphics.ColorFilter
                                .colorMatrix(
                                    androidx.compose.ui.graphics
                                        .ColorMatrix().apply {
                                            setToSaturation(saturation)
                                        }
                                )
                        },
                        modifier = Modifier
                            .width(artW).height(artH)
                            .graphicsLayer {
                                alpha = artAlpha.value
                                val sc = 0.96f + 0.04f * artAlpha.value
                                scaleX = sc; scaleY = sc
                                if (Build.VERSION.SDK_INT >= 31) {
                                    val blurPx = (1f - artAlpha.value) *
                                        DesignTokens.ContentBlurDp *
                                        density
                                    renderEffect = if (blurPx > 0.1f) {
                                        android.graphics.RenderEffect
                                            .createBlurEffect(
                                                blurPx, blurPx,
                                                android.graphics.Shader
                                                    .TileMode.CLAMP
                                            ).asComposeRenderEffect()
                                    } else null
                                }
                            }
                            .clip(
                                RoundedCornerShape(
                                    if (isYouTube) 12.dp
                                    else if (condensed) 13.dp else 16.dp
                                )
                            )
                            .border(
                                1.dp,
                                pureBlackInnerBorder(0.14f),
                                RoundedCornerShape(
                                    if (isYouTube) 12.dp
                                    else if (condensed) 13.dp else 16.dp
                                )
                            )
                    )
                } else {
                    Box(
                        Modifier.width(artW).height(artH)
                            .clip(
                                RoundedCornerShape(
                                    if (isYouTube) 12.dp
                                    else if (condensed) 13.dp else 16.dp
                                )
                            )
                            .background(
                                if (isYouTube) {
                                    Brush.verticalGradient(
                                        listOf(
                                            Color(0xFF3A0D0D),
                                            Color(0xFF180505)
                                        )
                                    )
                                } else {
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.White.copy(alpha = 0.14f),
                                            Color.White.copy(alpha = 0.14f)
                                        )
                                    )
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isYouTube) {
                            // Play badge, never a music note.
                            Box(
                                Modifier.size(34.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(accentRed),
                                contentAlignment = Alignment.Center
                            ) {
                                GlyphIcon(
                                    Glyph.PLAY, Color.White, 18.dp
                                )
                            }
                        } else {
                            GlyphIcon(Glyph.MUSIC, Color.White, 28.dp)
                        }
                    }
                }
                Spacer(Modifier.width(15.dp))
                Column(
                    Modifier.weight(1f).graphicsLayer {
                        alpha = artAlpha.value
                        translationY = (1f - artAlpha.value) * 8f
                        if (Build.VERSION.SDK_INT >= 31) {
                            val blurPx = (1f - artAlpha.value) *
                                DesignTokens.ContentBlurDp * density
                            renderEffect = if (blurPx > 0.1f) {
                                android.graphics.RenderEffect
                                    .createBlurEffect(
                                        blurPx, blurPx,
                                        android.graphics.Shader
                                            .TileMode.CLAMP
                                    ).asComposeRenderEffect()
                            } else null
                        }
                    }
                ) {
                    Text(
                        card.title,
                        style = cardText(
                            if (condensed) 15f else 17f, FontWeight.SemiBold
                        ).copy(
                            letterSpacing = (-0.1).sp,
                            lineHeight = if (isYouTube) 20.sp
                            else 21.sp
                        ),
                        maxLines = MediaCardLogic.titleMaxLines(
                            card.packageName
                        ),
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        card.subtitle,
                        style = cardText(
                            if (condensed) 12.5f else 13.5f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.60f)
                        ),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
}

/**
 * Seek slider + time labels leaf: the only place the
 * per-frame display fraction is read in composition, so
 * playback frames recompose this section, not the card.
 * Seek logic itself is untouched (callbacks from MediaCard).
 */
@Composable
private fun MediaSeekSection(
    card: CardData,
    condensed: Boolean,
    isYouTube: Boolean,
    accentRed: Color,
    displayFraction: Animatable<Float, *>,
    onScrubChange: (Float?) -> Unit,
    onSeek: ((Float) -> Unit)?
) {
            // Measured v4.2.3 (FIX423-SEEK §1): amp 4.0, wavelength
            // 38, played #D9EAF7, unplayed 1.8dp/22%, thumb 9.5dp
            // pure white with 9dp gap, 28dp box, wave alive while
            // scrubbing, single seek on release.
            WavySlider(
                fraction = displayFraction.value,
                // Wave alive only while the timeline actually
                // advances; buffering is a frozen bar.
                active = card.isPlaying &&
                    card.extra["buffering"] != "true",
                color = if (isYouTube) accentRed
                else Color.White,
                trackColor = Color.White.copy(
                    alpha = if (isYouTube) 0.28f else 0.22f
                ),
                amplitudeDp = 4.0f,
                wavelengthDp = 38f,
                touchHeightDp = 28f,
                trackStrokeDp = 1.8f,
                thumbColor = if (isYouTube) accentRed else Color.White,
                thumbRadiusDp = 4.75f,
                thumbGapDp = 9f,
                insetThumb = true,
                seekOnRelease = true,
                absoluteSeek = true,
                sliderId = card.id,
                onScrubChange = onScrubChange,
                onSeek = onSeek
            )
            if (!condensed) {
                // Label follows the thumb fraction, never the
                // raw poll (BitChord jumps; label jumped too).
                val shownPositionMs = if (card.durationMs > 0) {
                    (displayFraction.value * card.durationMs)
                        .toLong().coerceIn(0L, card.durationMs)
                } else card.positionMs
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        formatMs(shownPositionMs),
                        style = cardText(
                            11.5f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.55f), tabular = true
                        )
                    )
                    Text(
                        // Unknown duration (live): honest
                        // placeholder, never "-0:00".
                        if (card.durationMs > 0) {
                            "-" + formatMs(
                                (card.durationMs - shownPositionMs)
                                    .coerceAtLeast(0)
                            )
                        } else "--:--",
                        style = cardText(
                            11.5f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.55f), tabular = true
                        )
                    )
                }
            }
}

// ---------------- Charging: Aurora Comet cinema ----------------
/**
 * Aurora Comet + honest battery details (original pill/card
 * style restored v4.2.54): bolt draws, comet arc sweeps to
 * the real percent, huge thin percent, smoothed "~" ETA, and
 * ONE detail row on the expanded card:
 * "~5.8 W · 4.1 V · 1.4 A · 34°  into battery". Watts show
 * instantly on the first sample (provisional divisor,
 * plausibility-gated, smoothed; calibration verifies in the
 * background) — never the charger rating, never a measuring
 * wait. Condensed card: ring + % + ETA + ~W only.
 * Pet cranks the ring (unplugs + stretches at 100%).
 */
@Composable
fun ChargingCard(card: CardData, condensed: Boolean) {
    // EXACT old card (v4.2.35-50, Telegram-famous): 112dp
    // split layout over liquid. Left Charging / bold italic
    // % / remain; divider; glyph stat rows V / ~W / temp;
    // chevron circle right. Pet ON hosts in that same 40dp
    // circle (34dp crank) — zero geometry change, tap still
    // opens power usage. Instant ~W path untouched.
    val context = LocalContext.current
    val pct = card.percent.coerceIn(0, 100)
    val animatedPercent by animateIntAsState(
        targetValue = pct,
        animationSpec = tween(
            700,
            easing = FastOutSlowIn),
        label = "chargePercent"
    )
    val tempC = card.extra["tempC"]?.toFloatOrNull()
    val usingMore = card.extra["usingMore"] == "true"
    val voltage = card.extra["voltageText"]?.ifBlank { null }
        ?: card.extra["voltage"]?.ifBlank { null } ?: ""
    val watts = if (usingMore) "" else
        card.extra["wattsText"]?.ifBlank { null }
            ?: card.extra["watts"]?.ifBlank { null } ?: ""
    val temp = when {
        tempC != null ->
            String.format(java.util.Locale.US, "%.1f°C", tempC)
        else -> card.extra["temp"]?.ifBlank { null } ?: ""
    }
    CardShell(card, condensed) {
        LiquidBackground(levelFraction = pct / 100f)
        if (condensed) {
            // Exact old condensed: bolt + Charging/stats + %.
            // No pet here (strip + expanded host cover it).
            Row(
                Modifier.fillMaxSize().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlyphIcon(Glyph.BOLT, Color.White, 22.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Charging",
                        style = cardText(16f, FontWeight.Bold))
                    // Genuinely unavailable rows hide; never
                    // the --V/--W placeholder card again.
                    val stats = listOf(watts, voltage)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                        .ifBlank {
                            card.extra["eta"]?.ifBlank { null }
                                ?: "Charging"
                        }
                    Text(
                        stats,
                        style = cardText(
                            13f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.85f),
                            tabular = true),
                        maxLines = 1, softWrap = false
                    )
                }
                Text(
                    "$animatedPercent%",
                    style = cardText(15f, FontWeight.Bold, tabular = true)
                        .copy(
                            fontStyle = androidx.compose.ui.text
                                .font.FontStyle.Italic),
                    maxLines = 1, softWrap = false
                )
            }
        } else {
            Row(
                Modifier.fillMaxSize().padding(
                    start = 18.dp, end = 16.dp,
                    top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1.15f)) {
                    Text("Charging",
                        style = cardText(16f, FontWeight.Bold))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            "$animatedPercent",
                            style = cardText(
                                34f, FontWeight.Bold, tabular = true)
                                .copy(
                                    lineHeight = 36.sp,
                                    fontStyle = androidx.compose.ui
                                        .text.font.FontStyle.Italic)
                        )
                        Text(
                            "%",
                            style = cardText(24f, FontWeight.Bold)
                                .copy(
                                    fontStyle = androidx.compose.ui
                                        .text.font.FontStyle.Italic),
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                    val remain = when {
                        pct >= 100 -> "Fully charged"
                        usingMore -> "Using more than charging"
                        tempC != null && tempC >= 45f ->
                            "Warm — charging slows"
                        else -> card.extra["eta"]?.ifBlank { null }
                            ?: card.extra["remain"]?.ifBlank { null }
                            ?: ""
                    }
                    // Token Row: spacing cannot collapse like
                    // the font space glyph ("18 muntil full").
                    Row(
                        horizontalArrangement =
                            Arrangement.spacedBy(4.dp)
                    ) {
                        ChargingRemainLogic.tokens(remain)
                            .forEach { token ->
                                Text(
                                    token,
                                    style = cardText(
                                        13.5f, FontWeight.Medium,
                                        if (usingMore)
                                            Color(0xFFFFC107)
                                        else Color.White.copy(
                                            alpha = 0.88f)),
                                    maxLines = 1, softWrap = false
                                )
                            }
                    }
                }
                Box(
                    Modifier.width(1.dp).height(72.dp)
                        .background(alertFill(0.20f))
                )
                Spacer(Modifier.width(16.dp))
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    if (voltage.isNotBlank())
                        StatRow(Glyph.BOLT, voltage)
                    if (watts.isNotBlank()) {
                        // Battery-side watts, labelled under
                        // the number (v4.2.60) — never read as
                        // the charger rating, never clipped
                        // behind the pet circle.
                        Column {
                            Row(
                                verticalAlignment =
                                    Alignment.CenterVertically
                            ) {
                                GlyphIcon(
                                    Glyph.WATTS, Color.White,
                                    18.dp)
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    watts,
                                    style = cardText(
                                        14.5f, FontWeight.SemiBold,
                                        tabular = true),
                                    maxLines = 1, softWrap = false
                                )
                            }
                            Text(
                                "into battery",
                                style = cardText(
                                    9.5f, FontWeight.Medium,
                                    Color.White.copy(
                                        alpha = 0.65f)),
                                maxLines = 1, softWrap = false,
                                modifier = Modifier.padding(
                                    start = 25.dp)
                            )
                        }
                    }
                    if (temp.isNotBlank())
                        StatRow(Glyph.THERMOMETER, temp)
                }
                val powerIntent =
                    Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val resolves = powerIntent.resolveActivity(
                    context.packageManager) != null
                if (Prefs.petEnabled) {
                    // Chevron circle hosts the pet: same 40dp
                    // slot, same tap, stats never move.
                    Box(
                        Modifier.size(40.dp)
                            .background(
                                Color.White.copy(alpha = 0.14f),
                                CircleShape)
                            .then(
                                if (resolves) Modifier.clickable(
                                    interactionSource = remember {
                                        MutableInteractionSource()
                                    },
                                    indication = null
                                ) {
                                    if (!BalLaunch.startActivity(
                                            context, powerIntent)) {
                                        DiagLog.log(
                                            DiagLog.STATE,
                                            "button charging_power FAILED")
                                    }
                                } else Modifier),
                        contentAlignment = Alignment.Center
                    ) {
                        PetCanvas(
                            kind = PetKind.fromName(Prefs.petKind),
                            mood = if (pct >= 100) PetMood.FULL
                            else PetMood.CHARGING,
                            modifier = Modifier.size(34.dp),
                            colour = PetColour.fromName(
                                Prefs.petColour),
                            expression = if (pct >= 100)
                                PetExpression.HEART
                            else PetExpression.NORMAL,
                            work = if (pct >= 100)
                                PetWork.UNPLUG_STRETCH
                            else PetWork.CHARGE_CRANK,
                            progress = pct / 100f,
                            expanded = true
                        )
                    }
                } else if (resolves) {
                    CircleButton(
                        Glyph.CHEVRON_RIGHT, size = 40.dp,
                        bg = Color.White.copy(alpha = 0.14f),
                        glyphSize = 18.dp,
                        id = "charging_power"
                    ) {
                        if (!BalLaunch.startActivity(
                                context, powerIntent)) {
                            DiagLog.log(
                                DiagLog.STATE,
                                "button charging_power FAILED")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatRow(
    glyph: Glyph, value: String, placeholder: String = "--"
) {
    // Always three rows (old card shows "-- W" when unknown).
    Row(verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(glyph, Color.White, 18.dp)
        Spacer(Modifier.width(7.dp))
        Text(
            value.ifBlank { placeholder },
            style = cardText(14.5f, FontWeight.SemiBold,
                tabular = true),
            maxLines = 1, softWrap = false
        )
    }
}

// ---------------- Flashlight ----------------
/**
 * Beam-as-slider torch card (spec 2026-12-21, original code).
 * Monochrome warm-white beam on black glass, max 374x104dp
 * r32: Flashlight 13sp + continuous % 17sp header, glyph
 * left with the beam connected at its head (hotspot), four
 * soft volumetric layers dying into an arc thumb whose
 * endpoints share the beam end face (zero gap), dotted max
 * arc at track end, no track/ticks/buttons.
 *
 * Fraction is hard-clamped 0.25-1.0 everywhere: beam/thumb
 * never vanish, % never exceeds 100 and follows the beam
 * exactly (label never leads). Hardware level changes only
 * on nearest-segment crossings with 2% hysteresis, light
 * tick per crossing. Drag is synchronous 1:1 (single spring
 * owner); tap-in-beam and release spring to the quartile.
 * Tap glyph = off + collapse. Binary-only honesty mode
 * (extra binaryOnly, advertisedMax=1 + proven-absent
 * verdict): arc parked at 100%, no %, no drag, 96dp.
 * Preview = local fake state, never drives the LED.
 */
@Composable
fun FlashlightCard(card: CardData) {
    val context = LocalContext.current
    val preview = card.isPreview
    val binaryOnly = card.extra["binaryOnly"] == "true"
    var previewOn by remember(card.id) { mutableStateOf(card.isOn) }
    var previewLevel by remember(card.id) {
        mutableIntStateOf(TorchLogic.levelForPercent(card.percent))
    }
    val on = if (preview) previewOn else card.isOn
    val level = if (preview) previewLevel
        else TorchLogic.levelForPercent(card.percent)
    val onState = rememberUpdatedState(on)
    val scope = rememberCoroutineScope()
    // Display fraction: synchronous state, single spring owner.
    var fraction by remember(card.id) {
        androidx.compose.runtime.mutableFloatStateOf(0.25f)
    }
    var hardwareLevel by remember(card.id) { mutableIntStateOf(level) }
    var dragging by remember(card.id) { mutableStateOf(false) }
    var glyphPressed by remember(card.id) { mutableStateOf(false) }
    val ignite = remember(card.id) { Animatable(0f) }
    var springJob by remember(card.id) { mutableStateOf<Job?>(null) }
    var started by remember(card.id) { mutableStateOf(false) }

    fun applyHardware(f: Float, tick: Boolean) {
        val seg = TorchLogic.levelWithHysteresis(f, hardwareLevel)
        if (seg != hardwareLevel) {
            hardwareLevel = seg
            if (tick) Actions.lightTick(
                context, strong = seg == 1 || seg == TorchLogic.LEVELS
            )
            if (preview) {
                previewLevel = seg
                previewOn = true
            } else {
                if (!TorchController.isOn) {
                    TorchController.setTorch(context, true)
                }
                TorchController.setLevel(context, seg)
            }
        }
    }
    fun springTo(target: Float, tick: Boolean = false) {
        springJob?.cancel()
        val from = fraction
        springJob = scope.launch {
            androidx.compose.animation.core.animate(
                initialValue = from,
                targetValue = TorchLogic.clampFraction(target),
                animationSpec = spring(
                    dampingRatio = 0.82f, stiffness = 420f
                )
            ) { value, _ ->
                fraction = TorchLogic.clampFraction(value)
                if (tick) applyHardware(fraction, tick = true)
            }
        }
    }
    // Expand ignite: beam fades/scales in, arc sweeps from
    // the 25% floor to the stored level.
    LaunchedEffect(card.id) {
        started = true
        launch {
            ignite.animateTo(
                1f,
                tween(260, easing = androidx.compose.animation.core
                    .FastOutSlowInEasing)
            )
        }
        hardwareLevel = level
        springTo(
            if (binaryOnly) 1f else TorchLogic.fractionForLevel(level)
        )
    }
    // External level change (pill/toolbox/panel): follow.
    LaunchedEffect(level, binaryOnly) {
        if (started && !dragging) {
            hardwareLevel = level
            springTo(
                if (binaryOnly) 1f
                else TorchLogic.fractionForLevel(level)
            )
        }
    }
    DisposableEffect(card.id) {
        onDispose { SliderBoundsRegistry.unregister(card.id) }
    }
    CardShell(
        card, condensed = false, bg = Color.Black,
        radiusDp = 32, outline = true, maxWidthDp = 374
    ) {
      Box(Modifier.fillMaxSize()) {
        // Ambient spill + glyph glow live on the card, not
        // the beam box: alpha dies inside the card clip,
        // never a hard rectangular edge.
        Canvas(Modifier.fillMaxSize()) {
            val geo = TorchLogic.beamGeometry(
                fraction, size.width / density - 36f
            )
            val f = geo.fraction
            val dim = (if (on) 1f else 0.22f) * ignite.value
            val padTop = if (binaryOnly) 8.dp else 12.dp
            val cy = padTop.toPx() + 22.dp.toPx() +
                TorchLogic.BEAM_BOX_HEIGHT_DP.dp.toPx() / 2f
            val x0 = 18.dp.toPx() + TorchLogic.BEAM_X0_DP.dp.toPx()
            val endX = 18.dp.toPx() + geo.endXDp.dp.toPx()
            val ambient = androidx.compose.ui.graphics.lerp(
                Color(0xFFB8CCE8), Color(0xFFFFF1C9), f
            )
            val ambR = size.width * 0.65f
            drawCircle(
                brush = Brush.radialGradient(
                    0f to ambient.copy(
                        alpha = (0.06f + 0.08f * f) * dim
                    ),
                    0.7f to Color.Transparent,
                    center = Offset((x0 + endX) / 2f, cy),
                    radius = ambR
                ),
                radius = ambR,
                center = Offset((x0 + endX) / 2f, cy)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        Color(0xFFFFFAEE).copy(
                            alpha = (0.25f + 0.35f * f) * dim
                        ),
                        Color.Transparent
                    ),
                    center = Offset(39.dp.toPx(), cy),
                    radius = 28.dp.toPx()
                ),
                radius = 28.dp.toPx(),
                center = Offset(39.dp.toPx(), cy)
            )
        }
        Column(
            Modifier.fillMaxSize().padding(
                horizontal = 18.dp,
                vertical = if (binaryOnly) 8.dp else 12.dp
            )
        ) {
            Row(
                Modifier.height(22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Flashlight",
                    style = cardText(
                        13f, FontWeight.Normal,
                        Color.White.copy(alpha = 0.70f)
                    ),
                    maxLines = 1, softWrap = false,
                    modifier = Modifier.weight(1f)
                )
                if (!binaryOnly || !on) {
                    ValuePop(
                        if (on) hardwareLevel.toString() else "off"
                    ) {
                        Text(
                            if (on) {
                                // Segment percent only
                                // (25/50/75/100) — the beam
                                // drags continuously, the
                                // number never fakes it.
                                "${TorchLogic
                                    .percentForLevel(hardwareLevel)}%"
                            } else "Off",
                            style = cardText(
                                17f, FontWeight.SemiBold,
                                Color.White.copy(
                                    alpha = if (on) 1f else 0.5f
                                ),
                                tabular = true
                            ),
                            maxLines = 1, softWrap = false
                        )
                    }
                }
            }
            Box(
                Modifier.fillMaxWidth()
                    .height(TorchLogic.BEAM_BOX_HEIGHT_DP.dp)
                    .clipToBounds()
                    .onGloballyPositioned { coords ->
                        val pos = coords.positionInWindow()
                        SliderBoundsRegistry.register(
                            card.id,
                            androidx.compose.ui.geometry.Rect(
                                pos.x, pos.y,
                                pos.x + coords.size.width,
                                pos.y + coords.size.height
                            )
                        )
                    }
                    .semantics {
                        contentDescription = "Flashlight brightness"
                    }
                    .pointerInput(card.id, preview, binaryOnly) {
                        val glyphZonePx = TorchLogic.BEAM_X0_DP.dp.toPx()
                        fun fractionAt(x: Float): Float =
                            TorchLogic.fractionForBeamX(
                                x / density, size.width / density
                            )
                        awaitPointerEventScope {
                            while (true) {
                                val down = awaitFirstDown(
                                    requireUnconsumed = false
                                )
                                if (down.position.x < glyphZonePx) {
                                    glyphPressed = true
                                    var tapped = false
                                    while (true) {
                                        val e = awaitPointerEvent()
                                        val c = e.changes.firstOrNull {
                                            it.id == down.id
                                        } ?: break
                                        c.consume()
                                        if (c.changedUpOrCanceled()) {
                                            tapped = c.position.x <
                                                glyphZonePx + 12.dp.toPx()
                                            break
                                        }
                                    }
                                    glyphPressed = false
                                    if (tapped) {
                                        Actions.lightTick(context)
                                        if (preview) {
                                            previewOn = !previewOn
                                        } else {
                                            val wasOn =
                                                TorchController.isOn
                                            TorchController
                                                .toggle(context)
                                            if (wasOn) IslandState
                                                .setExpanded(false)
                                        }
                                    }
                                    continue
                                }
                                if (binaryOnly) {
                                    // Honest binary: no fake scrub.
                                    while (true) {
                                        val e = awaitPointerEvent()
                                        val c = e.changes.firstOrNull {
                                            it.id == down.id
                                        } ?: break
                                        c.consume()
                                        if (c.changedUpOrCanceled()) break
                                    }
                                    continue
                                }
                                // Beam: 1:1 drag, tap = spring jump.
                                springJob?.cancel()
                                dragging = true
                                if (!preview) TorchController
                                    .onSliderDragStart()
                                val downX = down.position.x
                                var moved = false
                                var endStopTicked = false
                                fun applyDrag(x: Float) {
                                    val f = fractionAt(x)
                                    fraction = f
                                    if ((f <= 0.25f || f >= 1f) &&
                                        !endStopTicked
                                    ) {
                                        endStopTicked = true
                                        Actions.lightTick(
                                            context, strong = true
                                        )
                                    }
                                    if (f > 0.25f && f < 1f) {
                                        endStopTicked = false
                                    }
                                    applyHardware(f, tick = true)
                                }
                                down.consume()
                                var released = false
                                while (!released) {
                                    val e = awaitPointerEvent()
                                    val c = e.changes.firstOrNull {
                                        it.id == down.id
                                    } ?: break
                                    c.consume()
                                    if (c.changedUpOrCanceled()) {
                                        released = true
                                    } else {
                                        if (kotlin.math.abs(
                                                c.position.x - downX
                                            ) > 8.dp.toPx()
                                        ) moved = true
                                        if (moved) applyDrag(c.position.x)
                                    }
                                }
                                dragging = false
                                if (!preview) TorchController
                                    .onSliderDragEnd(
                                        context,
                                        TorchLogic.fractionForLevel(
                                            hardwareLevel
                                        )
                                    )
                                if (moved) {
                                    // Release: % counts to quartile.
                                    springTo(
                                        TorchLogic.fractionForLevel(
                                            hardwareLevel
                                        )
                                    )
                                } else {
                                    // Tap-in-beam: spring jump,
                                    // hardware follows crossings.
                                    springTo(
                                        fractionAt(downX), tick = true
                                    )
                                }
                            }
                        }
                    }
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val widthDp = size.width / density
                    val geo = TorchLogic.beamGeometry(fraction, widthDp)
                    val f = geo.fraction
                    val ig = ignite.value
                    val cy = size.height / 2f
                    val x0 = TorchLogic.BEAM_X0_DP.dp.toPx()
                    val endX = geo.endXDp.dp.toPx()
                    val halfH = geo.halfHeightDp.dp.toPx() *
                        (0.4f + 0.6f * ig)
                    val originHalf =
                        TorchLogic.BEAM_ORIGIN_HALF_DP.dp.toPx()
                    val dim = (if (onState.value) 1f else 0.22f) * ig
                    val warm = Color(0xFFFFFAEE)
                    val ambient = androidx.compose.ui.graphics.lerp(
                        Color(0xFFB8CCE8), Color(0xFFFFF1C9), f
                    )
                    // Dotted max arc (Apple): fixed at track
                    // end, solid thumb merges into it at 100%.
                    if (!binaryOnly) {
                        val maxGeo = TorchLogic.beamGeometry(1f, widthDp)
                        val mr = maxGeo.arcRadiusDp.dp.toPx()
                        val mc = Offset(
                            maxGeo.arcCenterXDp.dp.toPx(), cy
                        )
                        val fade = ((1f - f) / 0.1f).coerceIn(0f, 1f)
                        if (fade > 0f) drawArc(
                            Color.White.copy(
                                alpha = 0.35f * fade * dim
                            ),
                            startAngle = maxGeo.arcStartDeg,
                            sweepAngle = maxGeo.arcSweepDeg,
                            useCenter = false,
                            topLeft = Offset(mc.x - mr, mc.y - mr),
                            size = androidx.compose.ui.geometry.Size(
                                mr * 2f, mr * 2f
                            ),
                            style = androidx.compose.ui.graphics
                                .drawscope.Stroke(
                                    2.dp.toPx(),
                                    cap = androidx.compose.ui.graphics
                                        .StrokeCap.Round,
                                    pathEffect = androidx.compose.ui
                                        .graphics.PathEffect
                                        .dashPathEffect(
                                            floatArrayOf(
                                                1.5.dp.toPx(),
                                                4.dp.toPx()
                                            )
                                        )
                                )
                        )
                    }
                    if (endX > x0 + 2f) {
                        // Four volumetric layers: vertical
                        // falloff + horizontal die-into-arc,
                        // curved flare and end face.
                        val bulge = (geo.arcRightDp - geo.endXDp)
                            .dp.toPx()
                        val layers = listOf(
                            TorchLogic.BEAM_GLOW_SCALE to 0.10f,
                            1f to 0.28f,
                            0.55f to 0.85f
                        )
                        for ((scale, peak) in layers) {
                            val h = halfH * scale
                            val hCap = minOf(h, size.height / 2f)
                            val oHalf = originHalf *
                                (0.6f + 0.4f * scale)
                            val midX = x0 + (endX - x0) * 0.55f
                            val path =
                                androidx.compose.ui.graphics.Path()
                            path.moveTo(x0, cy - oHalf)
                            path.quadraticTo(
                                midX, cy - h * 0.78f, endX, cy - h
                            )
                            path.quadraticTo(
                                endX + bulge * 0.75f, cy,
                                endX, cy + h
                            )
                            path.quadraticTo(
                                midX, cy + h * 0.78f, x0, cy + oHalf
                            )
                            path.close()
                            val a = peak * dim
                            drawPath(
                                path,
                                brush = Brush.verticalGradient(
                                    listOf(
                                        warm.copy(alpha = 0f),
                                        warm.copy(alpha = a * 0.45f),
                                        warm.copy(alpha = a),
                                        warm.copy(alpha = a * 0.45f),
                                        warm.copy(alpha = 0f)
                                    ),
                                    startY = cy - hCap, endY = cy + hCap
                                )
                            )
                            drawPath(
                                path,
                                brush = Brush.horizontalGradient(
                                    0f to warm.copy(alpha = a * 0.65f),
                                    0.55f to warm.copy(
                                        alpha = a * 0.36f
                                    ),
                                    0.85f to warm.copy(
                                        alpha = a * 0.12f
                                    ),
                                    1f to Color.Transparent,
                                    startX = x0, endX = endX
                                )
                            )
                        }
                        // Centre shaft.
                        drawLine(
                            brush = Brush.horizontalGradient(
                                listOf(
                                    warm.copy(alpha = 0.5f * dim),
                                    warm.copy(alpha = 0.08f * dim)
                                ),
                                startX = x0, endX = endX
                            ),
                            start = Offset(x0, cy),
                            end = Offset(endX, cy),
                            strokeWidth = 1.5.dp.toPx(),
                            cap = androidx.compose.ui.graphics
                                .StrokeCap.Round
                        )
                        // Hotspot where light leaves the glyph.
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(
                                    Color.White.copy(
                                        alpha = 0.9f * dim
                                    ),
                                    Color.Transparent
                                ),
                                center = Offset(x0, cy),
                                radius = 15.dp.toPx()
                            ),
                            radius = 15.dp.toPx(),
                            center = Offset(x0, cy)
                        )
                        // Arc thumb: endpoints share the beam
                        // end face x (zero gap), taller than
                        // the cone, bulge inside the card.
                        val r = geo.arcRadiusDp.dp.toPx()
                        val centre = Offset(
                            geo.arcCenterXDp.dp.toPx(), cy
                        )
                        val arcAlpha =
                            (if (onState.value) 1f else 0.45f) * ig
                        drawArc(
                            warm.copy(alpha = 0.14f * arcAlpha),
                            startAngle = geo.arcStartDeg,
                            sweepAngle = geo.arcSweepDeg,
                            useCenter = false,
                            topLeft = Offset(
                                centre.x - r, centre.y - r
                            ),
                            size = androidx.compose.ui.geometry.Size(
                                r * 2f, r * 2f
                            ),
                            style = androidx.compose.ui.graphics
                                .drawscope.Stroke(
                                    7.dp.toPx(),
                                    cap = androidx.compose.ui.graphics
                                        .StrokeCap.Round
                                )
                        )
                        drawArc(
                            Color.White.copy(alpha = arcAlpha),
                            startAngle = geo.arcStartDeg,
                            sweepAngle = geo.arcSweepDeg,
                            useCenter = false,
                            topLeft = Offset(
                                centre.x - r, centre.y - r
                            ),
                            size = androidx.compose.ui.geometry.Size(
                                r * 2f, r * 2f
                            ),
                            style = androidx.compose.ui.graphics
                                .drawscope.Stroke(
                                    2.5.dp.toPx(),
                                    cap = androidx.compose.ui.graphics
                                        .StrokeCap.Round
                                )
                        )
                    }
                }
                // Torch glyph 42x30, head into the beam.
                val glyphScale by animateFloatAsState(
                    targetValue = if (glyphPressed) 0.92f else 1f,
                    animationSpec = spring(
                        dampingRatio = 0.48f, stiffness = 520f
                    ),
                    label = "torchGlyphPress"
                )
                Box(
                    Modifier.width(42.dp).height(58.dp)
                        .align(Alignment.CenterStart),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(
                        Glyph.TORCH,
                        Color.White.copy(
                            alpha = if (on) {
                                0.65f + 0.35f *
                                    TorchLogic.clampFraction(fraction)
                            } else 0.55f
                        ),
                        30.dp,
                        Modifier.graphicsLayer {
                            rotationZ = 90f
                            scaleX = glyphScale
                            scaleY = glyphScale
                        }
                    )
                }
            }
        }
      }
    }
}
// ---------------- Clock ----------------
/**
 * Pomodoro card sheet: long-press reveals Skip/Reset/Stop,
 * each then asks for confirmation in the same popup.
 * Pause/Resume is the only button on the card face and
 * never asks. (Owner: 4-button row was unnecessary.)
 */
private enum class PomodoroSheet { MENU, SKIP, RESET, STOP }

/**
 * Pure-black clock card (study): grey label, scalloped trio
 * (pause/resume, lap/reset, close) + a plain circle "+1m".
 * Preview is a 00:04:59 timer; its buttons drive local state.
 * Pomodoro face = time + single Pause/Resume toggle only;
 * Skip/Reset/Stop live in the long-press sheet above.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ClockCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(card.id) {
        while (true) {
            delay(TickAlign.nextDelayMs(System.currentTimeMillis())); tick++
        }
    }
    // Preview local state: pause freezes, reset restarts the
    // 00:04:59 timer, +1m adds a minute — all visible.
    var previewPaused by remember(card.id) { mutableStateOf(false) }
    var previewFrozenMs by remember(card.id) { mutableLongStateOf(0L) }
    var previewExtraMs by remember(card.id) { mutableLongStateOf(0L) }
    var previewDeadlineMs by remember(card.id) { mutableLongStateOf(0L) }
    // Optimistic pause/resume/reset/+1 (FIX424-CLOCK §5.5):
    // digits react on tap, revert if Clock never confirms.
    var optPaused by remember(card.id) { mutableStateOf<Boolean?>(null) }
    var optBaseMs by remember(card.id) { mutableLongStateOf(0L) }
    var optSinceElapsed by remember(card.id) { mutableLongStateOf(0L) }
    var lastButtonTapAt by remember(card.id) { mutableLongStateOf(0L) }
    // Pomodoro long-press sheet (menu -> confirm), face stays
    // one Pause/Resume toggle. Auto-closes; a phase change
    // closes it too so a stale confirm can never act on the
    // new phase.
    var pomoSheet by remember(card.id) {
        mutableStateOf<PomodoroSheet?>(null)
    }
    LaunchedEffect(pomoSheet) {
        if (pomoSheet != null) {
            delay(8_000L)
            pomoSheet = null
        }
    }
    LaunchedEffect(
        card.extra["pomoPhase"], card.extra["pomoRound"]
    ) { pomoSheet = null }
    val actualPaused = card.extra["paused"] == "true"
    LaunchedEffect(actualPaused, card.extra["anchorElapsedMs"]) {
        if (optPaused != null && optPaused == actualPaused) {
            optPaused = null
        }
    }
    fun optimisticWatchdog(expectPaused: Boolean?, label: String) {
        Handler(Looper.getMainLooper()).postDelayed({
            val now = IslandState.state.value.cards
                .firstOrNull { it.id == card.id }
            val confirmed = now == null ||
                (expectPaused != null &&
                    (now.extra["paused"] == "true") == expectPaused) ||
                (expectPaused == null &&
                    now.extra["anchorElapsedMs"] !=
                    card.extra["anchorElapsedMs"])
            DiagLog.log(
                DiagLog.STATE,
                "clockButton label=$label confirmed=$confirmed"
            )
            if (!confirmed) {
                optPaused = null
                ImportantPopupHub.show(
                    context, "clock_control_failed",
                    "Couldn't control Clock",
                    "Opening Clock so you can do it there.")
                fireContentIntent(context, card, "clock_confirm_fallback")
            }
        }, 1500)
    }
    fun previewRemainingMs(): Long {
        if (previewPaused) return previewFrozenMs.coerceAtLeast(0L)
        val anchor = card.extra["anchorElapsedMs"]?.toLongOrNull()
            ?: android.os.SystemClock.elapsedRealtime()
        val deadline = (if (previewDeadlineMs > 0L) {
            previewDeadlineMs
        } else anchor) + previewExtraMs
        return (deadline - android.os.SystemClock.elapsedRealtime())
            .coerceAtLeast(0L)
    }
    val displayTime = remember(
        card, tick, previewPaused, previewFrozenMs, previewExtraMs,
        previewDeadlineMs, optPaused, optBaseMs, optSinceElapsed
    ) {
        when {
            // Preview timer reads 00:04:59 (HH:MM:SS).
            card.isPreview -> ClockFormat.hms(
                previewRemainingMs() / 1000
            )
            optPaused != null -> {
                val isTimerCard = card.extra["kind"] == "timer"
                val ms = if (optPaused == true) optBaseMs else {
                    val delta = android.os.SystemClock.elapsedRealtime() -
                        optSinceElapsed
                    if (isTimerCard) optBaseMs - delta
                    else optBaseMs + delta
                }
                ElapsedAnchorLogic.formatClockCard(
                    ms.coerceAtLeast(0), isTimerCard
                )
            }
            else -> ElapsedAnchorLogic.formatClockCard(
                liveAnchorMs(card), card.extra["kind"] == "timer"
            )
        }
    }
    val isTimer = card.extra["kind"] == "timer"
    val kinds = card.actions.map {
        it to ActionMatch.classify(it.label, it.semanticAction)
    }
    fun actionOf(vararg kindsWanted: ActionMatch.Kind): CardAction? =
        kinds.firstOrNull { it.second in kindsWanted }?.first
    val pauseAction = actionOf(ActionMatch.Kind.PAUSE)
    val resumeAction = actionOf(ActionMatch.Kind.RESUME)
    val lap = actionOf(ActionMatch.Kind.LAP)
    val reset = actionOf(ActionMatch.Kind.RESET)
    val addMinute = actionOf(ActionMatch.Kind.ADD_MINUTE)
    val stop = actionOf(
        ActionMatch.Kind.STOP, ActionMatch.Kind.DISMISS, ActionMatch.Kind.DELETE
    )
    val paused = if (card.isPreview) previewPaused
        else optPaused ?: (card.extra["paused"] == "true" ||
            ClockTimeLogic.isPaused(kinds.map { it.second }))
    val islandTimer = card.extra["islandTimer"] == "true"
    val pomodoro = card.extra["pomodoro"] == "true"
    // v4.2.78 completion alarm: done timer rings until
    // Stop/Snooze here or a pill tap (OverlayController).
    val timerDone = islandTimer &&
        card.extra["done"] == "true"
    val alarmRinging by CompletionSounds.alarmRinging
        .collectAsState()
    CardShell(card, condensed, bg = Color.Black) {
        if (pomodoro && !card.isPreview && pomoSheet != null) {
            PomodoroActionSheet(
                sheet = pomoSheet!!,
                card = card,
                onPick = { pomoSheet = it },
                onCancel = { pomoSheet = null },
                onConfirm = { action ->
                    pomoSheet = null
                    when (action) {
                        PomodoroSheet.SKIP ->
                            PomodoroHub.skip(context)
                        PomodoroSheet.RESET ->
                            PomodoroHub.reset(context)
                        PomodoroSheet.STOP -> PomodoroHub.stop()
                        PomodoroSheet.MENU -> Unit
                    }
                }
            )
        } else
        // v4.2.24 one row (owner): time left, buttons right,
        // vertically centred — no empty bottom-left zone.
        Row(
            Modifier.fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
                // Body tap opens Clock (reference behaviour).
                // Pomodoro: long-press reveals Skip/Reset/Stop
                // sheet (clean card, like notifications).
                val bodySource = remember {
                    MutableInteractionSource()
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .combinedClickable(
                        interactionSource = bodySource,
                        indication = null,
                        onClick = {
                            if (timerDone) {
                                // Card tap acknowledges:
                                // silence the alarm, keep card.
                                CompletionSounds.stop()
                            } else if (!card.isPreview &&
                                card.extra["islandStopwatch"] !=
                                    "true" &&
                                card.extra["pomodoro"] != "true" &&
                                card.extra["islandTimer"] != "true") {
                                fireContentIntent(
                                    context, card, "clock_open")
                                IslandState.setExpanded(false)
                            }
                        },
                        onLongClick = {
                            if (pomodoro && !card.isPreview) {
                                Actions.haptic(context)
                                DiagLog.log(
                                    DiagLog.STATE,
                                    "button tap id=pomodoro_sheet")
                                pomoSheet = PomodoroSheet.MENU
                            }
                        }
                        ),
                    verticalArrangement = Arrangement.Center
                ) {
                    RollingTimeText(
                        text = if (isTimer) displayTime
                        else ClockFormat.normaliseHms(displayTime),
                        fontSize = 32f
                    )
                    Text(
                        card.labelText.ifBlank { card.subtitle } +
                            if ((timerDone || pomodoro) &&
                                alarmRinging)
                                " · ringing" else "",
                        style = cardText(
                            13f, FontWeight.SemiBold,
                            Color(ClockPillLogic.LABEL_GREY_ARGB)
                        ),
                        maxLines = 1, softWrap = false
                    )
                }
                Spacer(Modifier.width(12.dp))
                if (timerDone ||
                    (pomodoro && alarmRinging)) {
                    if (alarmRinging) {
                        Box(
                            Modifier.height(44.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(alertFill(0.10f))
                                .border(
                                    1.dp,
                                    pureBlackInnerBorder(0.25f),
                                    RoundedCornerShape(22.dp))
                                .noRippleClick("timer_snooze") {
                                    CompletionSounds
                                        .snoozeAlarm()
                                }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "Snooze 5m",
                                style = cardText(
                                    13f, FontWeight.Bold,
                                    tabular = true),
                                maxLines = 1, softWrap = false)
                        }
                        Spacer(Modifier.width(10.dp))
                    }
                    Box(
                        Modifier.height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color(0xFFFF453A))
                            .noRippleClick("timer_alarm_stop") {
                                if (timerDone)
                                    ToolboxHub.stopTimer()
                                else CompletionSounds.stop()
                            }
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "Stop",
                            style = cardText(
                                14f, FontWeight.Bold,
                                Color.White),
                            maxLines = 1, softWrap = false)
                    }
                }
                if (!timerDone && (addMinute != null ||
                    card.isPreview || islandTimer) &&
                    !pomodoro) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape)
                            .background(alertFill(0.08f))
                            .border(
                                1.dp, pureBlackInnerBorder(0.25f),
                                CircleShape
                            )
                            .noRippleClick("clock_add_minute") {
                                if (islandTimer) {
                                    ToolboxHub.addMinuteTimer(
                                        context)
                                } else if (card.isPreview) {
                                    if (previewPaused) {
                                        previewFrozenMs += 60_000L
                                    } else {
                                        previewExtraMs += 60_000L
                                    }
                                } else if (addMinute != null) {
                                    val nowMs = System.currentTimeMillis()
                                    if (nowMs - lastButtonTapAt >= 800) {
                                        lastButtonTapAt = nowMs
                                        optBaseMs = liveAnchorMs(card) +
                                            60_000L
                                        optSinceElapsed =
                                            android.os.SystemClock
                                                .elapsedRealtime()
                                        optPaused = paused
                                        if (fireAction(
                                                context, addMinute, card.id
                                            )
                                        ) {
                                            optimisticWatchdog(
                                                null, addMinute.label
                                            )
                                        } else optPaused = null
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "+1m",
                            style = cardText(
                                13f, FontWeight.Bold, tabular = true
                            ),
                            maxLines = 1, softWrap = false
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                }
                // Button only if the action matching the current
                // state is real (no dead/wrong-action button).
                val clockToggle = if (paused) resumeAction else pauseAction
                val islandStopwatch =
                    card.extra["islandStopwatch"] == "true"
                if (!timerDone && (islandStopwatch ||
                    islandTimer || pomodoro || card.isPreview ||
                    PauseResumeLogic.visible(
                        paused, pauseAction != null, resumeAction != null
                    ))
                ) {
                    // Pomodoro: this ONE toggle is the whole
                    // face — instant, never a confirmation.
                    CircleButton(
                        if (paused) Glyph.PLAY else Glyph.PAUSE,
                        size = if (pomodoro) 48.dp else 44.dp,
                        bg = Color(0xFF2C3242),
                        glyphSize = if (pomodoro) 21.dp else 20.dp,
                        id = if (pomodoro) "pomodoro_pause_resume"
                            else "clock_pause_resume"
                    ) {
                        if (pomodoro) {
                            PomodoroHub.toggle(context)
                        } else if (islandTimer) {
                            ToolboxHub.toggleTimer(context)
                        } else if (islandStopwatch) {
                            ToolboxHub.toggleStopwatch()
                        } else if (card.isPreview) {
                            if (!previewPaused) {
                                previewFrozenMs = previewRemainingMs()
                                previewPaused = true
                            } else {
                                previewDeadlineMs =
                                    android.os.SystemClock
                                        .elapsedRealtime() +
                                        previewFrozenMs
                                previewExtraMs = 0L
                                previewPaused = false
                            }
                        } else if (clockToggle != null) {
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastButtonTapAt >= 800) {
                                lastButtonTapAt = nowMs
                                val target = !paused
                                optBaseMs = liveAnchorMs(card)
                                optSinceElapsed =
                                    android.os.SystemClock.elapsedRealtime()
                                optPaused = target
                                if (fireAction(context, clockToggle, card.id)) {
                                    optimisticWatchdog(target, clockToggle.label)
                                } else {
                                    optPaused = null
                                    ImportantPopupHub.show(
                                        context,
                                        "clock_control_failed",
                                        "Couldn't control Clock",
                                        "Opening Clock so you can do it there.")
                                    fireContentIntent(
                                        context, card, "clock_confirm_fallback"
                                    )
                                }
                            }
                        }
                    }
                    if (!pomodoro) Spacer(Modifier.width(10.dp))
                }
                // Pomodoro Skip/Reset/Stop are NOT on the face:
                // long-press sheet + confirmation (see above).
                // Flag ONLY for a real Lap action; Reset = stop glyph.
                if (lap != null && !pomodoro) {
                    CircleButton(
                        Glyph.FLAG, size = 44.dp, bg = Color(0xFFD6E2FF),
                        tint = Color(0xFF0F1A2D), glyphSize = 20.dp,
                        id = "clock_lap"
                    ) { fireAction(context, lap, card.id) }
                    Spacer(Modifier.width(10.dp))
                } else if (!timerDone && (reset != null ||
                    card.isPreview || islandStopwatch ||
                    islandTimer) && !pomodoro) {
                    CircleButton(
                        Glyph.STOP, size = 44.dp, bg = Color(0xFFD6E2FF),
                        tint = Color(0xFF0F1A2D), glyphSize = 20.dp,
                        id = "clock_reset"
                    ) {
                        if (islandTimer) {
                            ToolboxHub.stopTimer()
                        } else if (islandStopwatch) {
                            ToolboxHub.resetStopwatch()
                        } else if (card.isPreview) {
                            previewDeadlineMs =
                                android.os.SystemClock.elapsedRealtime() +
                                    ClockPillLogic.PREVIEW_TIMER_MS
                            previewExtraMs = 0L
                            previewPaused = false
                        } else if (reset != null) {
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastButtonTapAt >= 800) {
                                lastButtonTapAt = nowMs
                                optBaseMs = 0L
                                optSinceElapsed =
                                    android.os.SystemClock.elapsedRealtime()
                                optPaused = paused
                                if (fireAction(context, reset, card.id)) {
                                    optimisticWatchdog(null, reset.label)
                                } else optPaused = null
                            }
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                }
                // X only when a real stop/dismiss action exists (or
                // preview). No pretend X.
                if (!timerDone && (stop != null ||
                    card.isPreview || islandStopwatch) &&
                    !pomodoro) {
                    CircleButton(
                        Glyph.CLOSE, size = 44.dp, bg = Color(0xFF3A2830),
                        glyphSize = 19.dp, id = "clock_stop"
                    ) {
                        if (card.isPreview || islandStopwatch) {
                            IslandState.removeCard(card.id)
                        } else if (stop != null) {
                            fireActionConfirmed(context, card, stop)
                        }
                    }
                }
        }
    }
}

/**
 * Pomodoro long-press sheet, inside the 88dp card: menu
 * (Skip / Reset / Stop) morphs into a confirmation popup
 * for the picked action — Cancel and the action apart, so
 * an accidental tap can never end/skip/reset a session.
 * Same elevated-panel language as DeleteConfirmPopup.
 */
@Composable
private fun PomodoroActionSheet(
    sheet: PomodoroSheet,
    card: CardData,
    onPick: (PomodoroSheet) -> Unit,
    onCancel: () -> Unit,
    onConfirm: (PomodoroSheet) -> Unit
) {
    val preset = PomodoroLogic.fromExtra(card.extra)
    val phase = runCatching {
        PomodoroLogic.Phase.valueOf(
            card.extra["pomoPhase"] ?: "FOCUS")
    }.getOrDefault(PomodoroLogic.Phase.FOCUS)
    val round = card.extra["pomoRound"]?.toIntOrNull() ?: 1
    val nextLabel = PomodoroLogic.phaseLabel(
        PomodoroLogic.next(preset, phase, round).first)
    val phaseLabel = PomodoroLogic.phaseLabel(phase)
    // Spring pop on open and on menu -> confirm morph.
    val pop = remember { Animatable(0.94f) }
    val fade = remember { Animatable(0f) }
    LaunchedEffect(sheet) {
        pop.snapTo(0.94f)
        fade.snapTo(0f)
        fade.animateTo(1f, tween(160, easing = FastOutSlowIn))
        pop.animateTo(
            1f, spring(dampingRatio = 0.82f, stiffness = 380f))
    }
    Box(
        Modifier.fillMaxSize().padding(10.dp)
            .graphicsLayer {
                scaleX = pop.value; scaleY = pop.value
                alpha = fade.value
            }
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xFF1C1C22))
            .border(
                1.dp, pureBlackInnerBorder(0.14f),
                RoundedCornerShape(24.dp))
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        if (sheet == PomodoroSheet.MENU) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PomodoroSheetPill(
                    "Skip", Glyph.NEXT, Color.White,
                    Color.White.copy(alpha = 0.08f),
                    Modifier.weight(1f), "pomodoro_menu_skip"
                ) { onPick(PomodoroSheet.SKIP) }
                PomodoroSheetPill(
                    "Reset", Glyph.ROTATE, Color.White,
                    Color.White.copy(alpha = 0.08f),
                    Modifier.weight(1f), "pomodoro_menu_reset"
                ) { onPick(PomodoroSheet.RESET) }
                PomodoroSheetPill(
                    "Stop", Glyph.STOP, Color(0xFFFF6961),
                    Color(0xFFFF453A).copy(alpha = 0.14f),
                    Modifier.weight(1f), "pomodoro_menu_stop"
                ) { onPick(PomodoroSheet.STOP) }
                Box(
                    Modifier.size(40.dp).clip(CircleShape)
                        .background(
                            Color.White.copy(alpha = 0.08f))
                        .noRippleClick("pomodoro_sheet_close") {
                            onCancel()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(
                        Glyph.CLOSE,
                        Color.White.copy(alpha = 0.65f), 16.dp)
                }
            }
        } else {
            val title = when (sheet) {
                PomodoroSheet.SKIP -> "Skip to $nextLabel?"
                PomodoroSheet.RESET -> "Reset $phaseLabel?"
                else -> "Stop Pomodoro?"
            }
            val message = when (sheet) {
                PomodoroSheet.SKIP -> "$phaseLabel ends now."
                PomodoroSheet.RESET -> "Timer starts over."
                else -> "Session will end."
            }
            val confirmLabel = when (sheet) {
                PomodoroSheet.SKIP -> "Skip"
                PomodoroSheet.RESET -> "Reset"
                else -> "Stop"
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = cardText(
                            15f, FontWeight.Bold, Color.White),
                        maxLines = 1, softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        message,
                        style = cardText(
                            12f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.60f)),
                        maxLines = 1, softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(10.dp))
                PomodoroSheetPill(
                    "Cancel", null, Color.White,
                    Color.White.copy(alpha = 0.10f),
                    Modifier.width(78.dp),
                    "pomodoro_confirm_cancel"
                ) { onCancel() }
                Spacer(Modifier.width(8.dp))
                PomodoroSheetPill(
                    confirmLabel, null,
                    if (sheet == PomodoroSheet.STOP) Color.White
                    else Color.Black,
                    if (sheet == PomodoroSheet.STOP)
                        Color(0xFFFF453A) else Color.White,
                    Modifier.width(78.dp),
                    "pomodoro_confirm_" +
                        sheet.name.lowercase()
                ) { onConfirm(sheet) }
            }
        }
    }
}

@Composable
private fun PomodoroSheetPill(
    label: String,
    glyph: Glyph?,
    color: Color,
    bg: Color,
    modifier: Modifier = Modifier,
    id: String,
    onClick: () -> Unit
) {
    Box(
        modifier.height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(bg)
            .border(
                1.dp, pureBlackInnerBorder(0.10f),
                RoundedCornerShape(22.dp))
            .noRippleClick(id) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (glyph != null) {
                GlyphIcon(glyph, color, 16.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                label,
                style = cardText(14f, FontWeight.SemiBold, color),
                maxLines = 1, softWrap = false
            )
        }
    }
}

/**
 * Per-digit roll-DOWN (study §9): 240ms FastOutSlowIn, exiting
 * digit slides down h/2.5 fading out by 70%, entering from
 * -h/2.5 fading in from 20%. Card rows also get the REA pop
 * 0.978 -> 1.012 -> 1.0 over the same 240ms (not in the pill).
 * Count-up and count-down roll the same way (brand direction).
 */
@Composable
fun RollingTimeText(text: String, fontSize: Float = 38f, compact: Boolean = false) {
    val pop = remember { Animatable(1f) }
    var previousText by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(text) {
        val prev = previousText
        previousText = text
        if (!compact && prev != null && prev != text) {
            pop.snapTo(0.978f)
            pop.animateTo(1.012f, tween(140, easing = FastOutSlowIn))
            pop.animateTo(1f, tween(100, easing = FastOutSlowIn))
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.graphicsLayer {
            scaleX = pop.value; scaleY = pop.value
        }
    ) {
        text.forEachIndexed { index, ch ->
            if (ch.isDigit()) {
                RollingDigit(ch, index, fontSize, compact)
            } else {
                Text(
                    ch.toString(),
                    style = cardText(fontSize, FontWeight.Bold, tabular = true)
                        .copy(letterSpacing = (-0.5).sp),
                    maxLines = 1, softWrap = false
                )
            }
        }
    }
}

@Composable
private fun RollingDigit(ch: Char, position: Int, fontSize: Float, compact: Boolean) {
    val progress = remember(position) { Animatable(1f) }
    var previous by remember(position) { mutableStateOf<Char?>(null) }
    var exiting by remember(position) { mutableStateOf<Char?>(null) }
    LaunchedEffect(ch) {
        val prev = previous
        previous = ch
        if (prev != null && prev != ch) {
            exiting = prev
            progress.snapTo(0f)
            progress.animateTo(
                1f, tween(AnimTokens.T_DIGIT_MS, easing = FastOutSlowIn)
            )
            exiting = null
        }
    }
    val p = progress.value
    val third = fontSize / 2.5f
    Box(Modifier.clipToBounds()) {
        // Exiting digit: slides down h/2.5, gone by 70% of the roll.
        exiting?.let { old ->
            val exitSlide = p
            val exitFade = 1f - (p / 0.70f).coerceIn(0f, 1f)
            Text(
                old.toString(),
                style = cardText(fontSize, FontWeight.Bold, tabular = true)
                    .copy(letterSpacing = (-0.5).sp),
                maxLines = 1, softWrap = false,
                modifier = Modifier
                    .offset(y = (exitSlide * third).dp)
                    .graphicsLayer { alpha = exitFade }
            )
        }
        // Entering digit: from -h/2.5, fades in from 20%.
        val enterFade = ((p - 0.20f) / 0.80f).coerceIn(0f, 1f)
        Text(
            ch.toString(),
            style = cardText(fontSize, FontWeight.Bold, tabular = true)
                .copy(letterSpacing = (-0.5).sp),
            maxLines = 1, softWrap = false,
            modifier = Modifier
                .offset(y = (-(1f - p) * third).dp)
                .graphicsLayer { alpha = enterFade }
        )
    }
}

/** Anchor-based displayed ms (FIX424-CLOCK §5.2). Falls back to
 *  the legacy chronometer derivation for cards without an anchor
 *  (previews). Never blank, never stuck at 00:00 while running. */
internal fun liveAnchorMs(card: CardData): Long {
    val anchorElapsed = card.extra["anchorElapsedMs"]?.toLongOrNull()
    if (anchorElapsed != null) {
        return ElapsedAnchorLogic.displayedMs(
            ElapsedAnchorLogic.Anchor(
                directionUp = card.extra["anchorUp"] != "false",
                anchorElapsedMs = anchorElapsed,
                paused = card.extra["paused"] == "true" ||
                    card.extra["ending"] == "true",
                frozenMs = card.extra["frozenMs"]?.toLongOrNull() ?: 0L,
                source = ElapsedAnchorLogic.Source.NONE
            ),
            android.os.SystemClock.elapsedRealtime()
        )
    }
    val text = ClockTimeLogic.display(
        isTimer = card.extra["kind"] == "timer",
        showChronometer = card.extra["showChronometer"] == "true",
        countDown = card.extra["countDown"] == "true",
        whenMs = card.extra["when"]?.toLongOrNull() ?: 0L,
        pausedElapsedMs = card.extra["pausedElapsedMs"]?.toLongOrNull() ?: 0L,
        fallbackText = card.timeText.ifBlank { card.title },
        nowWallMs = System.currentTimeMillis()
    )
    return ElapsedAnchorLogic.parseTimeMs(text) ?: 0L
}

/** Pill clock text: MM:SS under 1h, H:MM:SS over. */
internal fun liveClockText(card: CardData): String =
    ElapsedAnchorLogic.formatPill(liveAnchorMs(card))


// ---------------- Screen recording ----------------
/**
 * Screen-recording card v4.2.8: direct Pause/Resume + End from
 * the island (proven toolbar nodes), beautiful timer. No
 * Open-controls / reveal-hide (owner removed it).
 */
@Composable
fun ScreenRecordingCard(card: CardData, condensed: Boolean) {
    // v4.2.23 Dynamic Motion layout (owner video): compact black
    // card, red dot + time + label left, pause + stop circles
    // right. Real pause/end routes unchanged.
    var tick by remember(card.id) { mutableLongStateOf(0L) }
    LaunchedEffect(card.id) {
        while (true) {
            delay(TickAlign.nextDelayMs(System.currentTimeMillis())); tick++
        }
    }
    val paused = card.extra["paused"] == "true"
    val displayMs = remember(card, tick) {
        RecStateLogic.monotonic(
            card.extra["displayHighWaterMs"]?.toLongOrNull() ?: 0L,
            liveAnchorMs(card)
        )
    }
    val pendingVerb = card.extra["pendingVerb"] ?: ""
    fun onToggle() {
        if (card.isPreview) return
        RecordingControlHub.onControlTap(if (paused) "resume" else "pause")
    }
    fun onEnd() {
        if (card.isPreview) return
        RecordingControlHub.onControlTap("end")
    }
    CardShell(card, condensed) {
        Box(
            Modifier.fillMaxSize()
                .background(alertBg(Color.Black))
                .border(
                    1.dp, pureBlackInnerBorder(0.08f),
                    RoundedCornerShape(Tokens.CARD_RADIUS_DP.dp)
                )
        )
        Row(
            Modifier.fillMaxSize()
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PulsingDot(
                        Color(0xFFFF3B30), size = 7.dp,
                        periodMs = 1200, active = !paused
                    )
                    Spacer(Modifier.width(7.dp))
                    Box(
                        Modifier.graphicsLayer {
                            alpha = if (paused) 0.65f else 1f
                        }
                    ) {
                        RollingTimeText(
                            text = ElapsedAnchorLogic
                                .formatCard(displayMs),
                            fontSize = if (condensed) 17f else 19f
                        )
                    }
                    if (paused) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Paused",
                            style = cardText(
                                11f, FontWeight.SemiBold,
                                Color(0xFFFFC107)
                            ),
                            maxLines = 1, softWrap = false
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    "Screen Recording",
                    style = cardText(
                        13f, FontWeight.Medium,
                        Color.White.copy(alpha = 0.85f)
                    ),
                    maxLines = 1, softWrap = false
                )
            }
            val btn = if (condensed) 42.dp else 44.dp
            CircleButton(
                if (paused) Glyph.PLAY else Glyph.PAUSE,
                size = btn, bg = Color(0xFF2C3242),
                id = "recording_pause_resume"
            ) { onToggle() }
            Spacer(Modifier.width(10.dp))
            // Stop: red square in white ring (reference).
            val stopInteraction = remember { MutableInteractionSource() }
            Box(
                Modifier.size(btn)
                    .pressScale(stopInteraction)
                    .clip(CircleShape)
                    .background(Color.Black)
                    .border(2.dp, alertSolidWhite(), CircleShape)
                    .noRippleClick("recording_end", stopInteraction) {
                        onEnd()
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(if (condensed) 13.dp else 15.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0xFFFF3B30))
                )
            }
            if (pendingVerb.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                Text(
                    "…",
                    style = cardText(
                        14f, FontWeight.Bold,
                        Color.White.copy(alpha = 0.7f)
                    )
                )
            }
        }
    }
}

// ---------------- Voice recording ----------------
@Composable
fun VoiceCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    // Reference copy (2026-12-15 frames): dark-brown gradient
    // #050505 -> #19110B -> #4B2D11, red dot + "Recording",
    // huge white digit-rolling timer, animated red (#FD3D55)
    // sparse-peak waveform full width below it. NO pause/stop
    // buttons. Timer ticks from the
    // elapsed anchor (paused/saved freeze), never waits for
    // the recorder app to repost.
    var tick by remember(card.id) { mutableLongStateOf(0L) }
    LaunchedEffect(card.id) {
        while (true) {
            delay(TickAlign.nextDelayMs(System.currentTimeMillis())); tick++
        }
    }
    val liveTime = remember(card, tick) {
        if (card.extra.containsKey("anchorElapsedMs")) {
            ElapsedAnchorLogic.formatCard(liveAnchorMs(card))
        } else {
            card.timeText.ifBlank { card.subtitle }.ifBlank { "00:00" }
        }
    }
    CardShell(card, condensed) {
        Box(
            Modifier.fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        alertGradient(listOf(Color(0xFF050505), Color(0xFF19110B), Color(0xFF4B2D11)))
                    )
                )
                .border(
                    1.dp, pureBlackInnerBorder(0.10f),
                    RoundedCornerShape(Tokens.CARD_RADIUS_DP.dp)
                )
        )
        Column(
            Modifier.fillMaxSize()
                .noRippleClick("voice_open") {
                    if (!card.isPreview) {
                        fireContentIntent(context, card, "voice_open")
                        IslandState.setExpanded(false)
                    }
                }
                .padding(
                    horizontal = if (condensed) 14.dp else 18.dp,
                    vertical = if (condensed) 8.dp else 12.dp
                )
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PulsingDot(
                    Color(0xFFFD3D55),
                    size = if (condensed) 6.dp else 7.dp,
                    periodMs = 1200, active = card.isOn
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    card.title,
                    style = cardText(
                        if (condensed) 11f else 13f,
                        FontWeight.SemiBold, Color(0xFFFD3D55)
                    ),
                    maxLines = 1, softWrap = false
                )
            }
            Spacer(Modifier.height(4.dp))
            // Huge timer, then the waveform full width below it
            // with sparse peaks (study 2026-12-15).
            val longTime = liveTime.length > 5
            RollingTimeText(
                text = liveTime,
                fontSize = when {
                    condensed && longTime -> 22f
                    condensed -> 26f
                    longTime -> 27f
                    else -> 32f
                },
                compact = condensed
            )
            Spacer(Modifier.height(if (condensed) 4.dp else 8.dp))
            RecordingWave(
                modifier = Modifier.fillMaxWidth(),
                active = card.isOn,
                heightDp = if (condensed) 22f else 28f
            )
        }
    }
}

// ---------------- Navigation ----------------
/**
 * Navigation card (FIX425-NAV-REFERENCE §2): 219dp #0C1017,
 * arrow disc + pin badge (large icon as-is primary), ETA subtitle,
 * clamped progress, Exit/reroute only with real actions.
 * Condensed 112dp header + progress. Tap body opens Maps.
 */
@Composable
fun NavigationCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    // Settings preview cycles built-in nav states (reference).
    val previewStates = remember {
        listOf(
            Triple(
                NavParseLogic.Maneuver.STRAIGHT,
                "350 m · Head west", "2 min · 350 m · Arrive 15:53"
            ),
            Triple(
                NavParseLogic.Maneuver.RIGHT,
                "200 m · Turn right onto MG Road",
                "6 min · 4.9 km · Arrive 12:12"
            ),
            Triple(
                NavParseLogic.Maneuver.ROUNDABOUT,
                "350 m · At the roundabout, take the 2nd exit",
                "6 min · 4.9 km · Arrive 12:12"
            ),
            Triple(
                NavParseLogic.Maneuver.UNKNOWN,
                "Rerouting…", "6 min · 4.9 km · Arrive 12:12"
            ),
            Triple(
                NavParseLogic.Maneuver.DESTINATION,
                "Arrived", ""
            )
        )
    }
    var previewIndex by remember(card.id) {
        mutableIntStateOf(2)
    }
    LaunchedEffect(card.isPreview) {
        if (!card.isPreview) return@LaunchedEffect
        while (true) {
            delay(2_500)
            previewIndex = (previewIndex + 1) % previewStates.size
        }
    }
    val maneuver = if (card.isPreview) {
        previewStates[previewIndex].first
    } else try {
        NavParseLogic.Maneuver.valueOf(
            card.extra["maneuver"] ?: "UNKNOWN"
        )
    } catch (e: Exception) { NavParseLogic.Maneuver.UNKNOWN }
    val phase = if (card.isPreview) {
        when (previewIndex) {
            3 -> NavParseLogic.Phase.REROUTING
            4 -> NavParseLogic.Phase.ARRIVED
            else -> NavParseLogic.Phase.GUIDING
        }
    } else try {
        NavParseLogic.Phase.valueOf(card.extra["phase"] ?: "GUIDING")
    } catch (e: Exception) { NavParseLogic.Phase.GUIDING }
    val rawTitle = if (card.isPreview) {
        previewStates[previewIndex].second
    } else card.title
    val subtitle = if (card.isPreview) {
        previewStates[previewIndex].third
    } else card.subtitle
    // Distance crossfade throttled to 1/s; instruction/manoeuvre
    // changes apply immediately. No shell motion on ticks.
    var shownTitle by remember(card.id) { mutableStateOf(rawTitle) }
    var lastTitleAt by remember(card.id) { mutableLongStateOf(0L) }
    val instructionKey = card.extra["instruction"] ?: rawTitle
    LaunchedEffect(rawTitle, instructionKey, maneuver) {
        val now = android.os.SystemClock.elapsedRealtime()
        val wait = 1_000L - (now - lastTitleAt)
        if (wait > 0 && shownTitle.isNotBlank()) delay(wait)
        shownTitle = rawTitle
        lastTitleAt = android.os.SystemClock.elapsedRealtime()
    }
    val exit = card.actions.firstOrNull {
        ActionMatch.classify(it.label, it.semanticAction) ==
            ActionMatch.Kind.EXIT
    }
    val reroute = card.actions.firstOrNull {
        ActionMatch.classify(it.label, it.semanticAction) ==
            ActionMatch.Kind.REROUTE
    }
    fun openMaps() {
        if (card.isPreview) {
            IslandState.removeCard(card.id)
            return
        }
        IslandState.setExpanded(false)
        Handler(Looper.getMainLooper()).postDelayed({
            val fired = fireContentIntent(context, card, "nav_open")
            DiagLog.log(
                DiagLog.STATE,
                "navDiag nav_open result=${if (fired) "fired" else "failed"}"
            )
        }, 220)
    }
    CardShell(card, condensed) {
        Box(
            Modifier.fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        alertGradient(listOf(Color(0xFF0A1428), Color(0xFF05070D)))
                    )
                )
                .border(
                    1.dp, if (pureBlackIslandOn()) Color.Transparent else Color(0xFF3B82F6).copy(alpha = 0.22f),
                    RoundedCornerShape(Tokens.CARD_RADIUS_DP.dp)
                )
        )
        Column(
            Modifier.fillMaxSize()
                // Whole card body opens Maps; reroute/exit
                // buttons consume their own touches.
                .noRippleClick("nav_open_body") { openMaps() }
                .padding(
                    horizontal = 18.dp,
                    vertical = if (condensed) 12.dp else 14.dp
                )
        ) {
            Row(
                Modifier.heightIn(
                    min = if (condensed) 48.dp else 56.dp)
                    .noRippleClick("nav_open") { openMaps() },
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left disc: arrow + pin badge; unknown = pin only.
                Box(
                    Modifier.size(if (condensed) 40.dp else 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.fillMaxSize().clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    listOf(
                                        Color(0xFF2563EB),
                                        Color(0xFF0B2A5B)
                                    )
                                )
                            )
                            .border(
                                1.dp,
                                Color(0xFF93C5FD).copy(alpha = 0.55f),
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        val spin = remember { Animatable(0f) }
                        LaunchedEffect(phase) {
                            if (phase == NavParseLogic.Phase.REROUTING) {
                                spin.snapTo(0f)
                                spin.animateTo(
                                    360f,
                                    tween(600, easing = FastOutSlowIn)
                                )
                            }
                        }
                        Box(
                            Modifier.graphicsLayer {
                                rotationZ = spin.value
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            when {
                                phase == NavParseLogic.Phase.REROUTING ->
                                    RerouteGlyph(
                                        Color.White,
                                        if (condensed) 24.dp else 28.dp
                                    )
                                card.artBitmap != null &&
                                    !card.isPreview -> Image(
                                    card.artBitmap.asImageBitmap(), null,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.size(
                                        if (condensed) 24.dp else 28.dp
                                    )
                                )
                                maneuver ==
                                    NavParseLogic.Maneuver.UNKNOWN ->
                                    GlyphIcon(
                                        Glyph.PIN, Color(0xFFEA4335),
                                        if (condensed) 22.dp else 26.dp
                                    )
                                else -> AnimatedContent(
                                    targetState = maneuver,
                                    transitionSpec = {
                                        (fadeIn(tween(240)) +
                                            scaleIn(
                                                tween(240),
                                                initialScale = 0.82f
                                            )).togetherWith(
                                            fadeOut(tween(160))
                                        )
                                    },
                                    label = "navManeuver"
                                ) { m ->
                                    ManeuverGlyph(
                                        m, Color.White,
                                        if (condensed) 24.dp else 28.dp
                                    )
                                }
                            }
                        }
                    }
                    if (maneuver != NavParseLogic.Maneuver.UNKNOWN ||
                        card.artBitmap != null
                    ) {
                        Box(
                            Modifier.align(Alignment.BottomEnd)
                                .size(16.dp).clip(CircleShape)
                                .background(alertSolidWhite()),
                            contentAlignment = Alignment.Center
                        ) {
                            GlyphIcon(
                                Glyph.PIN, Color(0xFFEA4335), 11.dp
                            )
                        }
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    // True crossfade keyed on the text actually
                    // shown: old and new fade together, in sync.
                    // (The old alpha snap-dip fired on instruction
                    // change while the throttled title still showed
                    // the old text, then the text swapped at full
                    // opacity — a visible dip + snap.)
                    AnimatedContent(
                        targetState = shownTitle,
                        transitionSpec = {
                            fadeIn(
                                tween(220, easing = FastOutSlowIn)
                            ) togetherWith fadeOut(
                                tween(160, easing = FastOutSlowIn)
                            )
                        },
                        label = "navTitle"
                    ) { title ->
                        Text(
                            title,
                            style = cardText(
                                if (condensed) 16f else 17f,
                                FontWeight.SemiBold, tabular = true
                            ),
                            // Expanded: full instruction, wraps
                            // instead of truncating.
                            maxLines = if (condensed) 1 else 3,
                            overflow = if (condensed) {
                                TextOverflow.Ellipsis
                            } else TextOverflow.Clip
                        )
                    }
                    if (subtitle.isNotBlank()) {
                        Text(
                            subtitle,
                            style = cardText(
                                if (condensed) 13f else 13.5f,
                                FontWeight.SemiBold,
                                Color.White.copy(alpha = 0.70f),
                                tabular = true
                            ),
                            maxLines = if (condensed) 1 else 2,
                            overflow = if (condensed) {
                                TextOverflow.Ellipsis
                            } else TextOverflow.Clip
                        )
                    }
                }
                if (reroute != null && !condensed) {
                    Spacer(Modifier.width(12.dp))
                    Box(
                        Modifier.size(48.dp).clip(CircleShape)
                            .background(Color(0xFF131824))
                            .border(1.5.dp, Color(0xFF3B82F6), CircleShape)
                            .noRippleClick("nav_reroute") {
                                fireAction(context, reroute, card.id)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        RerouteGlyph(Color.White, 24.dp)
                    }
                }
            }
            val hasProgress = card.isPreview || card.progress >= 0f
            if (hasProgress) {
                Spacer(Modifier.height(if (condensed) 10.dp else 22.dp))
                val target = (if (card.isPreview) 0.4f
                else card.progress).coerceIn(0.08f, 0.98f)
                val navFraction by animateFloatAsState(
                    targetValue = target,
                    animationSpec = tween(600, easing = FastOutSlowIn),
                    label = "navProgress"
                )
                Box(
                    Modifier.fillMaxWidth()
                        .height(14.dp)
                        .graphicsLayer {
                            alpha = if (phase ==
                                NavParseLogic.Phase.REROUTING
                            ) 0.5f else 1f
                        }
                ) {
                    Box(
                        Modifier.fillMaxWidth()
                            .height(if (condensed) 5.dp else 6.dp)
                            .align(Alignment.CenterStart)
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFF1E2735))
                    ) {
                        Box(
                            Modifier.fillMaxWidth(navFraction)
                                .height(if (condensed) 5.dp else 6.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFF3B82F6))
                        )
                    }
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        Box(
                            Modifier.offset(
                                x = (maxWidth - 14.dp) * navFraction
                            )
                                .size(14.dp).clip(CircleShape)
                                .background(Color(0xFF64B5F6))
                                .border(2.dp, alertSolidWhite(), CircleShape)
                        )
                    }
                }
            }
            if (!condensed && exit == null && !card.isPreview) {
                Spacer(Modifier.weight(1f))
                PillActionButton(
                    "Open Maps", Modifier.fillMaxWidth()
                        .border(
                            1.dp,
                            Color(0xFF3B82F6).copy(alpha = 0.45f),
                            RoundedCornerShape(50)
                        ),
                    glyph = Glyph.PIN, id = "nav_open_maps",
                    height = 48.dp, bg = Color(0xFF12325E)
                ) { openMaps() }
                Spacer(Modifier.height(2.dp))
            }
            if (!condensed && (exit != null || card.isPreview)) {
                Spacer(Modifier.weight(1f))
                PillActionButton(
                    "Exit navigation", Modifier.fillMaxWidth()
                        .border(
                            1.dp, pureBlackInnerBorder(0.12f),
                            RoundedCornerShape(50)
                        ),
                    glyph = Glyph.CLOSE, id = "nav_exit", height = 48.dp,
                    bg = Color(0xFF161D2B)
                ) {
                    if (card.isPreview) {
                        IslandState.removeCard(card.id)
                    } else if (exit != null) {
                        val sent = fireAction(context, exit, card.id)
                        IslandState.setExpanded(false)
                        // Removal event is the truth; never remove
                        // locally. Log if Maps does not end.
                        Handler(Looper.getMainLooper()).postDelayed({
                            val still = IslandState.state.value.cards
                                .any { it.id == card.id }
                            DiagLog.log(
                                DiagLog.STATE,
                                "navDiag exit-tap sent=$sent " +
                                    "stillPresent=$still"
                            )
                        }, 5_000)
                    }
                }
                Spacer(Modifier.height(2.dp))
            }
        }
    }
}

// ---------------- Progress (upload / download) ----------------
/**
 * 166dp brown-gradient card (study): app icon 50dp circle left,
 * title + MB/ETA subtitle, bar #37A8FE with end dot, curly ring
 * 54dp right with end dot; complete = green check #00C677.
 * No percent text anywhere (pill or card).
 */
@Composable
fun ProgressCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    val complete = ProgressAnimLogic.isComplete(card.percent)
    val failed = card.extra["failed"] == "true"
    // Whole body tap always opens (Nut Cracker): completed
    // opens the file and the island card goes; incomplete /
    // failed opens the app (contentIntent, package fallback)
    // and the card stays so progress keeps showing. The shade
    // entry is never cancelled by us. Preview never launches.
    val barFraction by animateFloatAsState(
        targetValue = (if (card.progress >= 0f) card.progress else 0.3f)
            .coerceIn(0f, 1f),
        animationSpec = tween(600, easing = FastOutSlowIn),
        label = "progressBar"
    )
    val ringColour = if (failed) Color(0xFFFF2D55)
        else Tokens.ProgressCyan
    CardShell(card, condensed) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    alertGradient(listOf(
                        Color(0xFF050505), Color(0xFF19110B),
                        Color(0xFF4B2D11)
                    ))
                )
            )
        )
        Row(
            Modifier.fillMaxSize()
                .then(
                    if (!card.isPreview) {
                        Modifier.noRippleClick(
                            if (complete && !failed) {
                                "progress_open_file"
                            } else "progress_open_app"
                        ) {
                            val id = if (complete && !failed) {
                                "progress_open_file"
                            } else "progress_open_app"
                            if (fireContentIntent(context, card, id)) {
                                IslandState.setExpanded(false)
                                if (complete && !failed) {
                                    IslandState.removeCard(card.id)
                                }
                            }
                        }
                    } else Modifier
                )
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // App icon, 50dp circle.
            if (card.iconBitmap != null) {
                Image(
                    card.iconBitmap.asImageBitmap(), null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(44.dp).clip(CircleShape)
                )
            } else {
                Box(
                    Modifier.size(44.dp).clip(CircleShape)
                        .background(alertFill(0.10f)),
                    contentAlignment = Alignment.Center
                ) { GlyphIcon(Glyph.DOWNLOAD, Color.White, 22.dp) }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    card.title, style = cardText(15f, FontWeight.Bold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                val subtitleText = when {
                    failed -> "Failed"
                    complete -> card.subtitle.ifBlank { "Complete" }
                    // v4.2.42 download detail: % · MB · ETA
                    // computed (toggle in Features).
                    Prefs.downloadDetail && card.percent in 0..99 ->
                        DownloadEtaLogic.detailText(
                            card.percent,
                            card.extra["progressCurrent"]
                                ?.toLongOrNull() ?: -1L,
                            card.extra["progressMax"]
                                ?.toLongOrNull() ?: -1L,
                            DownloadEtaTracker.etaSeconds(
                                card.id, card.percent)
                        )
                    else -> card.subtitle
                }
                if (subtitleText.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        subtitleText,
                        style = cardText(
                            12f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.75f),
                            tabular = true
                        ),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(10.dp))
                // Bar with end dot riding the front.
                Box(
                    Modifier.fillMaxWidth().height(10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(3.5.dp)
                            .clip(RoundedCornerShape(50))
                            .background(alertFill(0.16f))
                    ) {
                        Box(
                            Modifier.fillMaxWidth(barFraction)
                                .height(3.5.dp)
                                .clip(RoundedCornerShape(50))
                                .background(ringColour)
                        )
                    }
                    if (!complete && barFraction > 0f) {
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            Box(
                                Modifier.offset(
                                    x = (maxWidth - 10.dp) * barFraction
                                ).size(10.dp).clip(CircleShape)
                                    .background(ringColour)
                                    .border(2.dp, alertSolidWhite(), CircleShape)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
            // Ring 54dp + end dot; green check when complete.
            Box(contentAlignment = Alignment.Center) {
                CurlyRing(
                    progress = card.progress,
                    size = 48.dp,
                    strokeDp = 2.8f,
                    active = card.percent in 0..99,
                    color = ringColour,
                    endDot = true
                )
                when {
                    failed -> GlyphIcon(
                        Glyph.CLOSE, Color(0xFFFF2D55), 20.dp
                    )
                    complete -> AnimatedGlyphIcon(
                        Glyph.CHECK, Tokens.ProgressCheck, 24.dp,
                        animateIn = true
                    )
                }
            }
        }
    }
}

// ---------------- App uninstall (live alert) ----------------
@Composable
fun UninstallCard(card: CardData, condensed: Boolean) {
    CardShell(card, condensed, bg = Color.Black) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    alertGradient(listOf(
                        Color(0xFF1C0606), Color(0xFF120404),
                        Color(0xFF050505)
                    ))
                )
            )
        )
        Row(
            Modifier.fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            UninstallTrashIcon(sizeDp = if (condensed) 46 else 54)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    card.title,
                    style = cardText(17f, FontWeight.Bold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "Uninstalled",
                    style = cardText(
                        13.5f, FontWeight.Medium,
                        Color(0xFFFF8A80)
                    ),
                    maxLines = 1
                )
            }
        }
    }
}

// ---------------- Sports / cricket ----------------
/**
 * Two-column rebuild (study): team columns with flags split by a
 * divider, lead left-aligned in a 31dp row, 40dp button with a
 * blue border. Condensed keeps flag + score + LIVE.
 */
@Composable
fun SportsCard(card: CardData, condensed: Boolean) {
    val e = card.extra
    val sportsContext = LocalContext.current
    // Whole body tap opens the match (Nut Cracker), same as
    // the Open match button; preview only collapses.
    val openMatch: () -> Unit = {
        if (card.isPreview) IslandState.setExpanded(false)
        else {
            fireContentIntent(sportsContext, card, "sports_open_body")
            IslandState.setExpanded(false)
        }
    }
    CardShell(card, condensed) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(alertGradient(listOf(Color(0xFF071728), Color(0xFF02060D))))
            )
        )
        if (condensed) {
            Row(
                Modifier.fillMaxSize()
                    .noRippleClick("sports_open_body") { openMatch() }
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FlagCircle(e["flag1"] ?: "", 36.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    RollingTimeText(
                        text = e["score"] ?: card.title, fontSize = 22f
                    )
                    Text(
                        "${e["team1"] ?: ""} vs ${e["team2"] ?: ""}",
                        style = cardText(12.5f, FontWeight.Medium, Color.White.copy(alpha = 0.7f))
                    )
                }
                LiveChip(e["status"] ?: "LIVE")
            }
            return@CardShell
        }
        Column(
            Modifier.fillMaxSize()
                .noRippleClick("sports_open_body") { openMatch() }
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.TROPHY, Color(0xFFF5B301), 17.dp)
                Spacer(Modifier.width(7.dp))
                Text(
                    e["league"] ?: card.title,
                    style = cardText(12f, FontWeight.Bold),
                    modifier = Modifier.weight(1f), maxLines = 1
                )
                LiveChip(e["status"] ?: "LIVE")
                if (!e["session"].isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        e["session"]!!,
                        style = cardText(11f, FontWeight.Medium, Color.White.copy(alpha = 0.8f))
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            // Two team columns, flags, centre divider.
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    FlagCircle(e["flag1"] ?: "", 36.dp)
                    Spacer(Modifier.height(5.dp))
                    Text(
                        e["team1"] ?: "",
                        style = cardText(13f, FontWeight.Bold),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    RollingTimeText(
                        text = e["score"] ?: "", fontSize = 24f
                    )
                    Text(
                        e["overs"] ?: "",
                        style = cardText(
                            11f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.75f),
                            tabular = true
                        ),
                        maxLines = 1
                    )
                }
                Box(
                    Modifier.width(1.dp).height(84.dp)
                        .background(alertFill(0.14f))
                )
                Column(
                    Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    FlagCircle(e["flag2"] ?: "", 36.dp)
                    Spacer(Modifier.height(5.dp))
                    Text(
                        e["team2"] ?: "",
                        style = cardText(13f, FontWeight.Bold),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    RollingTimeText(
                        text = e["score2"] ?: "", fontSize = 24f
                    )
                    Text(
                        e["session"] ?: "",
                        style = cardText(
                            11f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.75f)
                        ),
                        maxLines = 1
                    )
                }
            }
            if (!e["lead"].isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                // Lead, left-aligned, 31dp row.
                Box(
                    Modifier.fillMaxWidth().height(31.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Tokens.CricketPanel)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        e["lead"]!!,
                        style = cardText(
                            13f, FontWeight.SemiBold,
                            Tokens.CricketAccent
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Start
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            // BATTERS / BOWLER two columns.
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1.3f)) {
                    Text(
                        "BATTERS",
                        style = cardText(10f, FontWeight.Bold, Color.White.copy(alpha = 0.55f))
                    )
                    Spacer(Modifier.height(3.dp))
                    (e["batters"] ?: "").lines()
                        .filter { it.isNotBlank() }.take(2).forEach {
                            Text(
                                it,
                                style = cardText(
                                    12.5f, FontWeight.Medium,
                                    tabular = true
                                ),
                                maxLines = 1
                            )
                        }
                }
                Box(
                    Modifier.width(1.dp).height(48.dp)
                        .background(alertFill(0.12f))
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "BOWLER",
                        style = cardText(10f, FontWeight.Bold, Color.White.copy(alpha = 0.55f))
                    )
                    Spacer(Modifier.height(3.dp))
                    (e["bowler"] ?: "").lines()
                        .filter { it.isNotBlank() }.take(2).forEach {
                            Text(
                                it,
                                style = cardText(
                                    12.5f, FontWeight.Medium,
                                    tabular = true
                                ),
                                maxLines = 1
                            )
                        }
                }
            }
            val timeline = (e["timeline"] ?: "").split("|")
                .filter { it.isNotBlank() }
            if (timeline.size > 1) {
                Spacer(Modifier.height(8.dp))
                val pos = (e["timelinePos"]?.toIntOrNull() ?: 0)
                    .coerceIn(0, timeline.lastIndex)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    timeline.forEachIndexed { i, label ->
                        Text(
                            label,
                            style = cardText(
                                10.5f,
                                if (i == pos) FontWeight.Bold
                                else FontWeight.Medium,
                                if (i == pos) Color.White
                                else Color.White.copy(alpha = 0.55f)
                            )
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Canvas(Modifier.fillMaxWidth().height(14.dp)) {
                    val step = size.width / (timeline.size - 1)
                    drawLine(
                        Color.White.copy(alpha = 0.25f),
                        Offset(6.dp.toPx(), size.height / 2),
                        Offset(size.width - 6.dp.toPx(), size.height / 2),
                        strokeWidth = 2.5.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round
                    )
                    drawLine(
                        Color(0xFF168BFF),
                        Offset(6.dp.toPx(), size.height / 2),
                        Offset(6.dp.toPx() + step * pos, size.height / 2),
                        strokeWidth = 2.5.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round
                    )
                    timeline.indices.forEach { i ->
                        val cx = 6.dp.toPx() + step * i
                        if (i == pos) {
                            drawCircle(Color.White, 5.5.dp.toPx(), Offset(cx, size.height / 2))
                            drawCircle(Color(0xFF168BFF), 3.5.dp.toPx(), Offset(cx, size.height / 2))
                        } else {
                            drawCircle(
                                Color.White.copy(alpha = 0.5f), 3.5.dp.toPx(),
                                Offset(cx, size.height / 2),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx())
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            // 40dp button, blue border. Consumes its own touch;
            // the rest of the body opens via sports_open_body.
            PillActionButton(
                "Open match",
                Modifier.fillMaxWidth().border(
                    1.5.dp, Color(0xFF168BFF), RoundedCornerShape(50)
                ),
                glyph = Glyph.NORTH_EAST, id = "sports_open",
                height = 40.dp, bg = Color(0xFF0A1A30)
            ) {
                if (card.isPreview) IslandState.setExpanded(false)
                else {
                    fireContentIntent(sportsContext, card, "sports_open")
                    IslandState.setExpanded(false)
                }
            }
        }
    }
}

@Composable
private fun LiveChip(status: String) {
    Row(
        Modifier.clip(RoundedCornerShape(50))
            .background(Color(0xFF168BFF).copy(alpha = 0.20f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PulsingDot(Tokens.CricketAccent, size = 6.dp, periodMs = 1600)
        Spacer(Modifier.width(5.dp))
        Text(status, style = cardText(10.5f, FontWeight.Bold, Tokens.CricketAccent))
    }
}

@Composable
private fun FlagCircle(code: String, size: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(Brush.verticalGradient(flagColors(code))),
        contentAlignment = Alignment.Center
    ) {
        Text(
            code.uppercase().take(3), color = Color.White,
            fontFamily = IslandFont,
            fontSize = if (code.length > 2) 11.sp else 13.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

// ---------------- Volume / Brightness ----------------

/**
 * Volume sheet, redesigned v4.2.32 part C (owner: ugly slider +
 * selector, laggy, taps 1-in-3, pill never leaves).
 *
 * - Apple-minimal: white segmented Ring|Vibrate|Mute with a
 *   sliding indicator, thick iOS-style fill slider, percent.
 *   No title/subtitle clutter, no rainbow recolour.
 * - Instant taps: segment selection is optimistic local state;
 *   AudioManager is written off-main once per tap, reconciled by
 *   the source's off-main reconcile / ringer broadcast.
 * - No drag churn: slider fraction is local state; writes are
 *   percent-quantised, coalesced 50ms latest-wins and applied
 *   off-main in VolumeSource; IslandState upserts on release
 *   (requested) and settle (truth) — never per move. Zero
 *   AudioManager/Shizuku IPC on tap or in composition: the
 *   silent gate reads the cached snapshot only.
 * - Always leaves: VolumeSource auto-hide (~2.6s after the last
 *   interaction, held while a finger is down) plus swipe-up
 *   dismiss. The swipe observer is Initial-pass and consumes
 *   nothing until the dismiss threshold crosses, and a drag
 *   starting on the slider can never dismiss (VolumeLogic).
 */
@Composable
fun VolumeCard(card: CardData) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    var fraction by remember(card.id) {
        androidx.compose.runtime.mutableFloatStateOf(
            card.progress.coerceIn(0f, 1f)
        )
    }
    var interacting by remember(card.id) { mutableStateOf(false) }
    val cardRinger = card.extra["ringer"]?.toIntOrNull()
        ?: VolumeLogic.MODE_NORMAL
    var ringer by remember(card.id) { mutableIntStateOf(cardRinger) }

    // External changes (hardware keys, ringer broadcast) sync in
    // only while the finger is off the controls, so they can
    // never fight a drag or an optimistic tap.
    val interactingNow by
        androidx.compose.runtime.rememberUpdatedState(interacting)
    LaunchedEffect(card.progress, cardRinger) {
        if (!interactingNow) {
            fraction = card.progress.coerceIn(0f, 1f)
            ringer = cardRinger
        }
    }
    androidx.compose.runtime.DisposableEffect(card.id) {
        onDispose {
            // Never leave the auto-hide hold wedged.
            if (VolumeSource.isInteracting()) {
                VolumeSource.endInteraction()
            }
        }
    }

    val percent = (fraction * 100f + 0.5f).toInt().coerceIn(0, 100)
    // Cached gate only: zero AudioManager/Shizuku IPC in
    // composition (refreshed off-main on open).
    val silentCapable = VolumeSource.cachedSilentCapable()

    fun selectMode(mode: Int) {
        VolumeSource.pokeAutoHide()
        if (mode == ringer) {
            // Re-tap still re-syncs with hardware truth
            // off-main (a failed write must not leave the
            // indicator lying).
            VolumeSource.refreshAsync(
                context, reconcileSheet = true, force = true)
            return
        }
        ringer = mode // optimistic: indicator moves this frame
        // Off-main apply; source reconciles the real mode.
        VolumeSource.setRingerMode(context, mode)
    }

    fun dismissSheet() {
        VolumeSource.cancelAutoHide()
        if (IslandState.state.value.sheet == CardType.VOLUME) {
            IslandState.collapseSheet()
        } else {
            IslandState.removeCard(card.id)
        }
    }

    // Swipe-up follow (dp, <= 0), read in the layer phase only.
    val swipeY = remember(card.id) { Animatable(0f) }

    CardShell(
        card, condensed = false,
        modifier = Modifier.graphicsLayer {
            translationY = swipeY.value.dp.toPx()
            alpha = (1f + swipeY.value / 160f).coerceIn(0.55f, 1f)
        }
    ) {
        Column(
            Modifier.fillMaxSize()
                .pointerInput(card.id) {
                    // Swipe-up dismiss observer: Initial pass,
                    // consumes nothing until the threshold
                    // crosses, so segment taps and slider drags
                    // are never eaten. Down on the slider band
                    // is guarded out entirely (VolumeLogic).
                    awaitPointerEventScope {
                        while (true) {
                            val downEvent = awaitPointerEvent(
                                androidx.compose.ui.input.pointer
                                    .PointerEventPass.Initial
                            )
                            val down = downEvent.changes.firstOrNull {
                                it.pressed && !it.previousPressed
                            } ?: continue
                            val downOnSlider =
                                VolumeLogic.downInSliderZone(
                                    down.position.y / this.density
                                )
                            var dismissed = false
                            var finished = false
                            while (!finished) {
                                val event = awaitPointerEvent(
                                    androidx.compose.ui.input.pointer
                                        .PointerEventPass.Initial
                                )
                                val change = event.changes
                                    .firstOrNull { it.id == down.id }
                                when {
                                    change == null -> finished = true
                                    change.changedUpOrCanceled() -> {
                                        if (dismissed) change.consume()
                                        else if (swipeY.value != 0f) {
                                            scope.launch {
                                                swipeY.animateTo(
                                                    0f,
                                                    spring(
                                                        dampingRatio = 0.85f,
                                                        stiffness = 520f
                                                    )
                                                )
                                            }
                                        }
                                        finished = true
                                    }
                                    !downOnSlider && !dismissed -> {
                                        val dx = (change.position.x -
                                            down.position.x) / this.density
                                        val dy = (change.position.y -
                                            down.position.y) / this.density
                                        when {
                                            VolumeLogic.swipeUpDismiss(
                                                dx, dy,
                                                downOnSlider = false
                                            ) -> {
                                                dismissed = true
                                                change.consume()
                                                Actions.haptic(context)
                                                dismissSheet()
                                            }
                                            dy < 0f &&
                                                kotlin.math.abs(dy) >
                                                kotlin.math.abs(dx) -> {
                                                val follow = VolumeLogic
                                                    .swipeFollowDp(dy)
                                                scope.launch {
                                                    swipeY.snapTo(follow)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp)
        ) {
            // Segmented Ring | Vibrate | Mute, sliding indicator.
            BoxWithConstraints(
                Modifier.fillMaxWidth().height(38.dp)
                    .clip(RoundedCornerShape(19.dp))
                    .background(alertFill(0.08f))
                    .padding(3.dp)
            ) {
                val segmentWidth = maxWidth / 3
                val selected = VolumeLogic.segmentIndexForMode(ringer)
                val indicatorX by animateFloatAsState(
                    targetValue = selected.toFloat(),
                    animationSpec = spring(
                        dampingRatio = 0.85f, stiffness = 520f
                    ),
                    label = "volumeSegment"
                )
                Box(
                    Modifier
                        .offset {
                            androidx.compose.ui.unit.IntOffset(
                                (indicatorX * segmentWidth.toPx()).toInt(),
                                0
                            )
                        }
                        .size(segmentWidth, 32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(alertSolidWhite())
                )
                Row(Modifier.fillMaxSize()) {
                    val labels = listOf("Ring", "Vibrate", "Mute")
                    val glyphs = listOf(
                        Glyph.VOLUME, Glyph.VIBRATE, Glyph.SILENT
                    )
                    VolumeLogic.SEGMENT_MODES.forEachIndexed { index, mode ->
                        val isSelected = mode == ringer
                        val enabled = mode != VolumeLogic.MODE_SILENT ||
                            silentCapable
                        val interaction = remember {
                            MutableInteractionSource()
                        }
                        val tint = when {
                            !enabled -> Color.White.copy(alpha = 0.30f)
                            isSelected -> Color.Black
                            else -> Color.White.copy(alpha = 0.62f)
                        }
                        Row(
                            Modifier.weight(1f).fillMaxSize()
                                .pressScale(interaction)
                                .then(
                                    if (enabled) Modifier.noRippleClick(
                                        "volume_mode_$mode", interaction
                                    ) { selectMode(mode) }
                                    else Modifier.clickable(
                                        interactionSource = interaction,
                                        indication = null
                                    ) {
                                        VolumeSource.pokeAutoHide()
                                        // Re-check the gate off-main
                                        // too: a just-granted DND
                                        // access enables Mute on
                                        // the next tap.
                                        VolumeSource.refreshAsync(
                                            context,
                                            reconcileSheet = true,
                                            force = true)
                                        VolumeSource.showSilentPopup(
                                            context)
                                    }
                                )
                                .semantics {
                                    contentDescription = labels[index]
                                },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            GlyphIcon(glyphs[index], tint, 17.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                labels[index],
                                style = cardText(
                                    13f, FontWeight.SemiBold, tint
                                ),
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            // Thick fill slider (iOS style) + percent.
            Row(
                Modifier.fillMaxWidth().height(34.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlyphIcon(
                    if (fraction <= 0.01f) Glyph.SILENT else Glyph.VOLUME,
                    Color.White.copy(alpha = 0.85f), 20.dp
                )
                Spacer(Modifier.width(10.dp))
                val trackHeightDp by animateFloatAsState(
                    targetValue = if (interacting) 30f else 26f,
                    animationSpec = tween(140, easing = FastOutSlowIn),
                    label = "volumeTrack"
                )
                BoxWithConstraints(
                    Modifier.weight(1f).fillMaxSize()
                        .semantics {
                            contentDescription = "Volume slider"
                        }
                        .pointerInput(card.id) {
                            // Claim on down, absolute position:
                            // the fill is under the finger from
                            // the first frame, every tap/drag
                            // registers, nothing else can steal it.
                            awaitPointerEventScope {
                                while (true) {
                                    val downEvent = awaitPointerEvent()
                                    val down = downEvent.changes
                                        .firstOrNull {
                                            it.pressed &&
                                                !it.previousPressed
                                        } ?: continue
                                    down.consume()
                                    interacting = true
                                    try {
                                        VolumeSource
                                            .beginInteraction(context)
                                        fun apply(
                                            x: Float, force: Boolean
                                        ) {
                                            try {
                                                val f = VolumeLogic
                                                    .fractionForX(
                                                        x,
                                                        size.width
                                                            .toFloat()
                                                    )
                                                fraction = f
                                                // Pure maths +
                                                // coalescer here;
                                                // write is off-main.
                                                VolumeSource.setFraction(
                                                    context, f, force
                                                )
                                            } catch (t: Throwable) {
                                                // A failed apply
                                                // must not kill the
                                                // pointer loop.
                                            }
                                        }
                                        apply(
                                            down.position.x,
                                            force = false)
                                        var finished = false
                                        while (!finished) {
                                            val event =
                                                awaitPointerEvent()
                                            val change = event.changes
                                                .firstOrNull {
                                                    it.id == down.id
                                                }
                                            when {
                                                change == null ->
                                                    finished = true
                                                change
                                                    .changedUpOrCanceled() -> {
                                                    change.consume()
                                                    // Cancel keeps last
                                                    // drag fraction, never
                                                    // bogus cancel coords.
                                                    apply(
                                                        fraction *
                                                            size.width,
                                                        force = true
                                                    )
                                                    finished = true
                                                }
                                                else -> {
                                                    change.consume()
                                                    apply(
                                                        change.position.x,
                                                        force = false
                                                    )
                                                }
                                            }
                                        }
                                        // Publish requested percent
                                        // from cache (zero IPC) so
                                        // the fill never snaps
                                        // back; settle verification
                                        // then displays the real
                                        // settled percent.
                                        try {
                                            IslandState.upsertCard(
                                                VolumeSource.card(
                                                    context,
                                                    percentOverride =
                                                        VolumeLogic
                                                            .percentForFraction(
                                                                fraction),
                                                    ringerOverride = ringer
                                                )
                                            )
                                        } catch (t: Throwable) {
                                        }
                                    } finally {
                                        interacting = false
                                        VolumeSource.endInteraction()
                                    }
                                }
                            }
                        }
                ) {
                    Box(
                        Modifier.fillMaxWidth()
                            .height(trackHeightDp.dp)
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(15.dp))
                            .background(
                                Color.White.copy(alpha = 0.14f)
                            )
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                                .fillMaxSize()
                                .clip(RoundedCornerShape(15.dp))
                                .background(alertSolidWhite())
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    "$percent%",
                    style = cardText(
                        15f, FontWeight.SemiBold, tabular = true
                    ),
                    modifier = Modifier.width(46.dp),
                    textAlign = TextAlign.End,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Brightness sheet, redesigned compact (88dp, was 104dp
 * title/subtitle/cluster over a thin wavy slider): sun that
 * fills with level + percent + one clean Auto toggle, thick
 * warm fill slider full width, no empty space. Local drag
 * state, deduped verified writes (BrightnessSource), card
 * published once on release with the readback percent,
 * auto-hide + swipe-up dismiss like the volume sheet
 * (slider-zone downs never dismiss).
 */
@Composable
fun BrightnessCard(card: CardData) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // Cached gate only: zero Settings/Shizuku IPC in
    // composition (refreshed off-main on open).
    val canControl = BrightnessLogic.canToggleAdaptive(
        BrightnessSource.cachedCanWrite())

    var fraction by remember(card.id) {
        androidx.compose.runtime.mutableFloatStateOf(
            card.progress.coerceIn(0f, 1f))
    }
    var adaptive by remember(card.id) { mutableStateOf(card.isOn) }
    var interacting by remember(card.id) { mutableStateOf(false) }

    LaunchedEffect(card.progress, card.isOn) {
        if (!interacting) {
            fraction = card.progress.coerceIn(0f, 1f)
            adaptive = card.isOn
        }
    }
    androidx.compose.runtime.DisposableEffect(card.id) {
        onDispose {
            if (BrightnessSource.isInteracting()) {
                BrightnessSource.endInteraction()
            }
        }
    }

    val percent = BrightnessLogic.percentForFraction(fraction)
    val swipeY = remember(card.id) { Animatable(0f) }

    fun dismissSheet() {
        BrightnessSource.cancelAutoHide()
        if (IslandState.state.value.sheet == CardType.BRIGHTNESS) {
            IslandState.collapseSheet()
        } else {
            IslandState.removeCard(card.id)
        }
    }

    CardShell(
        card, condensed = false,
        modifier = Modifier.graphicsLayer {
            translationY = swipeY.value.dp.toPx()
            alpha = (1f + swipeY.value / 160f).coerceIn(0.55f, 1f)
        }
    ) {
        Column(
            Modifier.fillMaxSize()
                .pointerInput(card.id) {
                    awaitPointerEventScope {
                        while (true) {
                            val downEvent = awaitPointerEvent(
                                PointerEventPass.Initial)
                            val down = downEvent.changes
                                .firstOrNull {
                                    it.pressed && !it.previousPressed
                                } ?: continue
                            val downOnSlider =
                                VolumeLogic.downInSliderZone(
                                    down.position.y / this.density,
                                    BrightnessLogic.CARD_HEIGHT_DP)
                            var dismissed = false
                            var finished = false
                            while (!finished) {
                                val event = awaitPointerEvent(
                                    PointerEventPass.Initial)
                                val change = event.changes
                                    .firstOrNull { it.id == down.id }
                                when {
                                    change == null -> finished = true
                                    change.changedUpOrCanceled() -> {
                                        if (dismissed) change.consume()
                                        else if (swipeY.value != 0f) {
                                            scope.launch {
                                                swipeY.animateTo(
                                                    0f,
                                                    spring(
                                                        dampingRatio = 0.85f,
                                                        stiffness = 520f))
                                            }
                                        }
                                        finished = true
                                    }
                                    !downOnSlider && !dismissed -> {
                                        val dx = (change.position.x -
                                            down.position.x) / this.density
                                        val dy = (change.position.y -
                                            down.position.y) / this.density
                                        when {
                                            VolumeLogic.swipeUpDismiss(
                                                dx, dy,
                                                downOnSlider = false) -> {
                                                dismissed = true
                                                change.consume()
                                                Actions.haptic(context)
                                                dismissSheet()
                                            }
                                            dy < 0f &&
                                                kotlin.math.abs(dy) >
                                                kotlin.math.abs(dx) -> {
                                                val follow = VolumeLogic
                                                    .swipeFollowDp(dy)
                                                scope.launch {
                                                    swipeY.snapTo(follow)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                .padding(start = 16.dp, end = 16.dp,
                    top = 10.dp, bottom = 10.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().height(30.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SunFillIcon(fraction, 26.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    "$percent%",
                    style = cardText(
                        17f, FontWeight.SemiBold, tabular = true),
                    maxLines = 1
                )
                Spacer(Modifier.weight(1f))
                // One clean Auto toggle: label + switch.
                val knobX by animateFloatAsState(
                    targetValue = if (adaptive) 1f else 0f,
                    animationSpec = spring(
                        dampingRatio = 0.85f, stiffness = 520f),
                    label = "brightnessAutoKnob")
                val trackColor by animateColorAsState(
                    targetValue = if (adaptive) {
                        Color(0xFFFFCC00)
                    } else Color.White.copy(alpha = 0.14f),
                    animationSpec = tween(200, easing = FastOutSlowIn),
                    label = "brightnessAutoTrack")
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .noRippleClick("brightness_auto") {
                            if (!canControl) {
                                BrightnessSource.showWritePopup(
                                    context)
                            } else {
                                val target = !adaptive
                                adaptive = target // optimistic
                                // Off-main write; readback
                                // truth reconciles the card.
                                BrightnessSource.setAdaptive(
                                    context, target)
                            }
                        }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .semantics {
                            contentDescription =
                                "Adaptive brightness"
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Auto",
                        style = cardText(
                            13f, FontWeight.SemiBold,
                            if (adaptive) Color(0xFFFFCC00)
                            else Color.White.copy(alpha = 0.62f)),
                        maxLines = 1
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(width = 44.dp, height = 26.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(
                                if (canControl) trackColor
                                else trackColor.copy(alpha = 0.35f))
                    ) {
                        Box(
                            Modifier
                                .offset {
                                    androidx.compose.ui.unit.IntOffset(
                                        (knobX * 18.dp.toPx()).toInt(),
                                        0)
                                }
                                .padding(2.dp)
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(alertSolidWhite())
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            val trackHeightDp by animateFloatAsState(
                targetValue = if (interacting) 30f else 26f,
                animationSpec = tween(140, easing = FastOutSlowIn),
                label = "brightnessTrack")
            BoxWithConstraints(
                Modifier.fillMaxWidth().height(30.dp)
                    .semantics {
                        contentDescription = "Brightness slider"
                    }
                    .pointerInput(card.id, canControl) {
                        awaitPointerEventScope {
                            while (true) {
                                val downEvent = awaitPointerEvent()
                                val down = downEvent.changes
                                    .firstOrNull {
                                        it.pressed &&
                                            !it.previousPressed
                                    } ?: continue
                                down.consume()
                                if (!canControl) {
                                    // No WRITE_SETTINGS: popup
                                    // route to the grant screen,
                                    // never a dead slider.
                                    BrightnessSource.pokeAutoHide()
                                    BrightnessSource.refreshAsync(
                                        context,
                                        reconcileSheet = true,
                                        force = true)
                                    BrightnessSource.showWritePopup(
                                        context)
                                    continue
                                }
                                interacting = true
                                try {
                                    BrightnessSource
                                        .beginInteraction(context)
                                    fun apply(
                                        x: Float, force: Boolean
                                    ) {
                                        try {
                                            val f = VolumeLogic
                                                .fractionForX(
                                                    x,
                                                    size.width.toFloat())
                                            fraction = f
                                            // Off-main coalesced
                                            // write; pure maths
                                            // on this thread.
                                            BrightnessSource
                                                .setFraction(
                                                    context, f, force)
                                        } catch (t: Throwable) {
                                            // Never kill the
                                            // pointer loop.
                                        }
                                    }
                                    apply(
                                        down.position.x, force = false)
                                    var finished = false
                                    while (!finished) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes
                                            .firstOrNull {
                                                it.id == down.id
                                            }
                                        when {
                                            change == null ->
                                                finished = true
                                            change
                                                .changedUpOrCanceled() -> {
                                                change.consume()
                                                apply(
                                                    change.position.x,
                                                    force = true)
                                                finished = true
                                            }
                                            else -> {
                                                change.consume()
                                                apply(
                                                    change.position.x,
                                                    force = false)
                                            }
                                        }
                                    }
                                    // Requested percent from
                                    // cache (no snap-back);
                                    // settle displays truth.
                                    try {
                                        IslandState.upsertCard(
                                            BrightnessSource.card(
                                                context,
                                                percentOverride =
                                                    VolumeLogic
                                                        .percentForFraction(
                                                            fraction),
                                                adaptiveOverride =
                                                    adaptive))
                                    } catch (t: Throwable) {
                                    }
                                } finally {
                                    interacting = false
                                    BrightnessSource.endInteraction()
                                }
                            }
                        }
                    }
            ) {
                Box(
                    Modifier.fillMaxWidth()
                        .height(trackHeightDp.dp)
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(15.dp))
                        .background(alertFill(0.14f))
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(fraction.coerceIn(0f, 1f))
                            .fillMaxSize()
                            .clip(RoundedCornerShape(15.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        Color(0xFFFF9F0A),
                                        Color(0xFFFFD60A)))
                                    .let {
                                        if (canControl) it
                                        else Brush.horizontalGradient(
                                            listOf(
                                                Color.White.copy(
                                                    alpha = 0.35f),
                                                Color.White.copy(
                                                    alpha = 0.35f)))
                                    })
                    )
                }
            }
        }
    }
}

/**
 * Sun that fills with level: amber pie sweep + rays that
 * lengthen and brighten as brightness rises.
 */
@Composable
private fun SunFillIcon(
    fraction: Float, size: androidx.compose.ui.unit.Dp
) {
    val fill by animateFloatAsState(
        targetValue = BrightnessLogic.sunFill(fraction),
        animationSpec = tween(120, easing = FastOutSlowIn),
        label = "sunFill")
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val c = androidx.compose.ui.geometry.Offset(w / 2f, w / 2f)
        val amber = Color(0xFFFFCC00)
        val rayAlpha = BrightnessLogic.sunRayAlpha(fill)
        val r0 = w * 0.34f
        val r1 = w * BrightnessLogic.sunRayOuter(fill)
        for (i in 0 until 8) {
            val a = i * Math.PI / 4.0
            drawLine(
                amber.copy(alpha = rayAlpha),
                androidx.compose.ui.geometry.Offset(
                    c.x + (r0 * kotlin.math.cos(a)).toFloat(),
                    c.y + (r0 * kotlin.math.sin(a)).toFloat()),
                androidx.compose.ui.geometry.Offset(
                    c.x + (r1 * kotlin.math.cos(a)).toFloat(),
                    c.y + (r1 * kotlin.math.sin(a)).toFloat()),
                strokeWidth = w * 0.09f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
        val discR = w * 0.26f
        drawCircle(
            Color.White.copy(alpha = 0.16f),
            radius = discR, center = c)
        if (fill > 0.01f) {
            drawArc(
                amber,
                startAngle = -90f,
                sweepAngle = 360f * fill,
                useCenter = true,
                topLeft = androidx.compose.ui.geometry.Offset(
                    c.x - discR, c.y - discR),
                size = androidx.compose.ui.geometry.Size(
                    discR * 2, discR * 2))
        }
        drawCircle(
            Color.White, radius = w * 0.055f, center = c)
    }
}

// ---------------- Gravl rest timer ----------------
/**
 * Pure-black rest card (study): lime hourglass disc, big live
 * countdown (00:45 preview), "Rest time" label, lime progress
 * bar. Tap opens the source app (preview: collapse to pill).
 */
@Composable
fun RestTimerCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    var tick by remember(card.id) { mutableLongStateOf(0L) }
    LaunchedEffect(card.id) {
        while (true) {
            delay(TickAlign.nextDelayMs(System.currentTimeMillis())); tick++
        }
    }
    val remainingMs = remember(card, tick) { liveAnchorMs(card) }
    val totalMs = card.extra["totalMs"]?.toLongOrNull()
        ?: (RestTimerLogic.PREVIEW_SECONDS * 1000)
    val fraction = if (totalMs > 0) {
        (remainingMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    CardShell(card, condensed, bg = Color.Black) {
        Row(
            Modifier.fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 12.dp)
                .noRippleClick("gravl_rest_open") {
                    if (card.isPreview) {
                        IslandState.setExpanded(false)
                    } else {
                        fireContentIntent(context, card, "gravl_rest_open")
                        IslandState.setExpanded(false)
                    }
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(if (condensed) 42.dp else 48.dp)
                    .clip(CircleShape)
                    .background(Tokens.WorkoutLime.copy(alpha = 0.16f))
                    .border(
                        1.5.dp, Tokens.WorkoutLime.copy(alpha = 0.55f),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    Glyph.HOURGLASS, Tokens.WorkoutLime,
                    if (condensed) 22.dp else 26.dp
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                RollingTimeText(
                    text = RestTimerLogic.format(remainingMs),
                    fontSize = if (condensed) 26f else 32f
                )
                Text(
                    card.labelText.ifBlank { RestTimerLogic.LABEL },
                    style = cardText(
                        13f, FontWeight.SemiBold, Tokens.WorkoutLime
                    ),
                    maxLines = 1, softWrap = false
                )
                if (!condensed) {
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier.fillMaxWidth().height(4.dp)
                            .clip(RoundedCornerShape(50))
                            .background(alertFill(0.14f))
                    ) {
                        Box(
                            Modifier.fillMaxWidth(fraction).height(4.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Tokens.WorkoutLime)
                        )
                    }
                }
            }
        }
    }
}

// ---------------- Notification + inline reply ----------------
// ---------------- Message / generic / call ----------------
/**
 * Pure-black message + call card (FIX425-MESSAGE-CALL §3-§6,
 * pure black per study 2026-12-15).
 * Real photo avatar + app badge, no chip row, full-width bubble,
 * dynamic height, real actions only. Call states incoming /
 * outgoing / ongoing / screening with live duration.
 */
private class NotifOption(
    val label: String,
    val glyph: Glyph?,
    val danger: Boolean = false,
    val archive: Boolean = false,
    val onClick: () -> Unit
)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun NotificationCard(cardIn: CardData, condensed: Boolean) {
    val context = LocalContext.current
    // Preview cycle for owner QA without real calls/messages.
    var previewIndex by remember(cardIn.id) { mutableIntStateOf(0) }
    LaunchedEffect(cardIn.isPreview) {
        if (!cardIn.isPreview ||
            cardIn.extra["previewCycle"] != "true"
        ) return@LaunchedEffect
        while (true) {
            delay(2_800)
            previewIndex = (previewIndex + 1) % 8
        }
    }
    val card = if (cardIn.isPreview &&
        cardIn.extra["previewCycle"] == "true"
    ) {
        when (previewIndex) {
            1 -> cardIn.copy(
                title = "Family", subtitle = "Bhaiya: haan, aa raha hu",
                body = "", extra = cardIn.extra + mapOf(
                    "msgCount" to "3",
                    "msgLines" to "Mummy: khana kha liya?\n" +
                        "Bhaiya: haan, aa raha hu",
                    "call" to "false"
                )
            )
            2 -> cardIn.copy(
                title = "Sam Beckman", subtitle = "",
                extra = cardIn.extra + mapOf(
                    "call" to "true", "callState" to "incoming",
                    "msgCount" to "0", "msgLines" to ""
                )
            )
            3 -> cardIn.copy(
                title = "Sam Beckman", subtitle = "Calling…",
                extra = cardIn.extra + mapOf(
                    "call" to "true", "callState" to "outgoing",
                    "msgCount" to "0", "msgLines" to ""
                )
            )
            4 -> cardIn.copy(
                title = "Sam Beckman", subtitle = "",
                extra = cardIn.extra + mapOf(
                    "call" to "true", "callState" to "ongoing",
                    "callStartElapsedMs" to
                        (android.os.SystemClock.elapsedRealtime() - 267_000)
                            .toString(),
                    "msgCount" to "0", "msgLines" to ""
                )
            )
            5 -> cardIn.copy(
                // Group with reply: both rows, 260dp cap.
                title = "Family", subtitle = "",
                body = "",
                extra = cardIn.extra + mapOf(
                    "msgCount" to "7",
                    "msgLines" to "Mummy: khana kha liya beta, " +
                        "ghar kab aa raha hai tu\n" +
                        "Bhaiya: haan, aa raha hu, thodi der me " +
                        "pahunch jaunga pakka",
                    "call" to "false"
                )
            )
            6 -> cardIn.copy(
                // Business, actions only: consistent action row,
                // no fake reply field.
                title = "Store Updates",
                subtitle = "Your order is out for delivery",
                body = "Your order is out for delivery and will " +
                    "arrive today. Track it in the app.",
                actions = listOf(CardAction("read", "Mark as read")),
                extra = cardIn.extra + mapOf(
                    "msgCount" to "1", "msgLines" to "",
                    "call" to "false"
                )
            )
            7 -> cardIn.copy(
                // Long bubble, both rows: bubble caps, bar full.
                title = "Sam Beckman",
                subtitle = "",
                body = "This is a very long message that keeps " +
                    "going and going so the bubble must cap at two " +
                    "lines while the reply bar stays full height " +
                    "and never clips to a sliver again.",
                extra = cardIn.extra + mapOf(
                    "msgCount" to "1", "msgLines" to "",
                    "call" to "false"
                )
            )
            else -> cardIn
        }
    } else cardIn

    val isCall = card.extra["call"] == "true"
    val rawCallState = card.extra["callState"] ?: "ongoing"
    val accent = card.accent
    val accentLight = accentLightOf(accent)
    // One layout plan for height + render (FIX426-A §4.1).
    val selection = replySelectionFor(card)
    val plan = replyPlanFor(card, condensed)
    val replyAction = selection.replyIndex?.let { card.actions[it] }
    val otherActions = selection.secondaryIndices.map { card.actions[it] }
    fun actionOf(kind: ActionMatch.Kind): CardAction? =
        card.actions.firstOrNull {
            ActionMatch.classify(it.label, it.semanticAction, it.iconName) ==
                kind
        }
    val callUi by CallControlHub.state.collectAsState()
    // Optimistic call state (answer -> ongoing, end -> ending)
    // shows instantly; system repost confirms or failure reverts.
    val callState = if (isCall &&
        callUi.optimisticCardId == card.id &&
        callUi.optimisticCallState != null
    ) {
        callUi.optimisticCallState!!
    } else {
        rawCallState
    }
    // 30s time tick + 500ms call duration tick.
    var tick by remember(card.id) { mutableLongStateOf(0L) }
    LaunchedEffect(card.id, isCall, callState) {
        while (true) {
            delay(
                if (isCall) {
                    TickAlign.nextDelayMs(System.currentTimeMillis())
                } else 30_000
            )
            tick++
        }
    }
    // Gate and display share one event clock (FIX426-A §5.2).
    val eventMs = card.extra["eventTimeMs"]?.toLongOrNull()
        ?.takeIf { it > 0 }
        ?: card.extra["whenMs"]?.toLongOrNull()?.takeIf { it > 0 }
        ?: card.extra["postTime"]?.toLongOrNull() ?: 0L
    val timeLabel = remember(eventMs, tick) {
        MessageCallLogic.timeLabel(eventMs, System.currentTimeMillis())
    }
    val msgCount = card.extra["msgCount"]?.toIntOrNull() ?: 0
    val meta = when {
        isCall -> when (callState) {
            "ending" -> "Ending…"
            "incoming" -> "Incoming call · ${card.appName}"
            "screening" -> "Screening call · ${card.appName}"
            "outgoing" -> card.subtitle.ifBlank { "Calling…" }
            else -> card.appName +
                (if (callUi.routeLabel.isNotBlank()) {
                    " · ${callUi.routeLabel}"
                } else "") +
                (if (callUi.companionHolding) " · On hold" else "") +
                (if (callUi.micMuted) " · Muted" else "")
        }
        msgCount >= 2 ->
            "${card.appName} · $msgCount new · $timeLabel"
        else -> "${card.appName} · $timeLabel"
    }
    fun openApp() {
        if (card.isPreview) IslandState.setExpanded(false)
        else {
            fireContentIntent(context, card, "notif_open")
            IslandState.setExpanded(false)
        }
    }
    // v4.2.25: clean card, long-press reveals actions.
    // Opt Fix 7: collect only this card's three flags, not the
    // whole state (media ticks recomposed every message card).
    val cardFlags by remember(card.id) {
        IslandState.state.map {
            Triple(
                card.id in it.actionsRevealedIds,
                card.id in it.expandedMessageIds,
                card.id in it.replyOpenIds
            )
        }.distinctUntilChanged()
    }.collectAsState(
        initial = IslandState.state.value.let {
            Triple(
                card.id in it.actionsRevealedIds,
                card.id in it.expandedMessageIds,
                card.id in it.replyOpenIds
            )
        }
    )
    val actionsRevealed = cardFlags.first
    val hasNotifActions = !isCall &&
        (otherActions.isNotEmpty() || replyAction != null)
    fun revealActions() {
        if (!hasNotifActions) return
        Actions.haptic(context)
        IslandState.setActionsRevealed(card.id, true)
    }
    fun cardTap() {
        // Tap elsewhere collapses revealed options first.
        if (actionsRevealed) {
            IslandState.setActionsRevealed(card.id, false)
        } else openApp()
    }

    // Pure black shell (study): no tint/glow gradient.
    // Whole expanded card body tappable (v4.2.43 gate):
    // header/bubble already opened the app, dead zones
    // (padding, empty area) did not. Child controls
    // consume their own touches before this fires.
    val bodySource = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxWidth()
            .height(cardHeightDp(card, condensed).dp)
            .clip(RoundedCornerShape(Tokens.CARD_RADIUS_DP.dp))
            .combinedClickable(
                interactionSource = bodySource,
                indication = null,
                onClick = {
                    if (condensed) openApp() else cardTap()
                },
                onLongClick = {
                    if (!condensed) revealActions()
                }
            )
            .background(alertBg(Color.Black))
            .border(
                1.dp, pureBlackInnerBorder(0.09f),
                RoundedCornerShape(Tokens.CARD_RADIUS_DP.dp)
            )
    ) {
        if (condensed) {
            Row(
                Modifier.fillMaxSize()
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .noRippleClick("notif_open") { openApp() },
                verticalAlignment = Alignment.CenterVertically
            ) {
                AvatarBadge(card, 36.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        card.title,
                        style = cardText(15f, FontWeight.Bold),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    val preview = when {
                        isCall && callState == "ongoing" -> {
                            val anchor = card.extra["callStartElapsedMs"]
                                ?.toLongOrNull()
                                ?: android.os.SystemClock.elapsedRealtime()
                            ElapsedAnchorLogic.formatCard(
                                (android.os.SystemClock.elapsedRealtime() -
                                    anchor).coerceAtLeast(0)
                            ) + (if (callUi.micMuted) " · Muted" else "") +
                                (if (callUi.companionHolding) {
                                    " · On hold"
                                } else "")
                        }
                        isCall -> meta
                        else -> card.body.ifBlank { card.subtitle }
                    }
                    if (preview.isNotBlank()) {
                        Text(
                            preview,
                            style = cardText(
                                13f, FontWeight.Medium,
                                Color.White.copy(alpha = 0.80f)
                            ),
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text(
                    timeLabel,
                    style = cardText(
                        11.5f, FontWeight.Medium,
                        Color.White.copy(alpha = 0.55f), tabular = true
                    )
                )
            }
            return@Box
        }

        Column(
            Modifier.fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Header: avatar + name/meta, ghost chevron top-right.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f)
                        .combinedClickable(
                            onClick = { cardTap() },
                            onLongClick = { revealActions() }
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AvatarBadge(
                        card,
                        size = when {
                            isCall && callState == "incoming" -> 52.dp
                            isCall && callState == "ongoing" -> 52.dp
                            isCall -> 48.dp
                            else -> 44.dp
                        },
                        pulseRing = isCall && callState == "incoming"
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            card.title,
                            style = cardText(
                                if (isCall) 18f else 16f,
                                FontWeight.Bold
                            ).copy(letterSpacing = (-0.2).sp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isCall && callState in
                                setOf("incoming", "ongoing", "screening")
                            ) {
                                PulsingDot(
                                    Color(0xFF34C759), size = 7.dp,
                                    periodMs = 1_600,
                                    active = callState == "incoming"
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            if (isCall && callState == "ongoing") {
                                val anchor = card.extra[
                                    "callStartElapsedMs"
                                ]?.toLongOrNull()
                                    ?: android.os.SystemClock
                                        .elapsedRealtime()
                                val duration = remember(anchor, tick) {
                                    ElapsedAnchorLogic.formatCard(
                                        (android.os.SystemClock
                                            .elapsedRealtime() - anchor)
                                            .coerceAtLeast(0)
                                    )
                                }
                                RollingTimeText(duration, fontSize = 15f)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "· ${card.appName}",
                                    style = cardText(
                                        12f, FontWeight.Medium, accentLight
                                    ),
                                    maxLines = 1
                                )
                            } else if (isCall && callState == "outgoing") {
                                val dots = ".".repeat(
                                    ((tick % 3) + 1).toInt()
                                )
                                Text(
                                    if (meta.contains("Dialling") ||
                                        meta.contains("Dialing")
                                    ) meta else "Calling$dots",
                                    style = cardText(
                                        12f, FontWeight.Medium, accentLight
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            } else {
                                Text(
                                    meta,
                                    style = cardText(
                                        12f, FontWeight.Medium, accentLight
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                Box(
                    Modifier.size(28.dp).clip(CircleShape)
                        .background(alertFill(0.08f))
                        .noRippleClick("notif_collapse") {
                            IslandState.setExpanded(false)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    ChevronUpGlyph(Color.White.copy(alpha = 0.8f), 15.dp)
                }
            }

            if (isCall) {
                Spacer(Modifier.height(10.dp))
                // Call controls (FIX426-B §5): real routes only,
                // state read back, pending freezes the circle.
                val pkgClass = CallControlLogic.pkgClass(card.packageName)
                val modeInCall = callUi.mode ==
                    android.media.AudioManager.MODE_IN_CALL ||
                    callUi.mode ==
                    android.media.AudioManager.MODE_IN_COMMUNICATION
                fun routesFor(
                    control: CallControlLogic.Control,
                    kinds: Set<ActionMatch.Kind>
                ): List<String> = CallControlLogic.routes(
                    control = control, pkgClass = pkgClass,
                    state = callState,
                    hasNotifAction = card.actions.any {
                        ActionMatch.classify(
                            it.label, it.semanticAction, it.iconName
                        ) in kinds
                    },
                    companionBound = callUi.companionBound,
                    companionCapHold = callUi.companionCapHold,
                    answerPermGranted = callUi.answerPermGranted,
                    shizukuReady = callUi.shizukuReady,
                    audioModeInCall = modeInCall || card.isPreview,
                    audioMode = callUi.mode,
                    a11yBound = ExpressiveIslandAccessibilityService
                        .isBound() || card.isPreview
                )
                fun visible(control: CallControlLogic.Control,
                    kinds: Set<ActionMatch.Kind>): Boolean =
                    control !in callUi.dead &&
                        (card.isPreview || routesFor(control, kinds)
                            .isNotEmpty())
                when (callState) {
                    "ending" -> {
                        Box(
                            Modifier.fillMaxWidth().height(48.dp)
                                .clip(RoundedCornerShape(50))
                                .background(
                                    Color.White.copy(alpha = 0.10f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "Ending…",
                                style = cardText(
                                    16f, FontWeight.Bold,
                                    Color.White.copy(alpha = 0.85f)
                                )
                            )
                        }
                    }
                    "incoming", "screening" -> {
                        val preMute = actionOf(ActionMatch.Kind.MUTE)
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement =
                                Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (preMute != null) {
                                CallControlCircle(
                                    label = "Mute", active = false,
                                    pending = CallControlLogic.Control.MUTE in
                                        callUi.pending,
                                    size = 48.dp, showLabel = false
                                ) {
                                    CallControlHub.tap(
                                        context, card,
                                        CallControlLogic.Control.MUTE
                                    )
                                }
                            }
                            CallGradientButton(
                                "Decline", Modifier.weight(1f),
                                MsgTokens.Decline,
                                MsgTokens.DeclineDark, endGlyph = true
                            ) {
                                CallControlHub.tap(
                                    context, card,
                                    CallControlLogic.Control.DECLINE
                                )
                            }
                            if (actionOf(ActionMatch.Kind.VIDEO) != null) {
                                val videoInteraction = remember {
                                    MutableInteractionSource()
                                }
                                Box(
                                    Modifier.size(52.dp)
                                        .pressScale(videoInteraction)
                                        .clip(CircleShape)
                                        .background(
                                            Color.White.copy(alpha = 0.10f)
                                        )
                                        .border(
                                            1.dp,
                                            pureBlackInnerBorder(0.14f),
                                            CircleShape
                                        )
                                        .noRippleClick(
                                            "call_video", videoInteraction
                                        ) {
                                            CallControlHub.tap(
                                                context, card,
                                                CallControlLogic.Control.VIDEO
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    VideoGlyph(Color.White, 24.dp)
                                }
                            }
                            CallGradientButton(
                                "Answer", Modifier.weight(1f),
                                MsgTokens.Answer,
                                MsgTokens.AnswerDark, endGlyph = false
                            ) {
                                CallControlHub.tap(
                                    context, card,
                                    CallControlLogic.Control.ANSWER
                                )
                            }
                        }
                    }
                    "outgoing" -> {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement =
                                Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (visible(
                                    CallControlLogic.Control.MUTE,
                                    setOf(
                                        ActionMatch.Kind.MUTE,
                                        ActionMatch.Kind.UNMUTE
                                    )
                                )
                            ) {
                                CallControlCircle(
                                    label = if (callUi.micMuted) {
                                        "Muted"
                                    } else "Mute",
                                    active = callUi.micMuted,
                                    pending = CallControlLogic.Control.MUTE in
                                        callUi.pending,
                                    size = 48.dp, showLabel = false
                                ) {
                                    CallControlHub.tap(
                                        context, card,
                                        CallControlLogic.Control.MUTE
                                    )
                                }
                            }
                            if (visible(
                                    CallControlLogic.Control.SPEAKER,
                                    setOf(ActionMatch.Kind.SPEAKER)
                                )
                            ) {
                                CallControlCircle(
                                    label = "Speaker",
                                    active = callUi.speakerOn,
                                    pending =
                                        CallControlLogic.Control.SPEAKER in
                                            callUi.pending,
                                    size = 48.dp, showLabel = false
                                ) {
                                    CallControlHub.tap(
                                        context, card,
                                        CallControlLogic.Control.SPEAKER
                                    )
                                }
                            }
                            CallGradientButton(
                                "End", Modifier.weight(1f),
                                MsgTokens.Decline,
                                MsgTokens.DeclineDark,
                                endGlyph = true, height = 50.dp
                            ) {
                                CallControlHub.tap(
                                    context, card,
                                    CallControlLogic.Control.END
                                )
                            }
                        }
                    }
                    else -> { // ongoing: Mute, Speaker, Hold?, End
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement =
                                Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (visible(
                                    CallControlLogic.Control.MUTE,
                                    setOf(
                                        ActionMatch.Kind.MUTE,
                                        ActionMatch.Kind.UNMUTE
                                    )
                                )
                            ) {
                                CallControlCircle(
                                    label = if (callUi.micMuted) {
                                        "Muted"
                                    } else "Mute",
                                    active = callUi.micMuted,
                                    pending = CallControlLogic.Control.MUTE in
                                        callUi.pending
                                ) {
                                    CallControlHub.tap(
                                        context, card,
                                        CallControlLogic.Control.MUTE
                                    )
                                }
                            }
                            if (visible(
                                    CallControlLogic.Control.SPEAKER,
                                    setOf(ActionMatch.Kind.SPEAKER)
                                )
                            ) {
                                CallControlCircle(
                                    label = "Speaker",
                                    active = callUi.speakerOn,
                                    pending =
                                        CallControlLogic.Control.SPEAKER in
                                            callUi.pending
                                ) {
                                    CallControlHub.tap(
                                        context, card,
                                        CallControlLogic.Control.SPEAKER
                                    )
                                }
                            }
                            if (visible(
                                    CallControlLogic.Control.HOLD,
                                    setOf(ActionMatch.Kind.HOLD)
                                ) && (card.isPreview ||
                                    CallControlLogic.holdVisible(
                                        pkgClass, callState,
                                        callUi.companionCapHold,
                                        actionOf(ActionMatch.Kind.HOLD) !=
                                            null
                                    ))
                            ) {
                                CallControlCircle(
                                    label = if (callUi.companionHolding ||
                                        card.extra["notifHolding"] ==
                                        "true"
                                    ) {
                                        "Resume"
                                    } else "Hold",
                                    active = callUi.companionHolding ||
                                        card.extra["notifHolding"] ==
                                        "true",
                                    pending = CallControlLogic.Control.HOLD in
                                        callUi.pending
                                ) {
                                    CallControlHub.tap(
                                        context, card,
                                        CallControlLogic.Control.HOLD
                                    )
                                }
                            }
                            CallGradientButton(
                                "End", Modifier.weight(1f),
                                MsgTokens.Decline,
                                MsgTokens.DeclineDark,
                                endGlyph = true, height = 52.dp
                            ) {
                                CallControlHub.tap(
                                    context, card,
                                    CallControlLogic.Control.END
                                )
                            }
                        }
                    }
                }
                return@Column
            }

            // Message bubble: weight-shrink so bottom rows can
            // never clip (FIX426-A §4.1 anti-clip invariant).
            val grouped = card.extra["msgLines"]
                ?.takeIf { it.isNotBlank() }
            val bubbleText = grouped ?: card.body.ifBlank { card.subtitle }
            if (bubbleText.isNotBlank() && plan.bubbleMaxLines > 0) {
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.fillMaxWidth()
                        .combinedClickable(
                            onClick = { cardTap() },
                            onLongClick = { revealActions() }
                        )
                        // Swipe down = full message, up = fold.
                        .pointerInput(card.id) {
                            var acc = 0f
                            detectVerticalDragGestures(
                                onDragStart = { acc = 0f },
                                onVerticalDrag = { change, dragAmount ->
                                    acc += dragAmount
                                    val threshold = 40.dp.toPx()
                                    val expandedNow = card.id in
                                        IslandState.state.value
                                            .expandedMessageIds
                                    when {
                                        acc > threshold && !expandedNow -> {
                                            change.consume()
                                            IslandState
                                                .toggleMessageExpanded(card.id)
                                            acc = 0f
                                        }
                                        acc < -threshold && expandedNow -> {
                                            change.consume()
                                            IslandState
                                                .toggleMessageExpanded(card.id)
                                            acc = 0f
                                        }
                                    }
                                }
                            )
                        }
                        .padding(start = 56.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
                ) {
                    if (grouped != null) {
                        Column {
                            (if (card.id in IslandState.state.value
                                .expandedMessageIds
                            ) grouped.split("\n")
                            else grouped.split("\n").takeLast(2)
                            ).forEach { line ->
                                val sender = line.substringBefore(
                                    ": ", ""
                                )
                                val rest = if (sender.isNotBlank()) {
                                    line.substringAfter(": ")
                                } else line
                                Text(
                                    buildAnnotatedString {
                                        if (sender.isNotBlank()) {
                                            withStyle(
                                                SpanStyle(
                                                    color = accentLight,
                                                    fontWeight =
                                                        FontWeight.SemiBold
                                                )
                                            ) { append("$sender: ") }
                                        }
                                        append(rest)
                                    },
                                    style = cardText(
                                        14f, FontWeight.Medium,
                                        Color.White.copy(alpha = 0.96f)
                                    ).copy(lineHeight = 19.sp),
                                    maxLines = plan.bubbleEntryMaxLines,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    } else {
                        Text(
                            bubbleText,
                            style = cardText(
                                14f, FontWeight.Medium,
                                Color.White.copy(alpha = 0.96f)
                            ).copy(lineHeight = 19.sp),
                            maxLines = plan.bubbleMaxLines,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else if (bubbleText.isNotBlank()) {
                Spacer(Modifier.weight(1f))
            }

            // Chevron / hint row (v4.2.25): chevron or swipe
            // down expands full message; dots hint long-press.
            val groupedEntries = grouped?.split("\n") ?: emptyList()
            val canExpandMsg = ReplyLayoutLogic.canExpand(
                groupedEntries, bubbleText
            ) && plan.bubbleMaxLines > 0
            if (canExpandMsg) {
                val expandedMsg = cardFlags.second
                val chevSpec = AnimPresetLogic.specs(
                    AnimPresetLogic.fromName(Prefs.animationPreset)
                ).chevron
                val chevRotation by animateFloatAsState(
                    if (expandedMsg) 180f else 0f,
                    spring(
                        dampingRatio = chevSpec.damping,
                        stiffness = chevSpec.stiffness
                    ),
                    label = "msgChevron"
                )
                Box(
                    Modifier.fillMaxWidth().height(20.dp).padding(end = 8.dp)
                        .noRippleClick("msg_expand") {
                            IslandState.toggleMessageExpanded(card.id)
                        },
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Box(
                        Modifier.graphicsLayer {
                            rotationZ = chevRotation
                        }
                    ) {
                        GlyphIcon(
                            Glyph.CHEVRON_DOWN,
                            Color.White.copy(alpha = 0.65f), 20.dp
                        )
                    }
                }
            } else if (hasNotifActions && !actionsRevealed &&
                bubbleText.isNotBlank() && !plan.showReplyBar
            ) {
                // Subtle long-press hint: three dots.
                Row(
                    Modifier.fillMaxWidth().height(14.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(3) {
                        Box(
                            Modifier.padding(horizontal = 2.dp)
                                .size(4.dp).clip(CircleShape)
                                .background(
                                    Color.White.copy(alpha = 0.28f)
                                )
                        )
                    }
                }
            }

            if (plan.showActionRow) {
                Spacer(Modifier.height(8.dp))
                // Long-press options (v4.2.25): glassy icon+label
                // pills, staggered spring pop-in, Apple style.
                val options = buildList {
                    if (replyAction != null && !plan.showChoiceRow) {
                        add(NotifOption("Reply", Glyph.REPLY) {
                            IslandState.toggleReplyOpen(card.id)
                        })
                    }
                    otherActions.forEach { action ->
                        val kind = ActionMatch.classify(
                            action.label, action.semanticAction,
                            action.iconName
                        )
                        add(
                            NotifOption(
                                action.label,
                                when (kind) {
                                    ActionMatch.Kind.READ -> Glyph.CHECK
                                    ActionMatch.Kind.MUTE,
                                    ActionMatch.Kind.UNMUTE -> Glyph.MUTE
                                    ActionMatch.Kind.REPLY -> Glyph.REPLY
                                    ActionMatch.Kind.DELETE -> Glyph.CLOSE
                                    else -> null
                                },
                                danger = kind ==
                                    ActionMatch.Kind.DELETE,
                                archive = kind ==
                                    ActionMatch.Kind.ARCHIVE
                            ) {
                                IslandState.setActionsRevealed(
                                    card.id, false
                                )
                                if (card.isPreview) {
                                    IslandState.removeCard(card.id)
                                } else {
                                    fireAction(context, action, card.id)
                                }
                            }
                        )
                    }
                    if (bubbleText.isNotBlank()) {
                        add(NotifOption("Copy", null) {
                            IslandState.setActionsRevealed(card.id, false)
                            val clipboard = context.getSystemService(
                                android.content.ClipboardManager::class.java
                            )
                            clipboard?.setPrimaryClip(
                                android.content.ClipData.newPlainText(
                                    "message", bubbleText
                                )
                            )
                            Toast.makeText(
                                context, "Copied", Toast.LENGTH_SHORT
                            ).show()
                        })
                    }
                }
                Row(
                    Modifier.fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 56.dp, end = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    options.forEachIndexed { index, option ->
                        val pop = remember(card.id, option.label) {
                            Animatable(0f)
                        }
                        LaunchedEffect(card.id, option.label) {
                            val presetSpecs = AnimPresetLogic.specs(
                                AnimPresetLogic.fromName(
                                    Prefs.animationPreset
                                )
                            )
                            delay(index * presetSpecs.popStaggerMs)
                            pop.animateTo(
                                1f,
                                spring(
                                    dampingRatio = presetSpecs
                                        .longPressPop.damping,
                                    stiffness = presetSpecs
                                        .longPressPop.stiffness
                                )
                            )
                        }
                        val interaction = remember(option.label) {
                            MutableInteractionSource()
                        }
                        val tint = if (option.danger) {
                            Color(0xFFFF6B61)
                        } else accentLight
                        Row(
                            Modifier.height(44.dp)
                                .graphicsLayer {
                                    val v = pop.value
                                    alpha = v.coerceIn(0f, 1f)
                                    scaleX = 0.6f + 0.4f * v
                                    scaleY = 0.6f + 0.4f * v
                                    translationY = (1f - v) * 36f
                                }
                                .pressScale(interaction)
                                .clip(RoundedCornerShape(22.dp))
                                .background(
                                    Color.White.copy(alpha = 0.10f)
                                )
                                .border(
                                    1.dp,
                                    pureBlackInnerBorder(0.18f),
                                    RoundedCornerShape(22.dp)
                                )
                                .semantics {
                                    contentDescription = option.label
                                }
                                .noRippleClick(
                                    "notif_option", interaction
                                ) { option.onClick() }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (option.archive) {
                                ArchiveGlyph(tint, 18.dp)
                                Spacer(Modifier.width(6.dp))
                            } else if (option.glyph != null) {
                                GlyphIcon(option.glyph, tint, 18.dp)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                option.label,
                                style = cardText(
                                    13.5f, FontWeight.SemiBold,
                                    Color.White
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            if (plan.showChoiceRow && replyAction != null) {
                // Choice-only RemoteInput: real choice pills,
                // never a fake typing field (FIX426-A §4.4).
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    replyAction.remoteInputChoices.take(3)
                        .forEach { choice ->
                            val choiceInteraction = remember(choice) {
                                MutableInteractionSource()
                            }
                            val choiceBg by animateColorAsState(
                                accent.copy(alpha = 0.15f),
                                tween(240, easing = FastOutSlowIn),
                                label = "choicePillBg"
                            )
                            val choiceBorder by animateColorAsState(
                                accent.copy(alpha = 0.35f),
                                tween(240, easing = FastOutSlowIn),
                                label = "choicePillBorder"
                            )
                            Row(
                                Modifier.height(40.dp).weight(1f)
                                    .pressScale(choiceInteraction)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(choiceBg)
                                    .border(
                                        1.dp, choiceBorder,
                                        RoundedCornerShape(22.dp)
                                    )
                                    .noRippleClick(
                                        "reply_choice", choiceInteraction
                                    ) {
                                        if (card.isPreview) {
                                            IslandState.removeCard(card.id)
                                        } else if (!sendReply(
                                                context, replyAction,
                                                choice, card.id
                                            )
                                        ) {
                                            ImportantPopupHub.show(
                                                context, "reply_failed",
                                                "Reply could not be sent",
                                                "Open the app and send it there.")
                                        }
                                    }
                                    .padding(horizontal = 16.dp),
                                verticalAlignment =
                                    Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    choice,
                                    style = cardText(
                                        13.5f, FontWeight.SemiBold,
                                        accentLight
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                }
            }

            if (plan.showReplyBar && replyAction != null) {
                Spacer(Modifier.height(8.dp))
                InlineReplyField(card, replyAction)
            }
        }
    }
}

@Composable
private fun CallGradientButton(
    label: String,
    modifier: Modifier,
    top: Color,
    bottom: Color,
    endGlyph: Boolean,
    height: androidx.compose.ui.unit.Dp = 52.dp,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val topColour by animateColorAsState(
        top, tween(240, easing = FastOutSlowIn), label = "callBtnTop"
    )
    val bottomColour by animateColorAsState(
        bottom, tween(240, easing = FastOutSlowIn),
        label = "callBtnBottom"
    )
    Box(
        modifier.height(height)
            .pressScale(interaction, pressedScale = 0.97f)
            .clip(RoundedCornerShape(50))
            .background(
                Brush.verticalGradient(listOf(topColour, bottomColour))
            )
            .noRippleClick(
                "call_${label.lowercase()}", interaction
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = label to endGlyph,
            transitionSpec = {
                fadeIn(tween(180, easing = FastOutSlowIn)) togetherWith
                    fadeOut(tween(120, easing = FastOutSlowIn))
            },
            label = "callBtnContent"
        ) { (text, end) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (end) CallEndGlyph(Color.White, 20.dp)
                else GlyphIcon(Glyph.CALL, Color.White, 20.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text,
                    style = cardText(16f, FontWeight.SemiBold),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun CallControlCircle(
    label: String,
    active: Boolean = false,
    pending: Boolean = false,
    size: androidx.compose.ui.unit.Dp = 52.dp,
    showLabel: Boolean = true,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val bgColour by animateColorAsState(
        targetValue = if (active) Color(0xFF34C759)
        else Color.White.copy(alpha = 0.10f),
        animationSpec = tween(240, easing = FastOutSlowIn),
        label = "callCircleBg"
    )
    val borderColour by animateColorAsState(
        targetValue = if (pending) Color.White.copy(alpha = 0.70f)
        else Color.White.copy(alpha = 0.14f),
        animationSpec = tween(200, easing = FastOutSlowIn),
        label = "callCircleBorder"
    )
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(size)
                .pressScale(interaction)
                .clip(CircleShape)
                .background(bgColour)
                .border(
                    if (pending) 2.dp else 1.dp,
                    borderColour,
                    CircleShape
                )
                .noRippleClick(
                    "call_${label.lowercase()}", interaction
                ) {
                    if (!pending) onClick()
                },
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = label,
                transitionSpec = {
                    fadeIn(
                        tween(180, easing = FastOutSlowIn)
                    ) togetherWith fadeOut(
                        tween(120, easing = FastOutSlowIn)
                    )
                },
                label = "callCircleGlyph"
            ) { current ->
                when (current) {
                    "Speaker" -> SpeakerGlyph(Color.White, 24.dp)
                    "Hold", "Resume" ->
                        GlyphIcon(Glyph.PAUSE, Color.White, 22.dp)
                    "Muted" -> GlyphIcon(Glyph.MUTE, Color.White, 22.dp)
                    else -> GlyphIcon(Glyph.MIC, Color.White, 22.dp)
                }
            }
        }
        if (showLabel) {
            Spacer(Modifier.height(4.dp))
            Text(
                label,
                style = cardText(
                    10f, FontWeight.Medium, Color.White.copy(alpha = 0.75f)
                )
            )
        }
    }
}

@Composable
private fun InlineReplyField(card: CardData, action: CardAction) {
    val context = LocalContext.current
    // TextFieldValue (not String) so IME composing/selection
    // is never fought by recomposition — same as Pin/HUDs.
    var text by remember(card.id, action.id, action.remoteInputKey) {
        mutableStateOf(TextFieldValue(""))
    }
    val focus = rememberHudTextFocus(card.id)
    Row(verticalAlignment = Alignment.CenterVertically) {
        HudNameField(
            value = text,
            onValueChange = { text = it },
            placeholder = action.remoteInputLabel
                ?.takeIf { it.isNotBlank() } ?: "Message…",
            accent = card.accent,
            focus = focus,
            modifier = Modifier.weight(1f),
            height = 44.dp,
            corner = 26.dp,
            unfocusedBorder = Color.White.copy(alpha = 0.12f),
            horizontalPadding = 18.dp,
            textSize = 15f,
            placeholderSize = 14.5f,
            testTag = "reply_field",
            leading = {
                GlyphIcon(
                    Glyph.REPLY, accentLightOf(card.accent), 16.dp)
            }
        )
        Spacer(Modifier.width(9.dp))
        val sendBg by animateColorAsState(
            targetValue = if (text.text.isNotBlank()) card.accent
            else Color.White.copy(alpha = 0.10f),
            animationSpec = tween(200, easing = FastOutSlowIn),
            label = "replySend"
        )
        val sendInteraction = remember { MutableInteractionSource() }
        Box(
            Modifier.size(44.dp)
                .pressScale(sendInteraction)
                .clip(CircleShape)
                .background(
                    if (text.text.isNotBlank()) {
                        Brush.verticalGradient(
                            listOf(sendBg, accentDarkOf(card.accent))
                        )
                    } else Brush.verticalGradient(listOf(sendBg, sendBg))
                )
                .noRippleClick("reply_send", sendInteraction) {
                    if (text.text.isNotBlank()) {
                        if (card.isPreview) {
                            focus.dismiss("reply-send")
                            IslandState.removeCard(card.id)
                        } else if (sendReply(
                                context, action, text.text, card.id)
                        ) {
                            text = TextFieldValue("")
                            focus.dismiss("reply-send")
                        } else {
                            ImportantPopupHub.show(
                                context, "reply_failed",
                                "Reply could not be sent",
                                "Open the app and send it there.")
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            GlyphIcon(
                Glyph.SEND,
                if (text.text.isNotBlank()) Color(0xFF06281A)
                else Color.White.copy(alpha = 0.40f),
                20.dp
            )
        }
    }
}

fun sendReply(
    context: Context, action: CardAction, text: String, cardId: String = ""
): Boolean {
    val pending = action.pendingIntent
    val key = action.remoteInputKey
    if (pending == null || key == null) {
        DiagLog.log(
            DiagLog.STATE,
            "reply send FAILED null pendingIntent/key card=${DiagLog.idHash(cardId)}"
        )
        return false
    }
    return try {
        val intent = Intent()
        val bundle = Bundle()
        bundle.putCharSequence(key, text)
        val builder = RemoteInput.Builder(key)
            .setLabel(action.remoteInputLabel)
            .setAllowFreeFormInput(action.remoteInputAllowFreeForm)
        if (action.remoteInputChoices.isNotEmpty()) {
            builder.setChoices(
                action.remoteInputChoices.toTypedArray()
            )
        }
        RemoteInput.addResultsToIntent(
            arrayOf(builder.build()), intent, bundle
        )
        pending.send(
            context, 0, intent,
            { _, _, resultCode, _, _ ->
                DiagLog.log(
                    DiagLog.STATE,
                    "reply send result=$resultCode card=${DiagLog.idHash(cardId)}"
                )
            },
            Handler(Looper.getMainLooper()),
            null, balOptions()
        )
        DiagLog.log(
            DiagLog.STATE,
            "reply send fired card=${DiagLog.idHash(cardId)}"
        )
        true
    } catch (e: Exception) {
        DiagLog.log(
            DiagLog.STATE,
            "reply send FAILED ${e.javaClass.simpleName}"
        )
        false
    }
}

/** BAL opt-in so activity PendingIntents sent from the background
 *  overlay are not silently dropped (Android 14+). */
private fun balOptions(): Bundle? = BalLaunch.options()

/**
 * Fire a notification action and REPORT: label, null-PI, exception
 * and OnFinished result all logged. Returns true iff send() was
 * accepted (not proof the app acted — see confirmation watchdog).
 */
fun fireAction(
    context: Context, action: CardAction, cardId: String = ""
): Boolean {
    val pending = action.pendingIntent
    if (pending == null) {
        DiagLog.log(
            DiagLog.STATE,
            "fireAction FAILED null pendingIntent kind=${ActionMatch.classify(action.label, action.semanticAction, action.iconName)} " +
                "card=${DiagLog.idHash(cardId)}"
        )
        return false
    }
    return try {
        pending.send(
            context, 0, null,
            { _, _, resultCode, _, _ ->
                DiagLog.log(
                    DiagLog.STATE,
                    "fireAction result=$resultCode kind=${ActionMatch.classify(action.label, action.semanticAction, action.iconName)} " +
                        "card=${DiagLog.idHash(cardId)}"
                )
            },
            Handler(Looper.getMainLooper()),
            null, balOptions()
        )
        DiagLog.log(
            DiagLog.STATE,
            "fireAction fired kind=${ActionMatch.classify(action.label, action.semanticAction, action.iconName)} " +
                "semantic=${action.semanticAction} card=${DiagLog.idHash(cardId)}"
        )
        true
    } catch (e: Exception) {
        DiagLog.log(
            DiagLog.STATE,
            "fireAction FAILED kind=${ActionMatch.classify(action.label, action.semanticAction, action.iconName)} " +
                "${e.javaClass.simpleName}"
        )
        false
    }
}

fun fireContentIntent(context: Context, card: CardData, id: String): Boolean {
    val pending = card.contentIntent
    if (pending == null) {
        DiagLog.log(
            DiagLog.STATE,
            "contentIntent FAILED null id=$id card=${DiagLog.idHash(card.id)}"
        )
        // Fall back to launching the app package directly.
        val opened = BalLaunch.launchPackage(
            context, card.packageName)
        DiagLog.log(
            DiagLog.STATE,
            "contentIntent fallback launch " +
                "pkg=${card.packageName} opened=$opened")
        return opened
    }
    return try {
        pending.send(context, 0, null, null, null, null, balOptions())
        DiagLog.log(
            DiagLog.STATE,
            "contentIntent fired id=$id card=${DiagLog.idHash(card.id)}"
        )
        true
    } catch (e: Exception) {
        // Cancelled/stale PendingIntent: tap must not die
        // silently — fall back to launching the app itself.
        val opened = BalLaunch.launchPackage(
            context, card.packageName)
        DiagLog.log(
            DiagLog.STATE,
            "contentIntent FAILED id=$id " +
                "${e.javaClass.simpleName} " +
                "fallbackOpened=$opened"
        )
        opened
    }
}

/**
 * Fire + confirmation watchdog: expect the listener repost/removal
 * within 1.5s. If the card is unchanged, log it, tell the owner
 * honestly and open the app — never pretend it worked, never
 * remove the card ourselves.
 */
fun fireActionConfirmed(context: Context, card: CardData, action: CardAction) {
    val before = Triple(
        card.actions.map { it.label }, card.extra["paused"],
        card.extra["anchorElapsedMs"]
    )
    val sent = fireAction(context, action, card.id)
    if (!sent) {
        ImportantPopupHub.show(
            context, "control_failed_${card.id}",
            "Could not control ${card.appName.ifBlank { "app" }}",
            "Open the app to do it there.")
        return
    }
    Handler(Looper.getMainLooper()).postDelayed({
        val now = IslandState.state.value.cards.firstOrNull { it.id == card.id }
        // updatedAt is NOT compared: every repost bumps it, which
        // false-confirmed dead buttons (FIX424-CLOCK §5.5).
        val unchanged = now != null && Triple(
            now.actions.map { it.label }, now.extra["paused"],
            now.extra["anchorElapsedMs"]
        ) == before
        DiagLog.log(
            DiagLog.STATE,
            "fireAction confirm kind=${ActionMatch.classify(action.label, action.semanticAction, action.iconName)} " +
                "card=${DiagLog.idHash(card.id)} unchanged=$unchanged " +
                "present=${now != null}"
        )
        if (unchanged) {
            ImportantPopupHub.show(
                context, "control_failed_${card.id}",
                "Couldn't control ${card.appName.ifBlank { "app" }}",
                "Opening it so you can do it there.")
            fireContentIntent(context, card, "confirm_fallback")
        }
    }, 1500)
}

// ---------------- Widget ----------------
@Composable
fun WidgetCard(card: CardData) {
    val context = LocalContext.current
    CardShell(card, condensed = false) {
        val widgetId = Prefs.selectedWidgetId
        if (widgetId == 0) {
            Column(
                Modifier.fillMaxSize().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("No Widget Selected", style = cardText(18f, FontWeight.Bold))
                Spacer(Modifier.height(12.dp))
                PillActionButton("Select Widget", Modifier.width(180.dp)) {
                    BalLaunch.startActivity(
                        context,
                        Intent(context, WidgetConfigActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        } else {
            // Real host sizing: tell the provider the exact
            // card size (updateAppWidgetSize) so it lays out
            // for this surface instead of a stale default
            // with truncated text in empty space. Keyed by
            // widgetId, clipped to the card radius.
            BoxWithConstraints(
                Modifier.fillMaxSize().padding(8.dp)
            ) {
                val wDp = maxWidth.value.toInt()
                val hDp = maxHeight.value.toInt()
                key(widgetId) {
                    androidx.compose.ui.viewinterop.AndroidView(
                        factory = { ctx ->
                            WidgetHost.createView(ctx, widgetId)
                        },
                        update = { view ->
                            (view as? android.appwidget
                                .AppWidgetHostView)
                                ?.updateAppWidgetSize(
                                    Bundle(), wDp, hDp, wDp, hDp)
                        },
                        modifier = Modifier.fillMaxSize()
                            .clip(RoundedCornerShape(24.dp))
                    )
                }
            }
        }
    }
}

@Composable
internal fun RegisterCloseContext(
    title: String, unsaved: Boolean, save: () -> Boolean
) {
    androidx.compose.runtime.SideEffect {
        ToolboxCloseGuard.context =
            ToolboxCloseGuard.Context(title, unsaved, save)
    }
    DisposableEffect(Unit) {
        onDispose { ToolboxCloseGuard.clearContext() }
    }
}

/** Save confirmation (v4.2.42 Apple glass spring): only for
 *  unsaved work. Normal toolbox closes directly, no popup.
 *  Outside tap = Cancel/stay. */
@Composable
fun ToolboxCloseConfirmPopup() {
    val pending = ToolboxCloseGuard.pending.value ?: return
    val pop = remember(pending) { Animatable(0f) }
    LaunchedEffect(pending) {
        pop.snapTo(0f)
        pop.animateTo(
            1f,
            spring(dampingRatio = 0.72f, stiffness = 380f)
        )
    }
    Box(
        Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.38f * pop.value))
            .noRippleClick("toolbox_close_stay") {
                ToolboxCloseGuard.stay()
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.fillMaxWidth(0.78f)
                .graphicsLayer {
                    val sc = 0.86f + 0.14f * pop.value
                    scaleX = sc; scaleY = sc
                    alpha = pop.value.coerceIn(0f, 1f)
                    translationY = (1f - pop.value) * 18f
                }
                .clip(RoundedCornerShape(28.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF2C2C30).copy(alpha = 0.92f),
                            Color(0xFF17171B).copy(alpha = 0.96f)
                        )
                    )
                )
                .border(
                    0.5.dp, pureBlackInnerBorder(0.22f),
                    RoundedCornerShape(28.dp)
                )
                .noRippleClick("toolbox_close_card") { }
                .padding(horizontal = 22.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                pending.title,
                style = cardText(17f, FontWeight.SemiBold),
                maxLines = 2,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(20.dp))
            Box(
                Modifier.fillMaxWidth().height(50.dp)
                    .clip(RoundedCornerShape(25.dp))
                    .background(alertSolidWhite())
                    .noRippleClick("toolbox_close_save") {
                        ToolboxCloseGuard.saveAndClose()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Save",
                    style = cardText(
                        15f, FontWeight.SemiBold, Color.Black),
                    maxLines = 1
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    Modifier.weight(1f).height(50.dp)
                        .clip(RoundedCornerShape(25.dp))
                        .background(
                            Color.White.copy(alpha = 0.10f))
                        .noRippleClick("toolbox_close_discard") {
                            ToolboxCloseGuard.discardOrYes()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Don't save",
                        style = cardText(
                            15f, FontWeight.Medium,
                            Color(0xFFFF453A)),
                        maxLines = 1
                    )
                }
                Box(
                    Modifier.weight(1f).height(50.dp)
                        .clip(RoundedCornerShape(25.dp))
                        .background(
                            Color.White.copy(alpha = 0.10f))
                        .noRippleClick("toolbox_close_stay") {
                            ToolboxCloseGuard.stay()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Cancel",
                        style = cardText(15f, FontWeight.Medium),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

// ---------------- Toolbox (v4.2.31) ----------------
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ToolboxCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    val tools = remember(card.updatedAt) {
        // Screen Sense reorder: display only, never saved.
        if (Prefs.screenSenseEnabled && Prefs.senseReorder) {
            ScreenSenseLogic.reorder(
                Prefs.toolboxTools,
                ScreenSenseHub.applied.value.result.context
            )
        } else Prefs.toolboxTools
    }
    val pages = remember(tools) { tools.chunked(6) }
    val pagerState = androidx.compose.foundation.pager
        .rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })
    // Live tile state (torch / DND / play-pause): re-read
    // while the toolbox is open so tiles never lie.
    var liveTick by remember { mutableLongStateOf(0L) }
    // Grid only, and only when a live-state tile is on
    // the visible page: in pin entry this tick recomposed
    // the whole card (incl. the text field) every 600ms
    // while typing, and pages without torch/DND/play
    // have nothing to refresh.
    val mode = card.extra["mode"]
    val hudMode = HudLogic.isHudMode(mode)
    // derivedStateOf: page swipes recompose nothing here
    // unless the tick actually turns on/off.
    val needsTick by remember(pages, hudMode) {
        derivedStateOf {
            !hudMode && ToolboxLogic.needsLiveTick(
                pages.getOrElse(pagerState.currentPage) {
                    emptyList()
                })
        }
    }
    LaunchedEffect(card.id, needsTick) {
        if (needsTick) {
            while (true) { delay(600L); liveTick++ }
        }
    }
    @Suppress("UNUSED_EXPRESSION") liveTick
    // Toolbox -> tool HUD morph: card height springs
    // grid (216) <-> HUD (~55% screen) while content
    // crossfades/scales below; island shell springs with it.
    val targetHeight = cardHeightDp(card, condensed).toFloat()
    val animatedHeight by animateFloatAsState(
        targetValue = targetHeight,
        animationSpec = spring(
            dampingRatio = 0.86f, stiffness = 300f),
        label = "toolboxHudHeight"
    )
    // v4.2.41: hold-empty dismiss REMOVED. Outside tap ->
    // close confirmation (ToolboxCloseGuard) only.
    Box(
        Modifier.fillMaxWidth()
            .height(animatedHeight.dp)
            .clip(RoundedCornerShape(Tokens.CARD_RADIUS_DP.dp))
    ) {
    CardShell(card, condensed) {
        // v4.2.78: Gully owns a stadium green-black surface
        // and Decide a deep jewel-night one — the plum
        // toolbox wash made both look dull purple. Pure
        // black collapses to true black, no grey outline.
        val toolboxPureBlack = pureBlackIslandOn()
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    when {
                        toolboxPureBlack -> listOf(
                            Color.Black, Color.Black)
                        mode == "cricket" -> listOf(
                            Color(0xFF07301F),
                            Color(0xFF041A10),
                            Color(0xFF020B06))
                        mode == "decide" -> listOf(
                            Color(0xFF10182E),
                            Color(0xFF080D1C),
                            Color(0xFF04060F))
                        else -> alertGradient(listOf(
                            Color(0xFF1B0F1E),
                            Color(0xFF0D0714),
                            Color(0xFF07040C)))
                    }
                )
            )
        )
        AnimatedContent(
            targetState = mode ?: "grid",
            transitionSpec = {
                (fadeIn(tween(180, delayMillis = 70)) + scaleIn(
                    spring(dampingRatio = 0.85f, stiffness = 320f),
                    initialScale = 0.94f
                )) togetherWith fadeOut(tween(90))
            },
            label = "toolboxMode"
        ) { currentMode ->
        when (currentMode) {
            "pin_entry" -> PinNoteEntry()
            "scans" -> ScansHud(card)
            "storage" -> StorageHud(card)
            "pomodoro" -> PomodoroHud()
            "countdown" -> CountdownHud()
            "timer" -> TimerHud()
            "draw" -> DrawHud()
            "scheduled_pins" -> ScheduledPinsHud()
            "cricket" -> CricketHud()
            "decide" -> DecideHud()
            else -> {
        if (tools.isEmpty()) {
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "No tools. Add in Settings.",
                    style = cardText(
                        14f, FontWeight.Medium,
                        Color.White.copy(alpha = 0.75f))
                )
            }
        } else {
        Column(
            Modifier.fillMaxSize().padding(
                horizontal = 14.dp, vertical = 12.dp
            )
        ) {
            androidx.compose.foundation.pager.HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth().weight(1f)
            ) { page ->
                val pageTools = pages.getOrElse(page) { emptyList() }
                Column(Modifier.fillMaxSize()) {
                    pageTools.chunked(3).forEach { rowTools ->
                        Row(
                            Modifier.fillMaxWidth().weight(1f),
                            horizontalArrangement =
                                Arrangement.SpaceEvenly,
                            verticalAlignment =
                                Alignment.CenterVertically
                        ) {
                            rowTools.forEach { key ->
                                val label = ToolboxHub
                                    .displayLabel(context, key)
                                val active = when (key) {
                                    "torch" ->
                                        FlashlightSource.isOn
                                    "dnd" ->
                                        ToolboxHub.dndOn(context)
                                    else -> false
                                }
                                val glyph = when (key) {
                                    "qr" -> Glyph.QR_SCAN
                                    "doc" -> Glyph.DOC
                                    "scans" -> Glyph.IMAGE
                                    "storage" -> Glyph.FOLDER
                                    "torch" -> Glyph.TORCH
                                    "timer" -> Glyph.CLOCK
                                    "stopwatch" -> Glyph.TIMER
                                    "pomodoro" -> Glyph.HOURGLASS
                                    "countdown" -> Glyph.CALENDAR
                                    "draw" -> Glyph.PEN
                                    "my_qr" -> Glyph.QR
                                    "sense_scan" -> Glyph.SCREEN_SENSE
                                    "scheduled_pins" -> Glyph.PIN
                                    "pin_note" -> Glyph.NOTE
                                    "internet" -> Glyph.WIFI
                                    "volume" -> Glyph.VOLUME
                                    "dnd" -> Glyph.DND
                                    "brightness" -> Glyph.BRIGHTNESS
                                    "assistant" -> Glyph.ASSISTANT
                                    else -> Glyph.APPS
                                }
                                val tint = when (key) {
                                    "qr", "my_qr", "internet" ->
                                        Color(0xFF64D2FF)
                                    "sense_scan" ->
                                        Color(0xFFBF5AF2)
                                    "scheduled_pins" ->
                                        Color(0xFFFF9F0A)
                                    "doc", "scans" ->
                                        Color(0xFF30D158)
                                    "storage", "pin_note" ->
                                        Color(0xFFFFD60A)
                                    // Torch: monochrome white,
                                    // matching the beam card.
                                    "torch" -> Color.White
                                    "timer",
                                    "stopwatch" -> Color(0xFFFF9F0A)
                                    "pomodoro" -> Color(0xFFFF453A)
                                    "countdown" -> Color(0xFFBF5AF2)
                                    "draw" ->
                                        Color(0xFFFF6482)
                                    "dnd" -> Color(0xFFBF5AF2)
                                    else -> Color.White
                                }
                                val tileInteraction = remember(key) {
                                    MutableInteractionSource()
                                }
                                Column(
                                    horizontalAlignment =
                                        Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .weight(1f)
                                        .pressScale(
                                            tileInteraction, 0.90f)
                                        // Tap runs the tool;
                                        // long-press opens the
                                        // iOS-style editor in
                                        // the app (edit mode).
                                        .combinedClickable(
                                            interactionSource =
                                                tileInteraction,
                                            indication = null,
                                            onClick = {
                                                Actions.haptic(
                                                    context)
                                                DiagLog.log(
                                                    DiagLog.STATE,
                                                    "button tap " +
                                                        "id=tool_$key")
                                                ToolboxHub.run(
                                                    context, key)
                                            },
                                            onLongClick = {
                                                ToolboxHub
                                                    .openToolboxEdit(
                                                        context)
                                            }
                                        )
                                        .padding(horizontal = 2.dp)
                                ) {
                                    Box(
                                        Modifier.size(50.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (active) {
                                                    tint.copy(
                                                        alpha = 0.30f)
                                                } else {
                                                    Color.White.copy(
                                                        alpha = 0.09f)
                                                }
                                            )
                                            .border(
                                                if (active) 1.5.dp
                                                else 1.dp,
                                                if (active) tint
                                                else Color.White.copy(
                                                    alpha = 0.14f),
                                                CircleShape
                                            ),
                                        contentAlignment =
                                            Alignment.Center
                                    ) {
                                        if (key == "cricket" || key == "decide") ToolboxTileGlyph(key, Modifier.size(26.dp)) else GlyphIcon(glyph, tint, 23.dp)
                                    }
                                    Spacer(Modifier.height(5.dp))
                                    Text(
                                        label,
                                        style = cardText(
                                            10.5f, FontWeight.Medium,
                                            Color.White
                                                .copy(alpha = 0.88f)
                                        ),
                                        maxLines = 2,
                                        textAlign =
                                            androidx.compose.ui.text
                                                .style.TextAlign.Center,
                                        overflow =
                                            TextOverflow.Ellipsis
                                    )
                                }
                            }
                            repeat(3 - rowTools.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    if (pageTools.size <= 3) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
            if (pages.size > 1) {
                Row(
                    Modifier.fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    repeat(pages.size) { i ->
                        Box(
                            Modifier.padding(horizontal = 3.dp)
                                .size(
                                    if (i == pagerState.currentPage) {
                                        7.dp
                                    } else 6.dp
                                )
                                .clip(CircleShape)
                                .background(
                                    if (i == pagerState.currentPage) {
                                        Color.White
                                    } else {
                                        Color.White.copy(alpha = 0.3f)
                                    }
                                )
                        )
                    }
                }
            }
        }
        }
        }
        }
    }
    ToolboxCloseConfirmPopup()
    }
}
}

/** Notes HUD entry (pin_entry mode key kept for layout compat). */
@Composable
private fun PinNoteEntry() {
    // Notes HUD (ColorOS Notes reference): list + editor
    // live in NotesHud.kt; pin_entry mode key unchanged
    // so saved toolbox layouts keep working.
    NotesHud()
}

/**
 * Scheduled pins HUD (v4.2.49 Share Shelf 2.0): list +
 * delete (Undo) + add with title, category chips and a
 * time chip (+1h / tomorrow 9am / daily 9am). Real pins
 * persist via [ScheduledPinHub]; due firing is the
 * service 60s loop + Toolbox-open check.
 */
@Composable
private fun ScheduledPinsHud() {
    val context = LocalContext.current
    val zone = remember { java.time.ZoneId.systemDefault() }
    var pins by remember { mutableStateOf(ScheduledPinHub.load()) }
    var undo by remember { mutableStateOf<HudUndo?>(null) }
    var title by remember { mutableStateOf(TextFieldValue("")) }
    var category by remember {
        mutableStateOf(ScheduledPinLogic.Category.CUSTOM)
    }
    // 0 = +1h, 1 = tomorrow 9am, 2 = daily 9am.
    var whenChoice by remember { mutableIntStateOf(1) }
    val focus = rememberHudTextFocus("toolbox", autoFocus = false)
    fun refresh() { pins = ScheduledPinHub.load() }
    fun add() {
        val clean = title.text.trim()
        if (clean.isBlank()) return
        val now = System.currentTimeMillis()
        val nowLocal = java.time.LocalDateTime.now(zone)
        val trigger: java.time.LocalDateTime
        val repeat: ScheduledPinLogic.Repeat
        val lead: Int
        when (whenChoice) {
            0 -> {
                trigger = nowLocal.plusHours(1)
                repeat = ScheduledPinLogic.Repeat.NONE
                // +1h must fire in 1h, not lead-minutes early.
                lead = 0
            }
            2 -> {
                var next9 = nowLocal.toLocalDate()
                    .atTime(9, 0)
                if (!next9.isAfter(nowLocal)) {
                    next9 = next9.plusDays(1)
                }
                trigger = next9
                repeat = ScheduledPinLogic.Repeat.DAILY
                lead = ScheduledPinLogic
                    .defaultLeadMinutes(category)
            }
            else -> {
                trigger = nowLocal.toLocalDate()
                    .plusDays(1).atTime(9, 0)
                repeat = ScheduledPinLogic.Repeat.NONE
                lead = ScheduledPinLogic
                    .defaultLeadMinutes(category)
            }
        }
        val pin = ScheduledPinLogic.create(
            id = "pin_$now",
            title = clean,
            dateTime = trigger,
            zone = zone,
            repeat = repeat,
            category = category,
            leadMinutes = lead,
            nowMs = now
        )
        if (ScheduledPinLogic.validate(pin, now).isNotEmpty()) {
            ImportantPopupHub.show(
                context, "scheduled_pin_invalid",
                "Pick a later time",
                "This pin would already be due."
            )
            return
        }
        ScheduledPinHub.add(pin)
        title = TextFieldValue("")
        focus.dismiss("scheduled-pin-add")
        refresh()
        Actions.haptic(context)
    }
    RegisterCloseContext(
        "Save pin?", title.text.isNotBlank()
    ) {
        if (title.text.isBlank()) false
        else { add(); true }
    }
    Column(
        Modifier.fillMaxSize().padding(
            horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .background(alertFill(0.08f))
                    .noRippleClick("scheduled_pins_back") {
                        focus.dismiss("scheduled-pins-back")
                        ToolboxHub.backToGrid()
                    },
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    Glyph.ARROW_BACK,
                    Color.White.copy(alpha = 0.80f), 18.dp)
            }
            Spacer(Modifier.width(12.dp))
            Text(
                "Scheduled pins",
                style = cardText(17f, FontWeight.Bold)
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            HudNameField(
                value = title,
                onValueChange = { title = it },
                placeholder = "Exam, train, medicine…",
                accent = Color(0xFFFF9F0A),
                focus = focus,
                modifier = Modifier.weight(1f),
                height = 48.dp,
                corner = 24.dp,
                textSize = 15f,
                placeholderSize = 14.5f,
                maxChars = ScheduledPinLogic.MAX_TITLE_CHARS,
                testTag = "scheduled_pin_field",
                onDone = { add() }
            )
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier.size(48.dp).clip(CircleShape)
                    .background(
                        if (title.text.isNotBlank())
                            Color(0xFFFF9F0A)
                        else Color.White.copy(alpha = 0.10f))
                    .noRippleClick("scheduled_pin_add") { add() },
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    Glyph.CHECK,
                    if (title.text.isNotBlank()) Color.Black
                    else Color.White.copy(alpha = 0.40f),
                    20.dp)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (cat in ScheduledPinLogic.Category.entries) {
                val selected = cat == category
                Text(
                    cat.label,
                    style = cardText(
                        13f, FontWeight.SemiBold,
                        if (selected) Color.Black
                        else Color.White.copy(alpha = 0.80f)
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (selected) Color(0xFFFF9F0A)
                            else Color.White.copy(alpha = 0.10f)
                        )
                        .noRippleClick(
                            "scheduled_pin_cat_${cat.name}"
                        ) { category = cat }
                        .padding(
                            horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val choices = listOf(
                "+1h", "Tomorrow 9am", "Daily 9am")
            choices.forEachIndexed { i, label ->
                val selected = i == whenChoice
                Text(
                    label,
                    style = cardText(
                        13f, FontWeight.SemiBold,
                        if (selected) Color.Black
                        else Color.White.copy(alpha = 0.80f)
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (selected) Color.White
                            else Color.White.copy(alpha = 0.10f)
                        )
                        .noRippleClick(
                            "scheduled_pin_when_$i"
                        ) { whenChoice = i }
                        .padding(
                            horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        val now = System.currentTimeMillis()
        val sorted = remember(pins) {
            ScheduledPinLogic.sortForShelf(pins, now, zone)
        }
        if (sorted.isEmpty()) {
            Box(
                Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "No scheduled pins",
                    style = cardText(
                        14f, FontWeight.Medium,
                        Color.White.copy(alpha = 0.55f))
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                verticalArrangement =
                    Arrangement.spacedBy(8.dp)
            ) {
                items(sorted, key = { it.id }) { pin ->
                    val dateLabel = remember(pin.triggerAtMs) {
                        java.text.SimpleDateFormat(
                            "EEE d MMM, h:mm a",
                            java.util.Locale.getDefault()
                        ).format(java.util.Date(pin.triggerAtMs))
                    }
                    val countdown = ScheduledPinLogic
                        .countdownLabel(pin, now, zone)
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(
                                Color.White.copy(alpha = 0.07f))
                            .padding(
                                horizontal = 14.dp,
                                vertical = 11.dp),
                        verticalAlignment =
                            Alignment.CenterVertically
                    ) {
                        GlyphIcon(
                            ScheduledPinLogic
                                .glyph(pin.category),
                            Color(0xFFFF9F0A), 20.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                pin.title,
                                style = cardText(
                                    15f, FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                listOfNotNull(
                                    pin.category.label,
                                    dateLabel,
                                    countdown,
                                    if (pin.repeat ==
                                        ScheduledPinLogic
                                            .Repeat.DAILY
                                    ) "Daily" else null
                                ).joinToString(" · "),
                                style = cardText(
                                    12.5f, FontWeight.Medium,
                                    Color.White
                                        .copy(alpha = 0.60f)),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier.size(36.dp)
                                .clip(CircleShape)
                                .background(
                                    Color.White
                                        .copy(alpha = 0.08f))
                                .noRippleClick(
                                    "scheduled_pin_delete"
                                ) {
                                    val before = pins
                                    ScheduledPinHub
                                        .delete(pin.id)
                                    refresh()
                                    undo = HudUndo(
                                        "Pin deleted"
                                    ) {
                                        ScheduledPinHub
                                            .save(before)
                                        refresh()
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            GlyphIcon(
                                Glyph.CLOSE,
                                Color.White.copy(alpha = 0.80f),
                                16.dp)
                        }
                    }
                }
            }
        }
        HudUndoBar(undo) { undo = null }
    }
}

/** Undo toast inside the HUD (snackbar-like, auto-hides). */
internal data class HudUndo(
    val label: String,
    val id: Long = System.nanoTime(),
    val action: () -> Unit
)

@Composable
internal fun HudUndoBar(undo: HudUndo?, onDismiss: () -> Unit) {
    LaunchedEffect(undo?.id) {
        if (undo != null) {
            delay(5_000L)
            onDismiss()
        }
    }
    AnimatedVisibility(
        visible = undo != null,
        enter = fadeIn(tween(200)) + expandVertically(
            spring(dampingRatio = 0.85f, stiffness = 320f)),
        exit = fadeOut(tween(140)) + shrinkVertically()
    ) {
        if (undo != null) {
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF1C1C22))
                    .border(
                        1.dp, pureBlackInnerBorder(0.16f),
                        RoundedCornerShape(22.dp))
                    .padding(
                        start = 16.dp, end = 8.dp,
                        top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    undo.label,
                    style = cardText(
                        13.5f, FontWeight.Medium,
                        Color.White.copy(alpha = 0.92f)),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                HudPill("Undo", Color(0xFFFFD60A)) {
                    undo.action()
                    onDismiss()
                }
                Box(
                    Modifier.size(36.dp).clip(CircleShape)
                        .noRippleClick("hud_undo_dismiss") {
                            onDismiss()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(
                        Glyph.CLOSE,
                        Color.White.copy(alpha = 0.55f), 15.dp)
                }
            }
        }
    }
}

/** Small text pill for HUD actions (Bin/Restore/Open…). */
@Composable
internal fun HudPill(
    text: String,
    color: Color = Color.White,
    onClick: () -> Unit
) {
    Box(
        Modifier.clip(RoundedCornerShape(16.dp))
            .background(color.copy(alpha = 0.14f))
            .border(
                1.dp, color.copy(alpha = 0.35f),
                RoundedCornerShape(16.dp))
            .noRippleClick("hud_pill_$text") { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = cardText(12.5f, FontWeight.SemiBold, color),
            maxLines = 1
        )
    }
}

/** Hidden until long-press: full list lives in the app. */
@Composable
private fun OpenInAppReveal(visible: Boolean) {
    val context = LocalContext.current
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200)) + expandVertically(
            spring(dampingRatio = 0.85f, stiffness = 320f)),
        exit = fadeOut(tween(140)) + shrinkVertically()
    ) {
        Box(
            Modifier.fillMaxWidth().padding(top = 10.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(alertFill(0.10f))
                .border(
                    1.dp, pureBlackInnerBorder(0.16f),
                    RoundedCornerShape(22.dp))
                .noRippleClick("hud_open_in_app") {
                    ToolboxHub.openInApp(context)
                }
                .padding(vertical = 13.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(
                    Glyph.NORTH_EAST, Color.White, 16.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    "Open in app",
                    style = cardText(
                        14f, FontWeight.SemiBold, Color.White),
                    maxLines = 1
                )
            }
        }
    }
}


/** Delete confirmation popup: elevated card,
 *  Confirm/Cancel apart — no tap-again on same text,
 *  accidental double-click cannot delete. Every delete
 *  (file, pin note, multi-select, Bin empty/forever)
 *  goes through this. */
private data class PendingHudDelete(
    val title: String,
    val message: String,
    val confirmLabel: String = "Delete",
    val action: () -> Unit
)

@Composable
private fun DeleteConfirmPopup(
    pending: PendingHudDelete?,
    onCancel: () -> Unit
) {
    AnimatedVisibility(
        visible = pending != null,
        enter = fadeIn(tween(180)) + expandVertically(
            spring(dampingRatio = 0.85f, stiffness = 340f)),
        exit = fadeOut(tween(120)) + shrinkVertically()
    ) {
        if (pending != null) {
            Column(
                Modifier.fillMaxWidth().padding(bottom = 10.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF1C1C22))
                    .border(1.dp,
                        pureBlackInnerBorder(0.16f),
                        RoundedCornerShape(22.dp))
                    .padding(16.dp)
            ) {
                Text(pending.title,
                    style = cardText(
                        15f, FontWeight.Bold, Color.White),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(pending.message,
                    style = cardText(13f, FontWeight.Medium,
                        Color.White.copy(alpha = 0.65f)))
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement =
                        Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f).height(42.dp)
                        .clip(RoundedCornerShape(21.dp))
                        .background(
                            Color.White.copy(alpha = 0.10f))
                        .noRippleClick("delete_cancel") {
                            onCancel()
                        },
                        contentAlignment = Alignment.Center) {
                        Text("Cancel", style = cardText(14f,
                            FontWeight.SemiBold, Color.White))
                    }
                    Box(Modifier.weight(1f).height(42.dp)
                        .clip(RoundedCornerShape(21.dp))
                        .background(Color(0xFFFF453A))
                        .noRippleClick("delete_confirm") {
                            pending.action()
                        },
                        contentAlignment = Alignment.Center) {
                        Text(pending.confirmLabel,
                            style = cardText(14f,
                                FontWeight.Bold, Color.White))
                    }
                }
            }
        }
    }
}

/** Multi-select checkbox (long-press a file to select). */
@Composable
private fun SelectCheckbox(selected: Boolean) {
    Box(
        Modifier.size(26.dp).clip(CircleShape)
            .background(
                if (selected) Color(0xFF0A84FF)
                else Color.White.copy(alpha = 0.10f))
            .border(
                1.5.dp,
                if (selected) Color(0xFF0A84FF)
                else Color.White.copy(alpha = 0.35f),
                CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            GlyphIcon(Glyph.CHECK, Color.White, 15.dp)
        }
    }
}

@Composable
private fun BinConfirmPopup(
    visible: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)) + expandVertically(
            spring(dampingRatio = 0.85f, stiffness = 340f)),
        exit = fadeOut(tween(120)) + shrinkVertically()
    ) {
        Column(
            Modifier.fillMaxWidth().padding(bottom = 10.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF1C1C22))
                .border(1.dp, pureBlackInnerBorder(0.16f),
                    RoundedCornerShape(22.dp))
                .padding(16.dp)
        ) {
            Text("Empty the Bin?",
                style = cardText(15f, FontWeight.Bold, Color.White))
            Spacer(Modifier.height(4.dp))
            Text("Everything in the Bin will be deleted forever.",
                style = cardText(13f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.65f)))
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f).height(42.dp)
                    .clip(RoundedCornerShape(21.dp))
                    .background(alertFill(0.10f))
                    .noRippleClick("bin_empty_cancel") { onCancel() },
                    contentAlignment = Alignment.Center) {
                    Text("Cancel", style = cardText(14f,
                        FontWeight.SemiBold, Color.White))
                }
                Box(Modifier.weight(1f).height(42.dp)
                    .clip(RoundedCornerShape(21.dp))
                    .background(Color(0xFFFF453A))
                    .noRippleClick("bin_empty_confirm") { onConfirm() },
                    contentAlignment = Alignment.Center) {
                    Text("Empty bin", style = cardText(14f,
                        FontWeight.Bold, Color.White))
                }
            }
        }
    }
}

/**
 * Scans HUD (v4.2.33): beautiful minimalist list with
 * thumbnails; tap opens the viewer IN the HUD (image
 * zoom/pan, PDF pages), long-press reveals "Open in
 * app", Delete moves to Bin with Undo. No redirect on
 * tap, no slide-dismiss (page/grid gestures stay free).
 */
@Composable
private fun ScansHud(card: CardData) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    // Observable index: cached rows instantly, background
    // refresh recomposes this when it lands.
    val scans = ToolboxHub.scans
    var revealOpenInApp by remember { mutableStateOf(false) }
    var viewing by remember {
        mutableStateOf<ToolboxHub.ScanItem?>(null)
    }
    // Settings Library can deep-open straight to Bin.
    var showBin by remember(card.extra["showBin"]) {
        mutableStateOf(card.extra["showBin"] == "true")
    }
    val binItems = remember(tick, showBin) {
        ToolboxHub.scanBinItems()
    }
    var undo by remember { mutableStateOf<HudUndo?>(null) }
    var openInAppFor by remember {
        mutableStateOf<ToolboxHub.ScanItem?>(null)
    }
    var confirmEmpty by remember { mutableStateOf(false) }
    var pendingDelete by remember {
        mutableStateOf<PendingHudDelete?>(null)
    }

    fun deleteToBin(item: ToolboxHub.ScanItem) {
        val uris = ToolboxHub.deleteScan(item)
        viewing = null
        openInAppFor = null
        tick++
        undo = HudUndo("Moved to Bin") {
            ToolboxHub.restoreScan(uris)
            ToolboxHub.loadScans(context)
            tick++
        }
    }

    val current = viewing
    if (current != null) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                ScanViewer(
                    item = current,
                    onBack = { viewing = null },
                    onDelete = {
                        pendingDelete = PendingHudDelete(
                            "Delete this scan?",
                            "It will move to the Bin."
                        ) {
                            pendingDelete = null
                            deleteToBin(current)
                        }
                    },
                    onOpenExternal = {
                        ToolboxHub.openScanExternal(
                            context, current)
                    },
                    onSwipe = { dir ->
                        val items =
                            if (showBin) binItems else scans
                        val i = items.indexOfFirst {
                            it.uri == current.uri
                        }
                        items.getOrNull(i + dir)?.let {
                            viewing = it
                        }
                    }
                )
            }
            DeleteConfirmPopup(pendingDelete) {
                pendingDelete = null
            }
        }
        return
    }

    Column(
        Modifier.fillMaxSize().padding(
            horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .background(alertFill(0.08f))
                    .noRippleClick("scans_back") {
                        if (showBin) showBin = false
                        else ToolboxHub.backToGrid()
                    },
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    Glyph.ARROW_BACK,
                    Color.White.copy(alpha = 0.85f), 18.dp)
            }
            Spacer(Modifier.width(12.dp))
            Text(
                if (showBin) "Bin" else "Scans",
                style = cardText(
                    17f, FontWeight.Bold, Color.White),
                modifier = Modifier.weight(1f)
                    .combinedClickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        },
                        indication = null,
                        onClick = {},
                        onLongClick = {
                            revealOpenInApp = true
                        }
                    )
            )
            if (showBin && binItems.isNotEmpty()) {
                HudPill("Empty bin", Color(0xFFFF453A)) {
                    confirmEmpty = true
                }
                Spacer(Modifier.width(8.dp))
            }
            HudPill(
                if (showBin) "Scans"
                else if (binItems.isEmpty()) "Bin"
                else "Bin · ${binItems.size}",
                Color.White.copy(alpha = 0.85f)
            ) {
                showBin = !showBin
                openInAppFor = null
                confirmEmpty = false
                pendingDelete = null
            }
        }
        Spacer(Modifier.height(12.dp))
        BinConfirmPopup(confirmEmpty,
            onCancel = { confirmEmpty = false },
            onConfirm = {
                ToolboxHub.emptyScanBin(context) { tick++ }
                confirmEmpty = false
                pendingDelete = null
                tick++
            })
        DeleteConfirmPopup(pendingDelete) {
            pendingDelete = null
        }
        // Long-press strip: the only list route to an
        // external app (explicit, never a plain tap).
        AnimatedVisibility(
            visible = openInAppFor != null,
            enter = fadeIn(tween(200)) + expandVertically(
                spring(dampingRatio = 0.85f, stiffness = 320f)),
            exit = fadeOut(tween(140)) + shrinkVertically()
        ) {
            val item = openInAppFor
            if (item != null) {
                Row(
                    Modifier.fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(
                            Color.White.copy(alpha = 0.08f))
                        .border(
                            1.dp,
                            pureBlackInnerBorder(0.14f),
                            RoundedCornerShape(22.dp))
                        .padding(
                            horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        ScanLogic.displayTitle(item.name),
                        style = cardText(
                            13.5f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.9f)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    HudPill("Open in app", Color(0xFF64D2FF)) {
                        ToolboxHub.openScanExternal(
                            context, item)
                    }
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier.size(32.dp).clip(CircleShape)
                            .noRippleClick("scan_strip_close") {
                                openInAppFor = null
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        GlyphIcon(
                            Glyph.CLOSE,
                            Color.White.copy(alpha = 0.55f),
                            15.dp)
                    }
                }
            }
        }

        val rows = if (showBin) binItems else scans
        when {
            rows.isEmpty() -> Box(
                Modifier.fillMaxWidth().weight(1f)
                    .combinedClickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        },
                        indication = null,
                        onClick = {},
                        onLongClick = {
                            revealOpenInApp = true
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment =
                        Alignment.CenterHorizontally
                ) {
                    GlyphIcon(
                        if (showBin) Glyph.DOC else Glyph.IMAGE,
                        Color.White.copy(alpha = 0.35f), 34.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (showBin) "Bin is empty"
                        else "No scans yet",
                        style = cardText(
                            14f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.6f)))
                }
            }
            else -> LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(rows, key = { it.uri }) { scan ->
                    ScanRow(
                        item = scan,
                        inBin = showBin,
                        onTap = {
                            if (!showBin) viewing = scan
                        },
                        onLongPress = {
                            if (!showBin) openInAppFor = scan
                        },
                        onDelete = {
                            pendingDelete = PendingHudDelete(
                                "Delete this scan?",
                                "It will move to the Bin."
                            ) {
                                pendingDelete = null
                                deleteToBin(scan)
                            }
                        },
                        onRestore = {
                            ToolboxHub.restoreScan(scan.uris)
                            ToolboxHub.loadScans(context)
                            pendingDelete = null
                            tick++
                        },
                        onDeleteForever = {
                            pendingDelete = PendingHudDelete(
                                "Delete forever?",
                                "This file will be deleted " +
                                    "forever.",
                                confirmLabel = "Delete forever"
                            ) {
                                pendingDelete = null
                                ToolboxHub.deleteScanForever(
                                    context, scan.uris) {
                                    tick++
                                }
                                tick++
                            }
                        }
                    )
                }
            }
        }
        HudUndoBar(undo) { undo = null }
        OpenInAppReveal(revealOpenInApp)
    }
}

private fun scanDateLabel(modifiedMs: Long): String {
    if (modifiedMs <= 0L) return ""
    return java.text.SimpleDateFormat(
        "d MMM · h:mm a", java.util.Locale.ENGLISH
    ).format(java.util.Date(modifiedMs))
}

@Composable
private fun ScanRow(
    item: ToolboxHub.ScanItem,
    inBin: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onDelete: () -> Unit,
    onRestore: () -> Unit,
    onDeleteForever: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(alertFill(0.06f))
            .border(
                1.dp, pureBlackInnerBorder(0.07f),
                RoundedCornerShape(20.dp))
            .combinedClickable(
                interactionSource = remember(item.uri, inBin) {
                    MutableInteractionSource()
                },
                indication = null,
                onClick = onTap,
                onLongClick = onLongPress
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ScanThumb(item, 52.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                ScanLogic.displayTitle(item.name),
                style = cardText(
                    14.5f, FontWeight.SemiBold,
                    Color.White.copy(
                        alpha = if (inBin) 0.75f else 0.95f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                listOf(
                    if (item.isPdf) "PDF" else "Photo",
                    scanDateLabel(item.modifiedMs)
                ).filter { it.isNotBlank() }
                    .joinToString(" · "),
                style = cardText(
                    12f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.55f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (inBin) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HudPill("Restore", Color(0xFF30D158)) {
                    onRestore()
                }
                HudPill("Delete", Color(0xFFFF453A)) {
                    onDeleteForever()
                }
            }
        } else {
            HudPill("Delete", Color(0xFFFF453A)) { onDelete() }
        }
    }
}

/** Sampled thumbnail on IO; glyph placeholder until ready
 *  (and if the file is unreadable). */
@Composable
private fun ScanThumb(
    item: ToolboxHub.ScanItem,
    size: androidx.compose.ui.unit.Dp
) {
    val context = LocalContext.current
    val bitmap by produceState<android.graphics.Bitmap?>(
        // Cached thumbnail on first frame; async decode
        // only on a cache miss.
        ToolboxHub.cachedThumbnail(item), item.thumbUri
    ) {
        value = withContext(Dispatchers.IO) {
            ToolboxHub.scanThumbnail(context, item)
        }
    }
    Box(
        Modifier.size(size)
            .clip(RoundedCornerShape(14.dp))
            .background(alertFill(0.08f)),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            GlyphIcon(
                if (item.isPdf) Glyph.DOC else Glyph.IMAGE,
                Color(0xFF30D158).copy(alpha = 0.8f), 20.dp)
        }
        if (item.isPdf) {
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(
                    "PDF",
                    style = cardText(
                        9f, FontWeight.Bold, Color.White),
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Viewer chrome (v4.2.38, Apple Photos pattern):
 * content fills the frame, floating glass top bar
 * clear of the status bar, floating bottom action
 * bar, single tap hides/shows chrome. Shared by
 * HUD viewer and app Library viewer.
 */
@Composable
internal fun ViewerTopBar(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(Color.Black.copy(alpha = 0.42f))
            .border(
                1.dp, pureBlackInnerBorder(0.14f),
                RoundedCornerShape(26.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape)
                .background(alertFill(0.12f))
                .noRippleClick("viewer_back") { onBack() },
            contentAlignment = Alignment.Center
        ) {
            GlyphIcon(
                Glyph.ARROW_BACK, Color.White, 18.dp)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = cardText(
                    15f, FontWeight.Bold, Color.White),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = cardText(
                        12f, FontWeight.Medium,
                        Color.White.copy(alpha = 0.65f),
                        tabular = true),
                    maxLines = 1
                )
            }
        }
        Spacer(Modifier.width(8.dp))
    }
}

@Composable
internal fun ViewerBottomBar(
    onShare: () -> Unit,
    onInfo: () -> Unit,
    onDelete: () -> Unit,
    onOpen: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier.clip(RoundedCornerShape(28.dp))
            .background(Color.Black.copy(alpha = 0.42f))
            .border(
                1.dp, pureBlackInnerBorder(0.14f),
                RoundedCornerShape(28.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ViewerAction(Glyph.UPLOAD, "Share", Color.White) {
            onShare()
        }
        if (onOpen != null) {
            ViewerAction(
                Glyph.NORTH_EAST, "Open", Color.White) {
                onOpen()
            }
        }
        ViewerAction(Glyph.INFO, "Info", Color.White) {
            onInfo()
        }
        ViewerAction(
            Glyph.TRASH, "Delete", Color(0xFFFF453A)) {
            onDelete()
        }
    }
}

@Composable
private fun ViewerAction(
    glyph: Glyph,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Column(
        Modifier.width(62.dp)
            .clip(RoundedCornerShape(20.dp))
            .noRippleClick("viewer_action") { onClick() }
            .padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        GlyphIcon(glyph, tint, 21.dp)
        Spacer(Modifier.height(2.dp))
        Text(
            label,
            style = cardText(11f, FontWeight.SemiBold, tint),
            maxLines = 1
        )
    }
}

/** Info card floating above the bottom bar. */
@Composable
internal fun ViewerInfoCard(
    lines: List<Pair<String, String>>,
    modifier: Modifier = Modifier
) {
    Column(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .border(
                1.dp, pureBlackInnerBorder(0.14f),
                RoundedCornerShape(22.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        lines.forEach { (k, v) ->
            Row {
                Text(
                    k,
                    style = cardText(
                        13f, FontWeight.Medium,
                        Color.White.copy(alpha = 0.55f)),
                    modifier = Modifier.width(72.dp),
                    maxLines = 1
                )
                Text(
                    v,
                    style = cardText(
                        13f, FontWeight.SemiBold,
                        Color.White, tabular = true),
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** In-HUD viewer: full-frame image/PDF, floating
 *  glass chrome, tap hides/shows, swipe changes
 *  file at 1x, pinch zoom + pan when zoomed. */
@Composable
internal fun ScanViewer(
    item: ToolboxHub.ScanItem,
    onBack: () -> Unit,
    onDelete: () -> Unit,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit = {},
    onSwipe: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    var page by remember(item.uri) { mutableIntStateOf(0) }
    var chrome by remember(item.uri) {
        mutableStateOf(true)
    }
    var showInfo by remember(item.uri) {
        mutableStateOf(false)
    }
    val pageCount by produceState(0, item.uri) {
        value = if (item.isPdf) {
            withContext(Dispatchers.IO) {
                ToolboxHub.pdfPageCount(context, item.uri)
            }
        } else 1
    }
    val loadedBitmap by produceState<
        Pair<Boolean, android.graphics.Bitmap?>>(
        false to null, item.uri, page
    ) {
        value = true to withContext(Dispatchers.IO) {
            if (item.isPdf) {
                ToolboxHub.renderPdfPage(
                    context, item.uri, page, 1600)
            } else {
                ToolboxHub.decodeScanBitmap(
                    context, item.uri, item.name, 2048)
            }
        }
    }
    val bitmap = loadedBitmap.second
    Box(
        Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
    ) {
        val bmp = bitmap
        when {
            bmp != null -> ZoomableBitmap(
                bmp, key = "${item.uri}@$page",
                onSwipe = onSwipe,
                onTap = {
                    chrome = !chrome
                    if (!chrome) showInfo = false
                })
            loadedBitmap.first -> Text(
                "Could not open this scan",
                style = cardText(
                    14f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.6f)),
                modifier = Modifier.align(Alignment.Center))
            else -> Text(
                "Opening…",
                style = cardText(
                    14f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.6f)),
                modifier = Modifier.align(Alignment.Center))
        }
        AnimatedVisibility(
            visible = chrome,
            enter = fadeIn(tween(200)) +
                slideInVertically(tween(240)) { -it / 2 },
            exit = fadeOut(tween(160)) +
                slideOutVertically(tween(200)) { -it / 2 },
            modifier = Modifier.align(Alignment.TopCenter)
                .padding(
                    start = 14.dp, end = 14.dp, top = 14.dp)
        ) {
            ViewerTopBar(
                title = ScanLogic.displayTitle(item.name),
                subtitle = listOf(
                    if (item.isPdf) "PDF" else "Photo",
                    scanDateLabel(item.modifiedMs)
                ).filter { it.isNotBlank() }
                    .joinToString(" · "),
                onBack = onBack
            )
        }
        Column(
            Modifier.align(Alignment.BottomCenter)
                .padding(
                    start = 14.dp, end = 14.dp, bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AnimatedVisibility(
                visible = chrome && showInfo,
                enter = fadeIn(tween(200)) +
                    slideInVertically(tween(240)) { it / 2 },
                exit = fadeOut(tween(140))
            ) {
                Column {
                    ViewerInfoCard(listOf(
                        "Name" to item.name,
                        "Type" to
                            if (item.isPdf) "PDF" else "Photo",
                        "Date" to
                            scanDateLabel(item.modifiedMs)
                                .ifBlank { "—" }
                    ) + if (item.isPdf && pageCount > 1) {
                        listOf(
                            "Pages" to
                                "${page + 1} / $pageCount")
                    } else emptyList())
                    Spacer(Modifier.height(10.dp))
                }
            }
            if (item.isPdf && pageCount > 1 && chrome) {
                Row(
                    verticalAlignment =
                        Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    HudPill(
                        "‹ Prev",
                        Color.White.copy(
                            alpha = if (page > 0) {
                                0.9f
                            } else 0.35f)
                    ) {
                        page = ScanLogic.clampPage(
                            page - 1, pageCount)
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(
                        "${page + 1} / $pageCount",
                        style = cardText(
                            13.5f, FontWeight.SemiBold,
                            Color.White.copy(alpha = 0.85f),
                            tabular = true),
                        maxLines = 1
                    )
                    Spacer(Modifier.width(14.dp))
                    HudPill(
                        "Next ›",
                        Color.White.copy(
                            alpha = if (
                                page < pageCount - 1
                            ) 0.9f else 0.35f)
                    ) {
                        page = ScanLogic.clampPage(
                            page + 1, pageCount)
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            AnimatedVisibility(
                visible = chrome,
                enter = fadeIn(tween(200)) +
                    slideInVertically(tween(240)) { it / 2 },
                exit = fadeOut(tween(160)) +
                    slideOutVertically(tween(200)) { it / 2 }
            ) {
                ViewerBottomBar(
                    onShare = onShare,
                    onInfo = { showInfo = !showInfo },
                    onDelete = onDelete,
                    onOpen = onOpenExternal
                )
            }
        }
    }
}
/**
 * Gallery viewer gestures (v4.2.38 root-cause fix):
 * the old detectTransformGestures consumed EVERY
 * single-finger drag at 1x, so the app pager never
 * received swipes and HUD swipe starved. Now:
 *  - 1x, pagerMode (app Library): horizontal drags
 *    are NOT consumed here; HorizontalPager owns them.
 *  - 1x, HUD: drag follows the finger, release past
 *    threshold (or fling) changes file, else snaps.
 *  - zoomed: one finger pans (consumed), two fingers
 *    pinch-zoom + pan. Double-tap toggles 1x/2.5x.
 */
@Composable
internal fun ZoomableBitmap(
    bitmap: android.graphics.Bitmap,
    key: String,
    onSwipe: (Int) -> Unit = {},
    pagerMode: Boolean = false,
    onTap: () -> Unit = {}
) {
    var zoom by remember(key) { mutableStateOf(1f) }
    var offsetX by remember(key) { mutableStateOf(0f) }
    var offsetY by remember(key) { mutableStateOf(0f) }
    var dragX by remember(key) { mutableStateOf(0f) }
    var viewportW by remember(key) { mutableIntStateOf(0) }
    var viewportH by remember(key) { mutableIntStateOf(0) }
    val swipeNow = rememberUpdatedState(onSwipe)
    fun clampOffsets() {
        offsetX = ScanLogic.clampPan(
            offsetX, zoom, viewportW.toFloat())
        offsetY = ScanLogic.clampPan(
            offsetY, zoom, viewportH.toFloat())
    }
    // Snap-back after a sub-threshold HUD drag.
    val shownDragX by animateFloatAsState(
        targetValue = dragX,
        animationSpec = spring(
            dampingRatio = 0.85f, stiffness = 420f),
        label = "viewerDragX"
    )
    Box(
        Modifier.fillMaxSize()
            .clipToBounds()
            .onSizeChanged {
                viewportW = it.width
                viewportH = it.height
            }
            .pointerInput(key) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        zoom = if (zoom > 1f) 1f else 2.5f
                        if (zoom == 1f) {
                            offsetX = 0f; offsetY = 0f
                        }
                        clampOffsets()
                    }
                )
            }
            .pointerInput(key + "gallery", pagerMode) {
                val slop = viewConfiguration.touchSlop
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown(
                            requireUnconsumed = false)
                        var lastPos = down.position
                        var lastTime = down.uptimeMillis
                        var velocityX = 0f
                        var horizontalLock = false
                        var pinchDist = 0f
                        var pinchCentroid = Offset.Zero
                        var finished = false
                        while (!finished) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes
                                .filter { it.pressed }
                            if (pressed.isEmpty()) {
                                // Release: decide HUD swipe.
                                if (!pagerMode &&
                                    zoom <= 1f &&
                                    horizontalLock
                                ) {
                                    val threshold =
                                        64.dp.toPx()
                                    val fling =
                                        900.dp.toPx()
                                    when {
                                        dragX <= -threshold ||
                                            velocityX <=
                                            -fling ->
                                            swipeNow.value(1)
                                        dragX >= threshold ||
                                            velocityX >=
                                            fling ->
                                            swipeNow.value(-1)
                                    }
                                }
                                dragX = 0f
                                finished = true
                                break
                            }
                            if (pressed.size >= 2) {
                                // Pinch zoom + pan.
                                val a = pressed[0].position
                                val b = pressed[1].position
                                val dist = (a - b)
                                    .getDistance()
                                val centroid = (a + b) / 2f
                                if (pinchDist > 0f) {
                                    zoom = ScanLogic
                                        .clampZoom(
                                            zoom * dist /
                                                pinchDist)
                                    if (zoom <= 1f) {
                                        offsetX = 0f
                                        offsetY = 0f
                                    } else {
                                        offsetX +=
                                            centroid.x -
                                                pinchCentroid.x
                                        offsetY +=
                                            centroid.y -
                                                pinchCentroid.y
                                        clampOffsets()
                                    }
                                }
                                pinchDist = dist
                                pinchCentroid = centroid
                                dragX = 0f
                                pressed.forEach {
                                    it.consume()
                                }
                                lastPos = centroid
                                continue
                            }
                            pinchDist = 0f
                            val change = pressed[0]
                            val delta =
                                change.position - lastPos
                            val dt = (change.uptimeMillis -
                                lastTime).coerceAtLeast(1L)
                            velocityX = delta.x * 1000f / dt
                            lastPos = change.position
                            lastTime = change.uptimeMillis
                            if (zoom > 1f) {
                                // Zoomed: pan owns drag.
                                offsetX += delta.x
                                offsetY += delta.y
                                clampOffsets()
                                change.consume()
                            } else if (!pagerMode) {
                                // HUD 1x: follow finger
                                // once clearly horizontal;
                                // vertical stays free.
                                val total =
                                    change.position -
                                        down.position
                                if (!horizontalLock &&
                                    kotlin.math.abs(total.x) >
                                    slop &&
                                    kotlin.math.abs(total.x) >
                                    kotlin.math.abs(total.y)
                                ) {
                                    horizontalLock = true
                                }
                                if (horizontalLock) {
                                    dragX = total.x
                                    change.consume()
                                }
                            }
                            // pagerMode 1x: consume
                            // nothing — pager swipes.
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().padding(8.dp)
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = offsetX + shownDragX
                    translationY = offsetY
                }
        )
    }
}

/**
 * Storage HUD (v4.2.33): file-manager tabs All / Photos
 * / Links / Documents. Derived from saved scans + pin
 * history (+ explicit storage refs), viewed in-HUD,
 * delete -> Bin with Undo. Minimalist, no redirect on
 * tap (Open is explicit in the viewer / long-press).
 */
private data class StorageRow(
    val tab: StorageLogic.Tab,
    val title: String,
    val subtitle: String,
    val scan: ToolboxHub.ScanItem? = null,
    val viewScan: ToolboxHub.ScanItem? = null,
    val pinText: String? = null,
    val url: String? = null,
    val ref: StorageLogic.Entry? = null,
    /** Copies this row owns: JPG copies for a Photos
     *  row, PDF copies for a Documents row — deleting
     *  one never deletes the other. */
    val deleteUris: List<String> = emptyList()
) {
    val rowKey: String
        get() = when {
            scan != null ->
                "scan:$tab:${deleteUris.firstOrNull()}"
            pinText != null -> "pin:$pinText"
            ref != null -> "ref:${ref.ref}"
            else -> "row:$title:$subtitle"
        }
}

@Composable
private fun StorageHud(card: CardData) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    // Observable index: cached rows instantly, background
    // refresh recomposes this when it lands.
    val scans = ToolboxHub.scans
    var tab by remember {
        mutableStateOf(StorageLogic.Tab.ALL)
    }
    // Settings Library can deep-open straight to Bin.
    var showBin by remember(card.extra["showBin"]) {
        mutableStateOf(card.extra["showBin"] == "true")
    }
    var viewingScan by remember {
        mutableStateOf<ToolboxHub.ScanItem?>(null)
    }
    var viewingRow by remember { mutableStateOf<StorageRow?>(null) }
    var undo by remember { mutableStateOf<HudUndo?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var pendingDelete by remember {
        mutableStateOf<PendingHudDelete?>(null)
    }
    // Long-press a file to select; tap toggles more.
    var selected by remember {
        mutableStateOf<Set<String>>(emptySet())
    }
    val binScans = remember(tick, showBin) {
        ToolboxHub.scanBinItems()
    }
    val pins = remember(tick) { Prefs.pinHistory }
    val refs = remember(tick) { Prefs.storageRefs }
    val binPins = remember(tick, showBin) { Prefs.pinBin }
        .filter {
            StorageLogic.classifyPin(it) !=
                StorageLogic.PinKind.NOTE
        }

    fun snapshotUndo(label: String): HudUndo {
        val pins = Prefs.pinHistory
        val pinBin = Prefs.pinBin
        val scanBin = Prefs.scanBin
        val refs = Prefs.storageRefs
        return HudUndo(label) {
            ToolboxHub.setPins(pins, pinBin)
            Prefs.scanBin = scanBin
            Prefs.storageRefs = refs
            ToolboxHub.loadScans(context)
            tick++
        }
    }

    fun applyDelete(row: StorageRow) {
        when {
            row.scan != null -> ToolboxHub.deleteScan(
                row.scan,
                row.deleteUris.ifEmpty { row.scan.uris })
            row.pinText != null ->
                ToolboxHub.deletePin(row.pinText)
            row.ref != null ->
                ToolboxHub.binStorageRef(row.title, row.ref)
        }
    }

    fun deleteRows(rowsToDelete: List<StorageRow>) {
        if (rowsToDelete.isEmpty()) return
        val undoBar = snapshotUndo(
            if (rowsToDelete.size == 1) "Moved to Bin"
            else "${rowsToDelete.size} moved to Bin")
        rowsToDelete.forEach { applyDelete(it) }
        viewingScan = null
        viewingRow = null
        selected = emptySet()
        tick++
        undo = undoBar
    }

    fun confirmDeleteRow(row: StorageRow) {
        pendingDelete = PendingHudDelete(
            "Delete \"${row.title}\"?",
            "It will move to the Bin."
        ) {
            pendingDelete = null
            deleteRows(listOf(row))
        }
    }

    val scanToView = viewingScan
    if (scanToView != null) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                ScanViewer(
                    item = scanToView,
                    onBack = {
                        viewingScan = null
                        viewingRow = null
                    },
                    onDelete = {
                        // Original row (pin/ref/scan), so
                        // delete hits only this file's
                        // copies (JPG or PDF, not both).
                        confirmDeleteRow(
                            viewingRow ?: StorageRow(
                                StorageLogic.Tab.ALL,
                                ScanLogic.displayTitle(
                                    scanToView.name),
                                "", scan = scanToView,
                                deleteUris = scanToView.uris))
                    },
                    onOpenExternal = {
                        ToolboxHub.openScanExternal(
                            context, scanToView)
                    },
                    onShare = {
                        ToolboxHub.shareScan(context, scanToView)
                    },
                    onSwipe = { dir ->
                        val items = scans.flatMap { s ->
                            listOfNotNull(
                                if (ScanLogic.kind(s.thumbName) ==
                                    ScanLogic.Kind.IMAGE) {
                                    s.copy(name = s.thumbName,
                                        uri = s.thumbUri)
                                } else null,
                                if (s.isPdf) s else null)
                        }
                        val i = items.indexOfFirst {
                            it.uri == scanToView.uri
                        }
                        val next = items.getOrNull(i + dir)
                        if (next != null) {
                            viewingScan = next
                            viewingRow = null
                        }
                    }
                )
            }
            DeleteConfirmPopup(pendingDelete) {
                pendingDelete = null
            }
        }
        return
    }
    val rowToView = viewingRow
    if (rowToView != null) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                StorageTextViewer(
                    row = rowToView,
                    onBack = { viewingRow = null },
                    onDelete = { confirmDeleteRow(rowToView) }
                )
            }
            DeleteConfirmPopup(pendingDelete) {
                pendingDelete = null
            }
        }
        return
    }

    // ---- Derive rows (pins + scans + explicit refs) ----
    val linkRows = mutableListOf<StorageRow>()
    val docRows = mutableListOf<StorageRow>()
    val photoRows = mutableListOf<StorageRow>()
    for (scan in scans) {
        if (ScanLogic.kind(scan.thumbName) ==
            ScanLogic.Kind.IMAGE
        ) {
            photoRows += StorageRow(
                StorageLogic.Tab.PHOTOS,
                ScanLogic.displayTitle(scan.name),
                listOf(
                    "Photo", scanDateLabel(scan.modifiedMs))
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
                scan = scan,
                viewScan = scan.copy(
                    name = scan.thumbName, uri = scan.thumbUri),
                deleteUris = scan.imageUris
            )
        }
        if (scan.isPdf) {
            docRows += StorageRow(
                StorageLogic.Tab.DOCUMENTS,
                ScanLogic.displayTitle(scan.name),
                listOf(
                    "PDF", scanDateLabel(scan.modifiedMs))
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
                scan = scan, viewScan = scan,
                deleteUris = scan.pdfUris
            )
        }
    }
    val seenUrls = mutableSetOf<String>()
    for (pin in pins) {
        when (StorageLogic.classifyPin(pin)) {
            StorageLogic.PinKind.LINK -> {
                val url = StorageLogic.extractUrl(pin)
                if (url != null && seenUrls.add(url)) {
                    linkRows += StorageRow(
                        StorageLogic.Tab.LINKS,
                        StorageLogic.pinTitle(pin), url,
                        pinText = pin, url = url)
                }
            }
            StorageLogic.PinKind.DOCUMENT -> {
                val uri = StorageLogic.extractUri(pin)
                // Same file as a scan row: one row only
                // (deleting it also removes this ref).
                if (uri != null &&
                    scans.any { uri in it.uris }
                ) continue
                docRows += StorageRow(
                    StorageLogic.Tab.DOCUMENTS,
                    StorageLogic.pinTitle(pin),
                    uri ?: "Saved document",
                    pinText = pin, url = uri,
                    viewScan = uri?.let {
                        val ext = it.substringAfterLast(
                            '.', "pdf").substringBefore('?')
                            .lowercase()
                        ToolboxHub.ScanItem(
                            StorageLogic.pinTitle(pin) + "." +
                                if (ext in setOf(
                                        "pdf", "jpg", "jpeg",
                                        "png", "webp")
                                ) ext else "pdf",
                            it, 0L)
                    })
            }
            StorageLogic.PinKind.NOTE -> { /* not Storage */ }
        }
    }
    for (ref in refs) {
        when (StorageLogic.tabOf(ref.kind)) {
            StorageLogic.Tab.LINKS -> {
                if (seenUrls.add(ref.ref)) {
                    linkRows += StorageRow(
                        StorageLogic.Tab.LINKS,
                        ref.title.ifBlank {
                            StorageLogic.pinTitle(ref.ref)
                        },
                        ref.ref, url = ref.ref, ref = ref)
                }
            }
            StorageLogic.Tab.PHOTOS -> {
                if (scans.none { ref.ref in it.uris }) {
                    val item = ToolboxHub.ScanItem(
                        ref.title.ifBlank { "Photo" } + ".jpg",
                        ref.ref, ref.addedMs)
                    photoRows += StorageRow(
                        StorageLogic.Tab.PHOTOS,
                        ref.title.ifBlank { "Photo" },
                        listOf(
                            "Photo",
                            scanDateLabel(ref.addedMs))
                            .filter { it.isNotBlank() }
                            .joinToString(" · "),
                        viewScan = item, ref = ref)
                }
            }
            else -> {
                if (scans.none { ref.ref in it.uris }) {
                    val item = ToolboxHub.ScanItem(
                        ref.title.ifBlank { "Document" } +
                            ".pdf",
                        ref.ref, ref.addedMs)
                    docRows += StorageRow(
                        StorageLogic.Tab.DOCUMENTS,
                        ref.title.ifBlank { "Document" },
                        listOf(
                            "Document",
                            scanDateLabel(ref.addedMs))
                            .filter { it.isNotBlank() }
                            .joinToString(" · "),
                        viewScan = item, ref = ref)
                }
            }
        }
    }
    val rows = when (tab) {
        StorageLogic.Tab.ALL ->
            linkRows + photoRows + docRows
        StorageLogic.Tab.PHOTOS -> photoRows
        StorageLogic.Tab.LINKS -> linkRows
        StorageLogic.Tab.DOCUMENTS -> docRows
    }
    val binCount = binScans.size + binPins.size

    Column(
        Modifier.fillMaxSize().padding(
            horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .background(alertFill(0.08f))
                    .noRippleClick("storage_back") {
                        when {
                            selected.isNotEmpty() ->
                                selected = emptySet()
                            showBin -> showBin = false
                            else -> ToolboxHub.backToGrid()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    Glyph.ARROW_BACK,
                    Color.White.copy(alpha = 0.85f), 18.dp)
            }
            Spacer(Modifier.width(12.dp))
            Text(
                when {
                    selected.isNotEmpty() && !showBin ->
                        "${selected.size} selected"
                    showBin -> "Bin"
                    else -> "Storage"
                },
                style = cardText(
                    17f, FontWeight.Bold, Color.White),
                modifier = Modifier.weight(1f)
            )
            if (selected.isNotEmpty() && !showBin) {
                HudPill(
                    "Cancel",
                    Color.White.copy(alpha = 0.85f)
                ) { selected = emptySet() }
                Spacer(Modifier.width(8.dp))
                HudPill("Delete", Color(0xFFFF453A)) {
                    val chosen = rows.filter {
                        it.rowKey in selected
                    }
                    pendingDelete = PendingHudDelete(
                        "Delete ${chosen.size} " +
                            if (chosen.size == 1) "file?"
                            else "files?",
                        "They will move to the Bin."
                    ) {
                        pendingDelete = null
                        deleteRows(chosen)
                    }
                }
                Spacer(Modifier.width(8.dp))
            }
            if (showBin && binCount > 0) {
                HudPill("Empty bin", Color(0xFFFF453A)) {
                    confirmEmpty = true
                }
                Spacer(Modifier.width(8.dp))
            }
            HudPill(
                if (showBin) "Storage"
                else if (binCount == 0) "Bin"
                else "Bin · $binCount",
                Color.White.copy(alpha = 0.85f)
            ) {
                showBin = !showBin
                confirmEmpty = false
                pendingDelete = null
                selected = emptySet()
            }
        }
        Spacer(Modifier.height(12.dp))
        BinConfirmPopup(confirmEmpty,
            onCancel = { confirmEmpty = false },
            onConfirm = {
                ToolboxHub.emptyScanBin(context) { tick++ }
                binPins.forEach {
                    ToolboxHub.deletePinForever(it)
                }
                confirmEmpty = false
                pendingDelete = null
                tick++
            })
        DeleteConfirmPopup(pendingDelete) {
            pendingDelete = null
        }
        if (!showBin) {
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(
                        Color.White.copy(alpha = 0.07f))
                    .border(
                        1.dp,
                        pureBlackInnerBorder(0.08f),
                        RoundedCornerShape(22.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(
                    StorageLogic.Tab.ALL to "All",
                    StorageLogic.Tab.PHOTOS to "Photos",
                    StorageLogic.Tab.LINKS to "Links",
                    StorageLogic.Tab.DOCUMENTS to "Documents"
                ).forEach { (value, label) ->
                    val isTab = tab == value
                    Box(
                        Modifier.weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(
                                if (isTab) Color.White
                                else Color.Transparent)
                            .noRippleClick(
                                "storage_tab_$label") {
                                tab = value
                                selected = emptySet()
                            }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            label,
                            style = cardText(
                                13.5f, FontWeight.SemiBold,
                                if (isTab) Color.Black
                                else Color.White.copy(
                                    alpha = 0.8f)),
                            maxLines = 1
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        when {
            showBin && binCount == 0 -> StorageEmpty(
                "Bin is empty", Modifier.weight(1f))
            // Empty is empty immediately — the background
            // refresh fills rows in if it finds any, but
            // this never sits on a Loading state.
            !showBin && rows.isEmpty() -> StorageEmpty(
                "No files", Modifier.weight(1f))
            showBin -> LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(binScans, key = { it.uri }) { scan ->
                    ScanRow(
                        item = scan, inBin = true,
                        onTap = {}, onLongPress = {},
                        onDelete = {},
                        onRestore = {
                            ToolboxHub.restoreScan(scan.uris)
                            ToolboxHub.loadScans(context)
                            pendingDelete = null
                            tick++
                        },
                        onDeleteForever = {
                            pendingDelete = PendingHudDelete(
                                "Delete forever?",
                                "This file will be deleted " +
                                    "forever.",
                                confirmLabel = "Delete forever"
                            ) {
                                pendingDelete = null
                                ToolboxHub.deleteScanForever(
                                    context, scan.uris) {
                                    tick++
                                }
                                tick++
                            }
                        }
                    )
                }
                items(binPins, key = { "pin:$it" }) { pin ->
                    StoragePinBinRow(
                        pin = pin,
                        onRestore = {
                            ToolboxHub.restorePin(pin)
                            pendingDelete = null
                            tick++
                        },
                        onDeleteForever = {
                            pendingDelete = PendingHudDelete(
                                "Delete forever?",
                                "This will be deleted forever.",
                                confirmLabel = "Delete forever"
                            ) {
                                pendingDelete = null
                                ToolboxHub.deletePinForever(pin)
                                tick++
                            }
                        }
                    )
                }
            }
            else -> LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(rows, key = { it.rowKey }) { row ->
                    StorageListRow(
                        row = row,
                        selecting = selected.isNotEmpty(),
                        isSelected = row.rowKey in selected,
                        onTap = {
                            if (selected.isNotEmpty()) {
                                selected =
                                    if (row.rowKey in selected) {
                                        selected - row.rowKey
                                    } else {
                                        selected + row.rowKey
                                    }
                            } else {
                                viewingRow = row
                                val view = row.viewScan
                                viewingScan =
                                    if (view != null &&
                                        (row.pinText == null ||
                                            (row.url != null &&
                                                row.tab ==
                                                StorageLogic.Tab
                                                    .DOCUMENTS))
                                    ) view else null
                            }
                        },
                        onLongPress = {
                            // Long-press starts multi-select.
                            selected = selected + row.rowKey
                        },
                        onDelete = { confirmDeleteRow(row) }
                    )
                }
            }
        }
        HudUndoBar(undo) { undo = null }
    }
}

@Composable
private fun StorageEmpty(
    text: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier.size(64.dp).clip(CircleShape)
                .background(alertFill(0.07f)),
            contentAlignment = Alignment.Center
        ) {
            GlyphIcon(
                Glyph.FOLDER,
                Color.White.copy(alpha = 0.55f), 28.dp)
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text,
            style = cardText(
                15f, FontWeight.SemiBold,
                Color.White.copy(alpha = 0.75f)))
        Spacer(Modifier.height(3.dp))
        Text(
            "Scans and saved files will appear here.",
            style = cardText(
                12.5f, FontWeight.Medium,
                Color.White.copy(alpha = 0.45f)))
    }
}

@Composable
private fun StorageListRow(
    row: StorageRow,
    selecting: Boolean = false,
    isSelected: Boolean = false,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(alertFill(0.06f))
            .border(
                1.dp, pureBlackInnerBorder(0.07f),
                RoundedCornerShape(20.dp))
            .combinedClickable(
                interactionSource = remember(
                    row.title, row.subtitle) {
                    MutableInteractionSource()
                },
                indication = null,
                onClick = onTap,
                onLongClick = onLongPress
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selecting) {
            SelectCheckbox(isSelected)
            Spacer(Modifier.width(10.dp))
        }
        val thumbItem = row.viewScan
        if (thumbItem != null) {
            ScanThumb(thumbItem, 52.dp)
        } else {
            Box(
                Modifier.size(52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Color(0xFF64D2FF).copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    Glyph.NORTH_EAST, Color(0xFF64D2FF), 20.dp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                row.title,
                style = cardText(
                    14.5f, FontWeight.SemiBold,
                    Color.White.copy(alpha = 0.95f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                row.subtitle,
                style = cardText(
                    12f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.55f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!selecting) {
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(36.dp).clip(CircleShape)
                    .background(
                        Color(0xFFFF453A)
                            .copy(alpha = 0.14f))
                    .noRippleClick("storage_delete") {
                        onDelete()
                    },
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    Glyph.TRASH, Color(0xFFFF453A), 17.dp)
            }
        }
    }
}

@Composable
private fun StoragePinBinRow(
    pin: String,
    onRestore: () -> Unit,
    onDeleteForever: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(alertFill(0.06f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlyphIcon(
            if (StorageLogic.classifyPin(pin) ==
                StorageLogic.PinKind.LINK
            ) Glyph.NORTH_EAST else Glyph.DOC,
            Color.White.copy(alpha = 0.5f), 18.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                StorageLogic.pinTitle(pin),
                style = cardText(
                    14f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.8f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                pin,
                style = cardText(
                    12f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.5f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            HudPill("Restore", Color(0xFF30D158)) { onRestore() }
            HudPill("Delete", Color(0xFFFF453A)) {
                onDeleteForever()
            }
        }
    }
}

/** Link / document-note viewer inside the HUD. */
@Composable
private fun StorageTextViewer(
    row: StorageRow,
    onBack: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().padding(
            horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .background(alertFill(0.08f))
                    .noRippleClick("storage_viewer_back") {
                        onBack()
                    },
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    Glyph.ARROW_BACK,
                    Color.White.copy(alpha = 0.85f), 18.dp)
            }
            Spacer(Modifier.width(12.dp))
            Text(
                row.title,
                style = cardText(
                    16f, FontWeight.Bold, Color.White),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            HudPill("Delete", Color(0xFFFF453A)) { onDelete() }
        }
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier.fillMaxWidth().weight(1f)
                .clip(RoundedCornerShape(20.dp))
                .background(alertFill(0.06f))
                .border(
                    1.dp, pureBlackInnerBorder(0.08f),
                    RoundedCornerShape(20.dp))
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text(
                row.pinText ?: row.url ?: row.subtitle,
                style = cardText(
                    15f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.92f)),
                modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (row.url != null) {
                HudPill("Open", Color(0xFF64D2FF)) {
                    openStorageUrl(context, row.url)
                }
            }
            HudPill("Copy", Color.White.copy(alpha = 0.9f)) {
                val clipboard = context.getSystemService(
                    android.content.ClipboardManager::class.java)
                clipboard?.setPrimaryClip(
                    android.content.ClipData.newPlainText(
                        "storage",
                        row.url ?: row.pinText ?: row.title))
                Toast.makeText(
                    context, "Copied", Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
}

private fun openStorageUrl(context: Context, url: String) {
    val opened = BalLaunch.startActivity(
        context,
        Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_GRANT_READ_URI_PERMISSION))
    if (opened) {
        ToolboxHub.close()
    } else {
        ImportantPopupHub.show(
            context, "no_app_open", "No app to open this",
            "Install an app that can open it, then try again.")
    }
}

// ---------------- Countdown / Calendar (v4.2.31) ----------------
/** Calendar expanded card (v4.2.78): sky accent, date
 *  badge, title/time, lead progress — not an orange
 *  countdown clone. */
@Composable
private fun CalendarExpandedCard(
    card: CardData, condensed: Boolean
) {
    val sky = Color(0xFF5AC8FA)
    val startMs = card.extra["calendarStartMs"]
        ?.toLongOrNull() ?: 0L
    val endMs = card.extra["calendarEndMs"]
        ?.toLongOrNull() ?: startMs
    var minuteTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(card.id) {
        while (true) {
            val now = System.currentTimeMillis()
            delay(60_000L - (now % 60_000L) + 50L)
            minuteTick++
        }
    }
    @Suppress("UNUSED_EXPRESSION") minuteTick
    val now = System.currentTimeMillis()
    val progress = when {
        startMs <= 0L -> 0f
        now >= startMs -> {
            val span = (endMs - startMs).coerceAtLeast(1L)
            ((now - startMs).toFloat() / span)
                .coerceIn(0f, 1f)
        }
        else -> {
            // Lead window matches CalendarPillLogic (60m).
            val lead = CalendarPillLogic.DEFAULT_LEAD_MS
            (1f - (startMs - now).toFloat() / lead)
                .coerceIn(0f, 1f)
        }
    }
    val animatedProgress by animateFloatAsState(
        progress,
        spring(dampingRatio = 0.86f, stiffness = 300f),
        label = "calendarProgress")
    val cal = remember(startMs) {
        java.util.Calendar.getInstance().apply {
            if (startMs > 0L) timeInMillis = startMs
        }
    }
    val dayText = if (startMs > 0L)
        cal.get(java.util.Calendar.DAY_OF_MONTH).toString()
        else "–"
    val monthText = if (startMs > 0L) {
        java.text.SimpleDateFormat(
            "MMM", java.util.Locale.ENGLISH)
            .format(java.util.Date(startMs)).uppercase()
    } else ""
    CardShell(card, condensed) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    alertGradient(listOf(
                        Color(0xFF0A1E2E), Color(0xFF05070D)
                    ))
                )
            )
        )
        Row(
            Modifier.fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Date badge: day over month, sky glass.
            Column(
                Modifier.size(width = 52.dp, height = 56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(sky.copy(alpha = 0.16f))
                    .border(
                        1.dp, sky.copy(alpha = 0.45f),
                        RoundedCornerShape(16.dp)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    dayText,
                    style = cardText(
                        22f, FontWeight.Bold, sky,
                        tabular = true),
                    maxLines = 1, softWrap = false)
                if (monthText.isNotBlank()) {
                    Text(
                        monthText,
                        style = cardText(
                            10f, FontWeight.Bold,
                            sky.copy(alpha = 0.85f)),
                        maxLines = 1, softWrap = false)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    card.title,
                    style = cardText(17f, FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (card.subtitle.isNotBlank()) {
                    Text(
                        card.subtitle,
                        style = cardText(
                            13f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.70f),
                            tabular = true
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(7.dp))
                Box(
                    Modifier.fillMaxWidth().height(5.dp)
                        .clip(CircleShape)
                        .background(
                            Color.White.copy(alpha = 0.12f))
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(animatedProgress)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        sky,
                                        Color(0xFF64D2FF))))
                    )
                }
            }
            val pill = card.extra["pillText"].orEmpty()
            if (pill.isNotBlank()) {
                Spacer(Modifier.width(12.dp))
                Box(
                    Modifier.clip(CircleShape)
                        .background(sky.copy(alpha = 0.16f))
                        .border(
                            1.dp, sky.copy(alpha = 0.45f),
                            CircleShape)
                        .padding(
                            horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text(
                        pill,
                        style = cardText(
                            13f, FontWeight.Bold, sky,
                            tabular = true),
                        maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
fun CountdownCard(card: CardData, condensed: Boolean) {
    if (card.extra["calendar"] == "true") {
        CalendarExpandedCard(card, condensed)
        return
    }
    CardShell(card, condensed) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    alertGradient(listOf(Color(0xFF1A1206), Color(0xFF05070D)))
                )
            )
        )
        Row(
            Modifier.fillMaxSize().padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(48.dp).clip(CircleShape)
                    .background(Color(0xFFFF9F0A).copy(alpha = 0.16f))
                    .border(
                        1.dp,
                        Color(0xFFFF9F0A).copy(alpha = 0.5f),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(Glyph.CLOCK, Color(0xFFFF9F0A), 24.dp)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    card.title,
                    style = cardText(17f, FontWeight.SemiBold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (card.subtitle.isNotBlank()) {
                    Text(
                        card.subtitle,
                        style = cardText(
                            13.5f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.70f),
                            tabular = true
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Pomodoro setup HUD (v4.2.35): preset chips, four
 * steppers, one Start. Save a named preset from the
 * current numbers; user presets delete with the ×
 * on their chip. Everything stays in the island.
 */
@Composable
private fun PomodoroHud() {
    val context = LocalContext.current
    var userPresets by remember {
        mutableStateOf(Prefs.pomodoroPresets)
    }
    var preset by remember {
        mutableStateOf(PomodoroLogic.DEFAULT)
    }
    var name by remember {
        mutableStateOf(TextFieldValue("")) }
    var editing by remember { mutableStateOf(false) }
    val nameFocus = rememberHudTextFocus("toolbox")
    // Height hugs content: name-field space exists
    // only while editing a preset (v4.2.38). Leaving edit
    // mode is a clean keyboard dismiss, not just reply null.
    LaunchedEffect(editing) {
        ToolboxHub.setHudHeight(
            if (editing) HudLogic.POMODORO_EDIT_DP
            else HudLogic.POMODORO_DP)
        if (!editing) nameFocus.dismiss("pomodoro-edit-off")
    }
    val all = PomodoroLogic.BUILT_INS + userPresets
    RegisterCloseContext(
        "Save Pomodoro?",
        editing || name.text.isNotBlank() ||
            preset != PomodoroLogic.DEFAULT
    ) {
        if (editing) {
            val n = name.text.trim().ifBlank {
                "My preset ${userPresets.size + 1}" }
            val toSave = preset.copy(name = n, builtIn = false)
            userPresets = PomodoroLogic.saved(userPresets, toSave)
            Prefs.pomodoroPresets = userPresets
            preset = toSave
            name = TextFieldValue(""); editing = false
            true
        } else {
            PomodoroHub.start(context, preset); true
        }
    }
    Column(
        Modifier.fillMaxSize()
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(CircleShape)
                    .background(
                    Brush.radialGradient(listOf(
                        Color(0xFFFF453A).copy(alpha = 0.45f),
                        Color(0xFFFF453A).copy(alpha = 0.12f)))),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(Glyph.HOURGLASS, Color(0xFFFF453A), 19.dp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Pomodoro",
                    style = cardText(17f, FontWeight.Bold),
                    maxLines = 1
                )
                Text(
                    "Classic 25·5 — breaks help, tune to you",
                    style = cardText(
                        12f, FontWeight.Medium,
                        Color.White.copy(alpha = 0.6f)),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            CircleButton(
                Glyph.CLOSE, size = 36.dp,
                bg = Color.White.copy(alpha = 0.10f),
                glyphSize = 17.dp, id = "pomodoro_close"
            ) {
                ToolboxCloseGuard.requestClose {
                    ToolboxHub.close() }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            all.forEach { p ->
                val selected = p.name == preset.name &&
                    p.summary() == preset.summary()
                Row(
                    Modifier.clip(RoundedCornerShape(20.dp))
                        .background(
                            if (selected) Color(0xFFFF453A)
                            else Color.White.copy(alpha = 0.09f))
                        .border(
                            1.dp,
                            if (selected) Color(0xFFFF453A)
                            else Color.White.copy(alpha = 0.14f),
                            RoundedCornerShape(20.dp))
                        .noRippleClick("pomodoro_preset") {
                            preset = p; editing = false
                        }
                        .padding(
                            horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        p.name,
                        style = cardText(
                            13.5f, FontWeight.SemiBold,
                            if (selected) Color.White
                            else Color.White.copy(alpha = 0.9f)),
                        maxLines = 1
                    )
                    if (!p.builtIn) {
                        Spacer(Modifier.width(7.dp))
                        Box(
                            Modifier.size(18.dp).clip(CircleShape)
                                .background(
                                    Color.White.copy(alpha = 0.18f))
                                .noRippleClick(
                                    "pomodoro_preset_delete") {
                                    userPresets =
                                        PomodoroLogic.removed(
                                            userPresets, p.name)
                                    Prefs.pomodoroPresets =
                                        userPresets
                                    if (preset.name == p.name) {
                                        preset =
                                            PomodoroLogic.DEFAULT
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            GlyphIcon(
                                Glyph.CLOSE, Color.White, 11.dp)
                        }
                    }
                }
            }
            // + creates another preset (name field only
            // appears in this editing mode).
            Box(
                Modifier.clip(RoundedCornerShape(20.dp))
                    .background(
                        if (editing) Color(0xFFFF453A)
                        else Color.White.copy(alpha = 0.09f))
                    .border(
                        1.dp, pureBlackInnerBorder(0.14f),
                        RoundedCornerShape(20.dp))
                    .noRippleClick("pomodoro_preset_add") {
                        editing = true
                        name = TextFieldValue("")
                        preset = preset.copy(
                            name = "", builtIn = false)
                    }
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "+", style = cardText(
                        16f, FontWeight.Bold, Color.White),
                    maxLines = 1)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            preset.summary() + "  ·  focus · rest · long ×rounds",
            style = cardText(
                12f, FontWeight.Medium,
                Color.White.copy(alpha = 0.55f),
                tabular = true),
            maxLines = 1
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center
        ) {
            repeat(preset.rounds.coerceIn(1, 12)) { i ->
                Box(
                    Modifier.padding(horizontal = 3.dp)
                        .size(if (i == 0) 9.dp else 7.dp)
                        .clip(CircleShape)
                        .background(
                            if (i == 0) Color(0xFFFF453A)
                            else Color.White.copy(alpha = 0.22f)))
            }
        }
        Spacer(Modifier.height(6.dp))
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(
                    Brush.verticalGradient(listOf(
                        Color(0xFFFF453A).copy(alpha = 0.10f),
                        Color.White.copy(alpha = 0.04f))))
                .border(
                    1.dp, pureBlackInnerBorder(0.08f),
                    RoundedCornerShape(24.dp))
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
        PomodoroStepper("Focus", preset.focusMin, "min") {
            preset = preset.copy(focusMin = it).clamped()
        }
        PomodoroStepper("Rest", preset.restMin, "min") {
            preset = preset.copy(restMin = it).clamped()
        }
        PomodoroStepper("Long rest", preset.longRestMin, "min") {
            preset = preset.copy(longRestMin = it).clamped()
        }
        PomodoroStepper("Rounds", preset.rounds, "") {
            preset = preset.copy(rounds = it).clamped()
        }
        }
        Spacer(Modifier.weight(1f))
        if (editing) Row(
            verticalAlignment = Alignment.CenterVertically) {
            HudNameField(
                value = name,
                onValueChange = { name = it },
                placeholder = "Preset name",
                accent = Color(0xFFFF453A),
                focus = nameFocus,
                modifier = Modifier.weight(1f),
                maxChars = 24,
                testTag = "pomodoro_name"
            )
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier.height(44.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(alertFill(0.12f))
                    .noRippleClick("pomodoro_save_preset") {
                        val n = name.text.trim().ifBlank {
                            "My preset ${userPresets.size + 1}"
                        }
                        val toSave = preset.copy(
                            name = n, builtIn = false)
                        userPresets = PomodoroLogic.saved(
                            userPresets, toSave)
                        Prefs.pomodoroPresets = userPresets
                        preset = toSave
                        name = TextFieldValue("")
                        editing = false
                        nameFocus.dismiss("pomodoro-save")
                        Toast.makeText(
                            context, "Preset saved",
                            Toast.LENGTH_SHORT).show()
                    }
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Save",
                    style = cardText(14f, FontWeight.Bold),
                    maxLines = 1
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier.fillMaxWidth().height(52.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(
                    if (editing) Color.White.copy(alpha = 0.12f)
                    else Color(0xFFFF453A))
                .noRippleClick("pomodoro_start") {
                    if (editing) {
                        editing = false
                        nameFocus.dismiss("pomodoro-cancel")
                        preset = PomodoroLogic.DEFAULT
                    } else PomodoroHub.start(context, preset)
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                if (editing) "Cancel" else "Start focus",
                style = cardText(16f, FontWeight.Bold),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun PomodoroStepper(
    label: String, value: Int, unit: String,
    onChange: (Int) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = cardText(15f, FontWeight.Medium),
            modifier = Modifier.weight(1f),
            maxLines = 1
        )
        PomodoroStepButton("−") { onChange(value - 1) }
        Text(
            if (unit.isEmpty()) "$value" else "$value $unit",
            style = cardText(15f, FontWeight.Bold, tabular = true),
            modifier = Modifier.width(74.dp),
            textAlign = TextAlign.Center,
            maxLines = 1, softWrap = false
        )
        PomodoroStepButton("+") { onChange(value + 1) }
    }
}

@Composable
private fun PomodoroStepButton(
    text: String, onClick: () -> Unit
) {
    Box(
        Modifier.size(38.dp).clip(CircleShape)
            .background(alertFill(0.09f))
            .border(
                1.dp, pureBlackInnerBorder(0.14f),
                CircleShape)
            .noRippleClick("pomodoro_step") { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = cardText(19f, FontWeight.Bold),
            maxLines = 1
        )
    }
}

/**
 * Timer HUD (v4.2.38): wheel picker HH:MM:SS +
 * frequently used named timers + Add, all in the
 * island — play starts the island timer, the app
 * never opens. Replaces fixed Timer 1m/5m tiles.
 */
@Composable
private fun TimerHud() {
    val context = LocalContext.current
    var hours by remember { mutableIntStateOf(0) }
    var minutes by remember { mutableIntStateOf(0) }
    var seconds by remember { mutableIntStateOf(0) }
    var frequent by remember {
        mutableStateOf(Prefs.frequentTimers)
    }
    var adding by remember { mutableStateOf(false) }
    var name by remember {
        mutableStateOf(TextFieldValue("")) }
    val nameFocus = rememberHudTextFocus("toolbox")
    LaunchedEffect(adding) {
        if (!adding) nameFocus.dismiss("timer-add-off")
    }
    val total = TimerLogic.totalSeconds(
        hours, minutes, seconds)
    RegisterCloseContext(
        "Save timer?", total > 0 || name.text.isNotBlank()
    ) {
        when {
            adding && name.text.isNotBlank() &&
                total > 0 -> {
                frequent = TimerLogic.added(
                    frequent, name.text, total)
                Prefs.frequentTimers = frequent
                adding = false
                name = TextFieldValue(""); true
            }
            total > 0 -> {
                ToolboxHub.startTimer(context, total); true
            }
            else -> false
        }
    }
    Column(
        Modifier.fillMaxSize()
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(CircleShape)
                    .background(
                        Brush.radialGradient(listOf(
                            Color(0xFFFF9F0A)
                                .copy(alpha = 0.45f),
                            Color(0xFFFF9F0A)
                                .copy(alpha = 0.12f)))),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    Glyph.HOURGLASS, Color(0xFFFF9F0A),
                    19.dp)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                "Timer",
                style = cardText(17f, FontWeight.Bold),
                modifier = Modifier.weight(1f),
                maxLines = 1
            )
            CircleButton(
                Glyph.CLOSE, size = 36.dp,
                bg = Color.White.copy(alpha = 0.10f),
                glyphSize = 17.dp, id = "timer_close"
            ) {
                ToolboxCloseGuard.requestClose {
                    ToolboxHub.close() }
            }
        }
        Spacer(Modifier.height(10.dp))
        // Wheel picker, reference style: centre row
        // bright, neighbours faded, colons between.
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TimerWheel(0..23, hours, { hours = it })
            TimerColon()
            TimerWheel(0..59, minutes, { minutes = it })
            TimerColon()
            TimerWheel(0..59, seconds, { seconds = it })
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Frequently used timers",
                style = cardText(
                    14f, FontWeight.SemiBold,
                    Color.White.copy(alpha = 0.85f)),
                modifier = Modifier.weight(1f),
                maxLines = 1
            )
            Text(
                "Add",
                style = cardText(
                    14f, FontWeight.Bold,
                    Color(0xFFFF9F0A)),
                modifier = Modifier
                    .noRippleClick("timer_add") {
                        adding = !adding
                        if (!adding) {
                            nameFocus.dismiss("timer-add-off")
                        }
                        name = TextFieldValue("")
                    }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                maxLines = 1
            )
        }
        Spacer(Modifier.height(8.dp))
        if (adding) {
            Row(
                verticalAlignment =
                    Alignment.CenterVertically) {
                HudNameField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = "Timer name",
                    accent = Color(0xFFFF9F0A),
                    focus = nameFocus,
                    modifier = Modifier.weight(1f),
                    maxChars = 28,
                    testTag = "timer_name"
                )
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier.height(44.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFFFF9F0A))
                        .noRippleClick("timer_add_save") {
                            frequent = TimerLogic.added(
                                frequent, name.text, total)
                            Prefs.frequentTimers = frequent
                            adding = false
                            nameFocus.dismiss("timer-save")
                            name = TextFieldValue("")
                            Toast.makeText(
                                context, "Timer saved",
                                Toast.LENGTH_SHORT).show()
                        }
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Save " +
                            TimerLogic.formatHms(total),
                        style = cardText(
                            14f, FontWeight.Bold,
                            Color.Black, tabular = true),
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        Column(
            Modifier.fillMaxWidth().weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement =
                Arrangement.spacedBy(8.dp)
        ) {
            if (frequent.isEmpty()) {
                Text(
                    "No saved timers. Set the wheel, tap Add.",
                    style = cardText(
                        13f, FontWeight.Medium,
                        Color.White.copy(alpha = 0.55f)),
                    maxLines = 1
                )
            }
            frequent.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().height(52.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(
                            Color.White.copy(alpha = 0.07f))
                        .noRippleClick("timer_frequent") {
                            ToolboxHub.startTimer(
                                context, item.seconds,
                                item.name)
                            Actions.haptic(context)
                        }
                        .padding(horizontal = 16.dp),
                    verticalAlignment =
                        Alignment.CenterVertically
                ) {
                    Text(
                        item.name,
                        style = cardText(
                            15f, FontWeight.Medium),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        TimerLogic.formatHms(item.seconds),
                        style = cardText(
                            15f, FontWeight.SemiBold,
                            Color.White.copy(alpha = 0.9f),
                            tabular = true),
                        maxLines = 1
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier.size(24.dp)
                            .clip(CircleShape)
                            .background(
                                Color.White
                                    .copy(alpha = 0.10f))
                            .noRippleClick(
                                "timer_frequent_delete") {
                                frequent =
                                    TimerLogic.removed(
                                        frequent, item)
                                Prefs.frequentTimers =
                                    frequent
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        GlyphIcon(
                            Glyph.CLOSE,
                            Color.White.copy(alpha = 0.8f),
                            12.dp)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.size(64.dp).clip(CircleShape)
                    .background(
                        Brush.radialGradient(listOf(
                            Color(0xFFFFB340),
                            Color(0xFFFF9F0A))))
                    .noRippleClick("timer_play") {
                        ToolboxHub.startTimer(
                            context, total)
                        Actions.haptic(context)
                    },
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(Glyph.PLAY, Color.White, 30.dp)
            }
        }
    }
}

@Composable
private fun TimerColon() {
    Text(
        ":",
        style = cardText(
            34f, FontWeight.Bold,
            Color.White.copy(alpha = 0.85f)),
        modifier = Modifier.padding(horizontal = 2.dp),
        maxLines = 1
    )
}

/** One wheel column: snap-scrolling numbers, centre
 *  value bright + large, neighbours faded. */
@Composable
private fun TimerWheel(
    range: IntRange,
    value: Int,
    onValue: (Int) -> Unit,
    itemDp: androidx.compose.ui.unit.Dp = 56.dp,
    wheelWidth: androidx.compose.ui.unit.Dp = 84.dp,
    centreFont: Float = 40f,
    sideFont: Float = 32f
) {
    val count = range.count()
    val cycles = 200
    val startIndex = cycles / 2 * count +
        (value - range.first).coerceIn(0, count - 1)
    val state = androidx.compose.foundation.lazy
        .rememberLazyListState(
            initialFirstVisibleItemIndex = startIndex)
    val density = androidx.compose.ui.platform
        .LocalDensity.current
    val itemPx = with(density) { itemDp.toPx() }
    val centerFloat by remember(state) {
        derivedStateOf {
            state.firstVisibleItemIndex +
                state.firstVisibleItemScrollOffset / itemPx
        }
    }
    val onValueNow = rememberUpdatedState(onValue)
    LaunchedEffect(state) {
        snapshotFlow {
            kotlin.math.round(
                state.firstVisibleItemIndex +
                    state.firstVisibleItemScrollOffset /
                        itemPx).toInt()
        }.distinctUntilChanged().collect { index ->
            onValueNow.value(
                range.first + ((index % count) + count) % count)
        }
    }
    LazyColumn(
        state = state,
        flingBehavior = androidx.compose.foundation
            .gestures.snapping
            .rememberSnapFlingBehavior(state),
        contentPadding = androidx.compose.foundation
            .layout.PaddingValues(vertical = itemDp),
        modifier = Modifier.width(wheelWidth).height(itemDp * 3),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        items(count * cycles) { index ->
            val distance = kotlin.math.abs(
                index - centerFloat)
            val alpha = (1f - distance * 0.38f)
                .coerceIn(0.18f, 1f)
            Box(
                Modifier.height(itemDp).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "%02d".format(
                        range.first + index % count),
                    style = cardText(
                        if (distance < 0.5f) centreFont else sideFont,
                        FontWeight.Bold,
                        Color.White.copy(alpha = alpha),
                        tabular = true),
                    maxLines = 1, softWrap = false
                )
            }
        }
    }
}

/** Countdown setup HUD (v4.2.40): Apple Calendar style.
 *  Date mandatory, time optional (iOS switch + chip);
 *  wheel swaps with calendar at constant height. */
@Composable
private fun CountdownHud() {
    val context = LocalContext.current
    var name by remember {
        mutableStateOf(
            androidx.compose.ui.text.input.TextFieldValue("")) }
    val nameFocus = rememberHudTextFocus("toolbox")
    val today = remember { java.time.LocalDate.now() }
    var selected by remember {
        mutableStateOf<java.time.LocalDate?>(null) }
    var month by remember {
        mutableStateOf(java.time.YearMonth.now()) }
    var withTime by remember { mutableStateOf(false) }
    var showWheel by remember { mutableStateOf(false) }
    var hour by remember { mutableIntStateOf(9) }
    var minute by remember { mutableIntStateOf(0) }
    var items by remember {
        mutableStateOf(Prefs.countdowns.filter {
            it.second > System.currentTimeMillis() })
    }
    val accent = Color(0xFFBF5AF2)
    val atMs = selected?.let { d ->
        val t = when {
            withTime -> d.atTime(hour, minute)
            d == today -> d.atTime(23, 59)
            else -> d.atStartOfDay()
        }
        t.atZone(java.time.ZoneId.systemDefault())
            .toInstant().toEpochMilli()
    }
    val valid = atMs != null &&
        atMs > System.currentTimeMillis()
    RegisterCloseContext(
        "Save countdown?",
        name.text.isNotBlank() || selected != null || withTime
    ) {
        val at = atMs
        if (!valid || at == null) false
        else {
            Prefs.countdowns = Prefs.countdowns +
                (name.text.trim().ifBlank {
                    CountdownLogic.displayTitle(
                        "", at, System.currentTimeMillis())
                } to at)
            CountdownSource.onAdded(context, at)
            IslandState.bringToTopId("countdown")
            true
        }
    }
    Column(Modifier.fillMaxSize()
        .padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(
                        accent.copy(alpha = 0.55f),
                        accent.copy(alpha = 0.12f)))),
                contentAlignment = Alignment.Center
            ) { GlyphIcon(Glyph.CLOCK, accent, 18.dp) }
            Spacer(Modifier.width(10.dp))
            Text("Countdown",
                style = cardText(17f, FontWeight.Bold),
                modifier = Modifier.weight(1f), maxLines = 1)
            CircleButton(Glyph.CLOSE, size = 34.dp,
                bg = Color.White.copy(alpha = 0.10f),
                glyphSize = 16.dp, id = "countdown_close"
            ) {
                ToolboxCloseGuard.requestClose {
                    ToolboxHub.backToGrid() }
            }
        }
        Spacer(Modifier.height(10.dp))
        HudNameField(
            value = name,
            onValueChange = {
                name = it
                OverlayController.pokeExpandedWatchdog()
            },
            placeholder = "Name — exam, trip, birthday…",
            accent = accent,
            focus = nameFocus,
            modifier = Modifier.fillMaxWidth(),
            height = 42.dp,
            corner = 14.dp,
            backgroundAlpha = 0.07f,
            unfocusedBorder = Color.White.copy(alpha = 0.12f),
            borderWidth = 0.5.dp,
            horizontalPadding = 14.dp,
            textSize = 15f,
            placeholderAlpha = 0.42f,
            maxChars = 32,
            testTag = "countdown_name"
        )
        Spacer(Modifier.height(10.dp))
        // Calendar / wheel swap zone (constant height)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AnimatedContent(
                targetState = showWheel,
                transitionSpec = {
                    fadeIn(tween(200)) togetherWith
                        fadeOut(tween(140))
                },
                label = "countdownSwap"
            ) { wheel ->
                if (wheel) {
                    Column(
                        Modifier.fillMaxSize()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.White
                                .copy(alpha = 0.055f))
                            .border(0.5.dp,
                                pureBlackInnerBorder(0.10f),
                                RoundedCornerShape(20.dp))
                            .padding(horizontal = 14.dp,
                                vertical = 10.dp)
                    ) {
                        Row(verticalAlignment =
                            Alignment.CenterVertically) {
                            Text(
                                selected?.format(
                                    java.time.format
                                        .DateTimeFormatter
                                        .ofPattern(
                                            "EEE, d MMM yyyy"))
                                    ?: "No date yet",
                                style = cardText(16f,
                                    FontWeight.Bold),
                                modifier = Modifier.weight(1f),
                                maxLines = 1)
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(accent
                                        .copy(alpha = 0.16f))
                                    .noRippleClick(
                                        "countdown_date_back") {
                                        showWheel = false }
                                    .padding(horizontal = 12.dp,
                                        vertical = 6.dp),
                                contentAlignment =
                                    Alignment.Center
                            ) {
                                Text("Date ›",
                                    style = cardText(14f,
                                        FontWeight.Bold, accent),
                                    maxLines = 1)
                            }
                        }
                        Box(
                            Modifier.fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                Modifier.width(176.dp)
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(
                                        13.dp))
                                    .background(Color.White
                                        .copy(alpha = 0.10f))
                                    .border(0.5.dp,
                                        Color.White
                                            .copy(alpha = 0.08f),
                                        RoundedCornerShape(
                                            13.dp)))
                            Row(verticalAlignment =
                                Alignment.CenterVertically) {
                                TimerWheel(0..23, hour,
                                    { hour = it },
                                    itemDp = 46.dp,
                                    wheelWidth = 72.dp,
                                    centreFont = 32f,
                                    sideFont = 25f)
                                Text(":",
                                    style = cardText(28f,
                                        FontWeight.Bold,
                                        Color.White.copy(
                                            alpha = 0.8f)),
                                    maxLines = 1)
                                TimerWheel(0..59, minute,
                                    { minute = it },
                                    itemDp = 46.dp,
                                    wheelWidth = 72.dp,
                                    centreFont = 32f,
                                    sideFont = 25f)
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement =
                                Arrangement.SpaceEvenly
                        ) {
                            listOf(9 to 0, 12 to 0,
                                18 to 0, 21 to 0)
                                .forEach { (h, m) ->
                                    val selChip = hour == h &&
                                        minute == m
                                    Box(
                                        Modifier
                                            .clip(
                                                RoundedCornerShape(
                                                    17.dp))
                                            .background(
                                                if (selChip) accent
                                                    .copy(
                                                        alpha = 0.18f)
                                                else Color.White
                                                    .copy(
                                                        alpha = 0.08f))
                                            .noRippleClick(
                                                "countdown_chip") {
                                                hour = h
                                                minute = m
                                            }
                                            .padding(
                                                horizontal = 14.dp,
                                                vertical = 7.dp),
                                        contentAlignment =
                                            Alignment.Center
                                    ) {
                                        Text(
                                            "%02d:%02d"
                                                .format(h, m),
                                            style = cardText(13.5f,
                                                FontWeight.SemiBold,
                                                if (selChip) accent
                                                else Color.White
                                                    .copy(
                                                        alpha = 0.85f),
                                                tabular = true),
                                            maxLines = 1)
                                    }
                                }
                        }
                    }
                } else {
                    Column(
                        Modifier.fillMaxSize()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.White
                                .copy(alpha = 0.055f))
                            .border(0.5.dp,
                                pureBlackInnerBorder(0.10f),
                                RoundedCornerShape(20.dp))
                            .padding(horizontal = 12.dp,
                                vertical = 10.dp)
                    ) {
                        Row(verticalAlignment =
                            Alignment.CenterVertically) {
                            Text(month.format(
                                java.time.format
                                    .DateTimeFormatter
                                    .ofPattern("MMMM")),
                                style = cardText(16f,
                                    FontWeight.Bold),
                                maxLines = 1)
                            Spacer(Modifier.width(6.dp))
                            Text(month.format(
                                java.time.format
                                    .DateTimeFormatter
                                    .ofPattern("yyyy")),
                                style = cardText(16f,
                                    FontWeight.Medium,
                                    Color.White
                                        .copy(alpha = 0.5f)),
                                maxLines = 1)
                            Spacer(Modifier.weight(1f))
                            val canPrev = month >
                                java.time.YearMonth.now()
                            Box(
                                Modifier.size(30.dp)
                                    .clip(CircleShape)
                                    .background(Color.White
                                        .copy(alpha = 0.08f))
                                    .noRippleClick(
                                        "countdown_prev") {
                                        if (canPrev) month =
                                            month.minusMonths(1)
                                    },
                                contentAlignment =
                                    Alignment.Center
                            ) {
                                Text("‹",
                                    style = cardText(18f,
                                        FontWeight.Bold,
                                        Color.White.copy(
                                            alpha = if (canPrev)
                                                0.9f else 0.25f)),
                                    maxLines = 1)
                            }
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier.size(30.dp)
                                    .clip(CircleShape)
                                    .background(Color.White
                                        .copy(alpha = 0.08f))
                                    .noRippleClick(
                                        "countdown_next") {
                                        month =
                                            month.plusMonths(1)
                                    },
                                contentAlignment =
                                    Alignment.Center
                            ) {
                                Text("›",
                                    style = cardText(18f,
                                        FontWeight.Bold,
                                        Color.White
                                            .copy(alpha = 0.9f)),
                                    maxLines = 1)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth()) {
                            listOf("SUN","MON","TUE","WED",
                                "THU","FRI","SAT").forEach {
                                Text(it, style = cardText(10.5f,
                                    FontWeight.Bold,
                                    Color.White
                                        .copy(alpha = 0.4f)),
                                    modifier =
                                        Modifier.weight(1f),
                                    textAlign = TextAlign.Center,
                                    maxLines = 1)
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        val first = month.atDay(1)
                        val lead = first.dayOfWeek.value % 7
                        val rows =
                            (lead + month.lengthOfMonth() + 6) / 7
                        Column(
                            Modifier.fillMaxWidth()
                                .weight(1f),
                            verticalArrangement =
                                Arrangement.SpaceEvenly
                        ) {
                            for (r in 0 until rows) {
                                Row(Modifier.fillMaxWidth()) {
                                    for (col in 0..6) {
                                        val dayNum =
                                            r * 7 + col - lead + 1
                                        Box(
                                            Modifier.weight(1f)
                                                .height(34.dp),
                                            contentAlignment =
                                                Alignment.Center
                                        ) {
                                            if (dayNum in 1..
                                                month
                                                    .lengthOfMonth()) {
                                                val date =
                                                    month.atDay(dayNum)
                                                val past =
                                                    date.isBefore(today)
                                                val sel =
                                                    date == selected
                                                Column(
                                                    horizontalAlignment =
                                                        Alignment
                                                            .CenterHorizontally
                                                ) {
                                                    Box(
                                                        Modifier
                                                            .size(32.dp)
                                                            .clip(
                                                                CircleShape)
                                                            .background(
                                                                when {
                                                                    sel ->
                                                                        accent
                                                                    date ==
                                                                        today ->
                                                                        accent
                                                                            .copy(
                                                                                alpha = 0.16f)
                                                                    else ->
                                                                        Color.Transparent
                                                                })
                                                            .noRippleClick(
                                                                "countdown_day") {
                                                                if (!past)
                                                                    selected =
                                                                        date
                                                            },
                                                        contentAlignment =
                                                            Alignment
                                                                .Center
                                                    ) {
                                                        Text(
                                                            "$dayNum",
                                                            style =
                                                                cardText(
                                                                    14.5f,
                                                                    if (sel ||
                                                                        date == today)
                                                                        FontWeight.Bold
                                                                    else
                                                                        FontWeight.Medium,
                                                                    when {
                                                                        past ->
                                                                            Color.White.copy(alpha = 0.24f)
                                                                        sel ->
                                                                            Color.White
                                                                        date == today ->
                                                                            accent
                                                                        else ->
                                                                            Color.White.copy(alpha = 0.92f)
                                                                    },
                                                                    tabular = true),
                                                            maxLines = 1)
                                                    }
                                                    Box(
                                                        Modifier
                                                            .size(4.dp)
                                                            .clip(
                                                                CircleShape)
                                                            .background(
                                                                if (date == today &&
                                                                    !sel)
                                                                    accent
                                                                else
                                                                    Color.Transparent))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // Time row: switch + chip
        Row(
            Modifier.fillMaxWidth().height(52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(alertFill(0.055f))
                .border(0.5.dp,
                    pureBlackInnerBorder(0.10f),
                    RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlyphIcon(Glyph.CLOCK,
                Color.White.copy(alpha = 0.75f), 18.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Time",
                    style = cardText(15f, FontWeight.SemiBold),
                    maxLines = 1)
                Text(
                    if (withTime) "Optional"
                    else "Starts at midnight",
                    style = cardText(11.5f, FontWeight.Medium,
                        Color.White.copy(alpha = 0.45f)),
                    maxLines = 1)
            }
            if (withTime) {
                Box(
                    Modifier.clip(RoundedCornerShape(10.dp))
                        .background(
                            if (showWheel)
                                accent.copy(alpha = 0.28f)
                            else accent.copy(alpha = 0.16f))
                        .noRippleClick("countdown_time_chip") {
                            showWheel = !showWheel }
                        .padding(horizontal = 12.dp,
                            vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("%02d:%02d".format(hour, minute),
                        style = cardText(15f, FontWeight.Bold,
                            accent, tabular = true),
                        maxLines = 1)
                }
                Spacer(Modifier.width(10.dp))
            }
            val switchX by animateFloatAsState(
                if (withTime) 1f else 0f,
                spring(dampingRatio = 0.75f,
                    stiffness = 550f),
                label = "countdownSwitch")
            Box(
                Modifier.width(51.dp).height(31.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (withTime) accent
                        else Color.White.copy(alpha = 0.18f))
                    .noRippleClick("countdown_time") {
                        withTime = !withTime
                        showWheel = withTime
                    }
                    .padding(2.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    Modifier.offset(x = (20f * switchX).dp)
                        .size(27.dp).clip(CircleShape)
                        .background(alertSolidWhite()))
            }
        }
        if (items.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement =
                    Arrangement.spacedBy(8.dp)
            ) {
                items.take(4).forEach { (title, at) ->
                    Row(
                        Modifier.clip(RoundedCornerShape(17.dp))
                            .background(Color.White
                                .copy(alpha = 0.07f))
                            .noRippleClick(
                                "countdown_reactivate") {
                                // Tap list item: pill back,
                                // collapsed (v4.2.41).
                                CountdownSource.reactivate(
                                    context, at)
                                ToolboxHub.close()
                                IslandState.bringToTopId(
                                    "countdown")
                                IslandState.setExpanded(false)
                                OverlayController
                                    .refreshVisibility()
                            }
                            .padding(start = 12.dp,
                                end = 6.dp, top = 6.dp,
                                bottom = 6.dp),
                        verticalAlignment =
                            Alignment.CenterVertically
                    ) {
                        GlyphIcon(Glyph.CLOCK, accent, 14.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(CountdownLogic.displayTitle(
                                title, at,
                                System.currentTimeMillis()) +
                            " · " +
                            CountdownLogic.remainingLabel(at,
                                System.currentTimeMillis()),
                            style = cardText(13f,
                                FontWeight.SemiBold),
                            maxLines = 1)
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier.size(22.dp)
                                .clip(CircleShape)
                                .background(Color.White
                                    .copy(alpha = 0.10f))
                                .noRippleClick(
                                    "countdown_delete") {
                                    items = items.filter {
                                        !(it.first == title &&
                                            it.second == at) }
                                    Prefs.countdowns = items
                                    if (Prefs
                                            .countdownSelectedAtMs ==
                                        at) {
                                        Prefs
                                            .countdownSelectedAtMs =
                                            0L
                                    }
                                    CountdownSource
                                        .check(context)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            GlyphIcon(Glyph.CLOSE,
                                Color.White
                                    .copy(alpha = 0.8f), 11.dp)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier.fillMaxWidth().height(50.dp)
                .clip(RoundedCornerShape(25.dp))
                .background(
                    if (valid) accent
                    else accent.copy(alpha = 0.14f))
                .border(0.5.dp,
                    if (valid) Color.Transparent
                    else accent.copy(alpha = 0.35f),
                    RoundedCornerShape(25.dp))
                .noRippleClick("countdown_start") {
                    if (valid && atMs != null) {
                        Prefs.countdowns = Prefs.countdowns +
                            (name.text.trim().ifBlank {
                                CountdownLogic.displayTitle(
                                    "", atMs,
                                    System.currentTimeMillis())
                            } to atMs)
                        // Selected + undismissed, then collapse
                        // HUD to the countdown pill (v4.2.41:
                        // was setExpanded(true) = stuck expanded).
                        CountdownSource.onAdded(context, atMs)
                        ToolboxHub.close()
                        IslandState.bringToTopId("countdown")
                        IslandState.setExpanded(false)
                        OverlayController.refreshVisibility()
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                when {
                    selected == null -> "Pick a date"
                    !valid -> "Time already passed"
                    else -> "Start · " + selected!!.format(
                        java.time.format.DateTimeFormatter
                            .ofPattern("d MMM")) +
                        if (withTime)
                            ", %02d:%02d".format(hour, minute)
                        else ""
                },
                style = cardText(16f, FontWeight.Bold,
                    if (valid) Color.White else accent),
                maxLines = 1)
        }
    }
}


/** Draw HUD (v4.2.40): Apple Markup style — full-bleed
 *  white canvas, floating light-glass chrome, real tool
 *  glyphs (no dots, no text pills), tap selected tool
 *  again = settings card. Original code. */
private data class DrawStroke(
    val points: List<androidx.compose.ui.geometry.Offset>,
    val color: Color, val width: Float,
    val shape: String = "free"
)

/** Hand-drawn tool glyphs in a 24-unit box. */
@Composable
private fun DrawToolIcon(
    key: String, tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier.size(25.dp)) {
        val u = size.minDimension / 24f
        fun p(x: Float, y: Float) =
            androidx.compose.ui.geometry.Offset(x * u, y * u)
        val stroke = androidx.compose.ui.graphics
            .drawscope.Stroke(
                width = 1.9f * u,
                cap = androidx.compose.ui.graphics
                    .StrokeCap.Round,
                join = androidx.compose.ui.graphics
                    .StrokeJoin.Round)
        when (key) {
            "ballpoint" -> { // fountain nib
                val path = androidx.compose.ui.graphics.Path()
                    .apply {
                        moveTo(12f * u, 2.5f * u)
                        quadraticBezierTo(18.5f * u, 9f * u,
                            16.5f * u, 16f * u)
                        lineTo(12f * u, 21.5f * u)
                        lineTo(7.5f * u, 16f * u)
                        quadraticBezierTo(5.5f * u, 9f * u,
                            12f * u, 2.5f * u)
                        close()
                    }
                drawPath(path, tint, style = stroke)
                drawLine(tint, p(12f, 21.5f), p(12f, 13f),
                    1.9f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
                drawCircle(tint, 1.7f * u, p(12f, 11.5f))
            }
            "fountain" -> { // fountain pen diagonal + nib slit
                val path = androidx.compose.ui.graphics.Path()
                    .apply {
                        moveTo(16f * u, 3f * u)
                        lineTo(21f * u, 8f * u)
                        lineTo(10f * u, 19f * u)
                        lineTo(4.5f * u, 20.5f * u)
                        lineTo(6f * u, 15f * u)
                        close()
                    }
                drawPath(path, tint, style = stroke)
                drawLine(tint, p(13f, 6.5f), p(17.5f, 11f),
                    1.9f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
                drawLine(tint, p(6f, 15f), p(10f, 19f),
                    1.9f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
                drawCircle(tint, 1.4f * u, p(8.2f, 16.8f))
            }
            "pen" -> { // ballpoint diagonal
                val path = androidx.compose.ui.graphics.Path()
                    .apply {
                        moveTo(15.5f * u, 3.5f * u)
                        lineTo(20.5f * u, 8.5f * u)
                        lineTo(9f * u, 20f * u)
                        lineTo(4f * u, 21f * u)
                        lineTo(5f * u, 16f * u)
                        close()
                    }
                drawPath(path, tint, style = stroke)
                drawLine(tint, p(13.5f, 6f), p(18f, 10.5f),
                    1.9f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
            }
            "pencil" -> {
                val path = androidx.compose.ui.graphics.Path()
                    .apply {
                        moveTo(4f * u, 20f * u)
                        lineTo(5.2f * u, 15.8f * u)
                        lineTo(16.5f * u, 4.5f * u)
                        lineTo(19.5f * u, 7.5f * u)
                        lineTo(8.2f * u, 18.8f * u)
                        close()
                    }
                drawPath(path, tint, style = stroke)
                drawLine(tint, p(14.8f, 6.2f), p(17.8f, 9.2f),
                    1.9f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
                drawLine(tint, p(4f, 20f), p(7f, 17.2f),
                    1.9f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
            }
            "highlighter" -> { // chisel marker
                val path = androidx.compose.ui.graphics.Path()
                    .apply {
                        moveTo(13f * u, 3f * u)
                        lineTo(21f * u, 11f * u)
                        lineTo(15f * u, 17f * u)
                        lineTo(7f * u, 9f * u)
                        close()
                    }
                drawPath(path, tint, style = stroke)
                drawLine(tint, p(7f, 9f), p(5f, 15f),
                    2.4f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
                drawLine(tint, p(3.5f, 20.5f), p(14f, 20.5f),
                    3.2f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
            }
            "eraser" -> {
                val path = androidx.compose.ui.graphics.Path()
                    .apply {
                        moveTo(7f * u, 20f * u)
                        lineTo(3.5f * u, 16.5f * u)
                        quadraticBezierTo(2.8f * u, 15.5f * u,
                            3.8f * u, 14.3f * u)
                        lineTo(13.5f * u, 4.6f * u)
                        quadraticBezierTo(14.6f * u, 3.5f * u,
                            15.8f * u, 4.6f * u)
                        lineTo(20f * u, 8.8f * u)
                        quadraticBezierTo(21.1f * u, 10f * u,
                            20f * u, 11.1f * u)
                        lineTo(13.5f * u, 20f * u)
                        close()
                    }
                drawPath(path, tint, style = stroke)
                drawLine(tint, p(7f, 20f), p(20.5f, 20f),
                    1.9f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
                drawLine(tint, p(9.5f, 13.5f), p(15f, 19f),
                    1.9f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
            }
            "shapes" -> {
                drawRect(tint, topLeft = p(3.5f, 10f),
                    size = androidx.compose.ui.geometry.Size(
                        10.5f * u, 10.5f * u), style = stroke)
                drawCircle(tint, 6.2f * u, p(15.5f, 9f),
                    style = stroke)
            }
            "undo", "redo" -> {
                val dir = if (key == "undo") 1f else -1f
                val cx = 12f
                val path = androidx.compose.ui.graphics.Path()
                    .apply {
                        moveTo((cx - dir * 6.5f) * u, 7f * u)
                        quadraticBezierTo(
                            (cx + dir * 6f) * u, 5.5f * u,
                            (cx + dir * 6f) * u, 13f * u)
                        quadraticBezierTo(
                            (cx + dir * 6f) * u, 19f * u,
                            (cx - dir * 2f) * u, 19f * u)
                    }
                drawPath(path, tint, style = stroke)
                val tip = p(cx - dir * 6.5f, 7f)
                drawLine(tint, tip,
                    p(cx - dir * 6.5f, 12.5f), 1.9f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
                drawLine(tint, tip,
                    p(cx - dir * 1.5f, 7f), 1.9f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
            }
            "share" -> { // iOS share: box + up arrow
                drawLine(tint, p(12f, 14f), p(12f, 3.5f),
                    1.9f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
                drawLine(tint, p(7.5f, 7.5f), p(12f, 3.5f),
                    1.9f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
                drawLine(tint, p(16.5f, 7.5f), p(12f, 3.5f),
                    1.9f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
                val path = androidx.compose.ui.graphics.Path()
                    .apply {
                        moveTo(6f * u, 9f * u)
                        lineTo(4.5f * u, 9f * u)
                        quadraticBezierTo(3.5f * u, 9f * u,
                            3.5f * u, 10f * u)
                        lineTo(3.5f * u, 19.5f * u)
                        quadraticBezierTo(3.5f * u, 20.5f * u,
                            4.5f * u, 20.5f * u)
                        lineTo(19.5f * u, 20.5f * u)
                        quadraticBezierTo(20.5f * u, 20.5f * u,
                            20.5f * u, 19.5f * u)
                        lineTo(20.5f * u, 10f * u)
                        quadraticBezierTo(20.5f * u, 9f * u,
                            19.5f * u, 9f * u)
                        lineTo(18f * u, 9f * u)
                    }
                drawPath(path, tint, style = stroke)
            }
            "line" -> drawLine(tint, p(4f, 20f), p(20f, 4f),
                2.2f * u,
                androidx.compose.ui.graphics.StrokeCap.Round)
            "rect" -> drawRect(tint, topLeft = p(4f, 6f),
                size = androidx.compose.ui.geometry.Size(
                    16f * u, 12f * u), style = stroke)
            "oval" -> drawOval(tint, topLeft = p(3.5f, 6.5f),
                size = androidx.compose.ui.geometry.Size(
                    17f * u, 11f * u), style = stroke)
            "arrow" -> {
                drawLine(tint, p(4f, 20f), p(19f, 5f),
                    2.2f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
                drawLine(tint, p(19f, 5f), p(11.5f, 5.5f),
                    2.2f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
                drawLine(tint, p(19f, 5f), p(18.5f, 12.5f),
                    2.2f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
            }
            else -> { // never blank: generic pen glyph
                drawLine(tint, p(5f, 19f), p(17f, 5f),
                    2.2f * u,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
                drawCircle(tint, 2f * u, p(18.5f, 5.5f),
                    style = stroke)
            }
        }
    }
}

@Composable
private fun DrawHud() {
    val context = LocalContext.current
    val strokes = remember {
        androidx.compose.runtime.mutableStateListOf<DrawStroke>() }
    val redoStack = remember {
        androidx.compose.runtime.mutableStateListOf<DrawStroke>() }
    var current by remember {
        mutableStateOf<List<androidx.compose.ui.geometry.Offset>>(
            emptyList()) }
    var tool by remember { mutableStateOf("ballpoint") }
    var color by remember { mutableStateOf(Color(0xFF1C1C1E)) }
    var widthMm by remember { mutableStateOf(1.2f) }
    var opacity by remember { mutableStateOf(1f) }
    var shape by remember { mutableStateOf("line") }
    var eraserMode by remember { mutableStateOf("precise") }
    var showSettings by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var canvasSize by remember {
        mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val bg = Color.White
    val ink = color.copy(alpha = opacity)
    val dark = Color(0xFF1C1C1E)
    val glass = Color.White.copy(alpha = 0.82f)
    val brushPx = when (tool) {
        "fountain" -> widthMm * 11f
        "pencil" -> widthMm * 5f
        "highlighter" -> widthMm * 22f
        "eraser" -> widthMm * 18f
        else -> widthMm * 8f
    }
    fun strokeColor() = when (tool) {
        "eraser" -> bg
        "pencil" -> ink.copy(alpha = opacity * 0.55f)
        "highlighter" -> ink.copy(alpha = opacity * 0.35f)
        else -> ink
    }
    fun finishStroke(pts: List<androidx.compose.ui.geometry.Offset>) {
        if (pts.isEmpty()) return
        if (tool == "eraser" && eraserMode == "stroke") {
            val hit = strokes.lastOrNull { s ->
                s.points.any { p -> pts.any { q ->
                    (p - q).getDistance() < 36f } }
            }
            if (hit != null) { strokes.remove(hit); saved = false }
            return
        }
        var finalPts = pts
        var finalShape = "free"
        if (tool == "shapes") {
            finalShape = shape
            finalPts = listOf(pts.first(), pts.last())
        } else if (tool == "highlighter" && pts.size > 1) {
            val a = pts.first(); val b = pts.last()
            finalPts = if (kotlin.math.abs(b.x - a.x) >
                kotlin.math.abs(b.y - a.y))
                listOf(a, androidx.compose.ui.geometry
                    .Offset(b.x, a.y))
            else listOf(a, androidx.compose.ui.geometry
                .Offset(a.x, b.y))
            finalShape = "line"
        }
        strokes.add(DrawStroke(finalPts, strokeColor(),
            brushPx, finalShape))
        redoStack.clear(); saved = false
    }
    fun savePng(share: Boolean): Boolean {
        if (strokes.isEmpty() || canvasSize.width <= 0) return false
        val uri = saveDrawingPng(context, strokes.toList(),
            canvasSize.width, canvasSize.height) ?: return false
        ToolboxHub.saveToStorage("photo", "Drawing",
            uri.toString())
        saved = true
        if (share) {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            BalLaunch.startActivity(
                context,
                Intent.createChooser(send, "Share")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            Toast.makeText(context, "Saved to Storage",
                Toast.LENGTH_SHORT).show()
        }
        return true
    }
    RegisterCloseContext(
        "Save drawing?",
        DrawCloseLogic.needsConfirm(strokes.size, saved)
    ) { savePng(share = false) }
    val drawing = current.isNotEmpty()
    val chromeAlpha by animateFloatAsState(
        if (drawing) 0.35f else 1f, tween(250),
        label = "drawChrome")
    Box(Modifier.fillMaxSize().background(bg)) {
        // Canvas — edge to edge, under the chrome
        Box(
            Modifier.fillMaxSize()
                .onSizeChanged { canvasSize = it }
                .pointerInput(tool, color, widthMm,
                    opacity, shape, eraserMode) {
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown()
                            down.consume()
                            showSettings = false
                            var pts = listOf(down.position)
                            current = pts
                            var up = false
                            while (!up) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes
                                    .firstOrNull() ?: break
                                ch.consume()
                                if (ch.pressed) {
                                    pts = pts + ch.position
                                    current = pts
                                } else up = true
                            }
                            finishStroke(pts)
                            current = emptyList()
                        }
                    }
                }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                strokes.forEach { drawDrawStroke(it) }
                if (current.isNotEmpty()) {
                    val preview = when {
                        tool == "shapes" -> DrawStroke(
                            listOf(current.first(),
                                current.last()),
                            strokeColor(), brushPx, shape)
                        else -> DrawStroke(current,
                            strokeColor(), brushPx)
                    }
                    drawDrawStroke(preview)
                }
            }
            if (strokes.isEmpty() && current.isEmpty()) {
                Text("Draw here",
                    style = cardText(14f, FontWeight.Medium,
                        Color.Black.copy(alpha = 0.28f)),
                    modifier = Modifier.align(Alignment.Center),
                    maxLines = 1)
            }
        }
        // Top chrome: back | undo/redo | share + save
        Row(
            Modifier.align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .graphicsLayer { alpha = chromeAlpha },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(42.dp).clip(CircleShape)
                    .background(glass)
                    .border(0.5.dp,
                        Color.Black.copy(alpha = 0.08f),
                        CircleShape)
                    .noRippleClick("draw_back") {
                        ToolboxCloseGuard.requestClose {
                            // Doodle from Notes: back returns
                            // to the note, not the grid.
                            if (NotesHub.pendingDoodleNoteId
                                != null
                            ) {
                                ToolboxHub.openHudMode(
                                    context, "pin_entry")
                            } else {
                                ToolboxHub.backToGrid()
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("‹", style = cardText(26f,
                    FontWeight.Medium, dark), maxLines = 1)
            }
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier.clip(RoundedCornerShape(21.dp))
                    .background(glass)
                    .border(0.5.dp,
                        Color.Black.copy(alpha = 0.08f),
                        RoundedCornerShape(21.dp))
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(42.dp, 42.dp)
                        .noRippleClick("draw_undo") {
                            if (strokes.isNotEmpty())
                                redoStack.add(strokes
                                    .removeAt(strokes.lastIndex))
                            saved = false },
                    contentAlignment = Alignment.Center
                ) {
                    DrawToolIcon("undo", dark.copy(
                        alpha = if (strokes.isEmpty())
                            0.25f else 0.9f))
                }
                Box(Modifier.width(0.5.dp).height(20.dp)
                    .background(Color.Black
                        .copy(alpha = 0.12f)))
                Box(
                    Modifier.size(42.dp, 42.dp)
                        .noRippleClick("draw_redo") {
                            if (redoStack.isNotEmpty())
                                strokes.add(redoStack
                                    .removeAt(
                                        redoStack.lastIndex))
                            saved = false },
                    contentAlignment = Alignment.Center
                ) {
                    DrawToolIcon("redo", dark.copy(
                        alpha = if (redoStack.isEmpty())
                            0.25f else 0.9f))
                }
            }
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.clip(RoundedCornerShape(21.dp))
                    .background(glass)
                    .border(0.5.dp,
                        Color.Black.copy(alpha = 0.08f),
                        RoundedCornerShape(21.dp))
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(42.dp, 42.dp)
                        .noRippleClick("draw_share") {
                            savePng(share = true) },
                    contentAlignment = Alignment.Center
                ) {
                    DrawToolIcon("share", dark.copy(
                        alpha = if (strokes.isEmpty())
                            0.25f else 0.9f))
                }
                Box(
                    Modifier.padding(end = 5.dp)
                        .height(32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (saved) Color(0xFF30D158)
                            else Color(0xFF007AFF))
                        .noRippleClick("draw_save") {
                            savePng(share = false) }
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment =
                        Alignment.CenterVertically) {
                        if (saved) {
                            GlyphIcon(Glyph.CHECK,
                                Color.White, 14.dp)
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(if (saved) "Saved" else "Save",
                            style = cardText(14f,
                                FontWeight.Bold, Color.White),
                            maxLines = 1)
                    }
                }
            }
        }
        // Settings card above toolbar
        AnimatedVisibility(
            visible = showSettings,
            enter = fadeIn(tween(160)) + scaleIn(
                spring(dampingRatio = 0.85f,
                    stiffness = 380f), initialScale = 0.92f),
            exit = fadeOut(tween(120)) + scaleOut(
                tween(140), targetScale = 0.95f),
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 84.dp, start = 14.dp,
                    end = 14.dp)
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White.copy(alpha = 0.94f))
                    .border(0.5.dp,
                        Color.Black.copy(alpha = 0.08f),
                        RoundedCornerShape(24.dp))
                    .padding(horizontal = 16.dp,
                        vertical = 13.dp)
            ) {
                Row(verticalAlignment =
                    Alignment.CenterVertically) {
                    Text(
                        when (tool) {
                            "ballpoint" -> "Pen"
                            "pen" -> "Ballpoint"
                            "highlighter" -> "Highlighter"
                            else -> tool.replaceFirstChar {
                                it.uppercase() }
                        },
                        style = cardText(15f, FontWeight.Bold,
                            dark),
                        modifier = Modifier.weight(1f),
                        maxLines = 1)
                    // Live stroke preview
                    Canvas(Modifier.size(72.dp, 24.dp)) {
                        val path = androidx.compose.ui
                            .graphics.Path().apply {
                            moveTo(4f, size.height * 0.65f)
                            quadraticBezierTo(
                                size.width * 0.3f,
                                size.height * 0.1f,
                                size.width * 0.55f,
                                size.height * 0.55f)
                            quadraticBezierTo(
                                size.width * 0.8f,
                                size.height * 0.95f,
                                size.width - 4f,
                                size.height * 0.4f)
                        }
                        drawPath(path, strokeColor(),
                            style = androidx.compose.ui.graphics
                                .drawscope.Stroke(
                                    width = brushPx
                                        .coerceAtMost(16f),
                                    cap = androidx.compose.ui
                                        .graphics.StrokeCap.Round))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment =
                    Alignment.CenterVertically) {
                    Text(if (tool == "eraser") "Size"
                        else "Width",
                        style = cardText(13f,
                            FontWeight.Medium,
                            dark.copy(alpha = 0.6f)),
                        modifier = Modifier.weight(1f),
                        maxLines = 1)
                    Text("%.1f mm".format(widthMm),
                        style = cardText(13f,
                            FontWeight.SemiBold, dark,
                            tabular = true), maxLines = 1)
                }
                DrawSlider(widthMm / 4f, dark) {
                    widthMm = (it * 4f).coerceIn(0.2f, 4f) }
                if (tool != "eraser") {
                    Row(verticalAlignment =
                        Alignment.CenterVertically) {
                        Text("Opacity",
                            style = cardText(13f,
                                FontWeight.Medium,
                                dark.copy(alpha = 0.6f)),
                            modifier = Modifier.weight(1f),
                            maxLines = 1)
                        Text("${(opacity * 100).toInt()}%",
                            style = cardText(13f,
                                FontWeight.SemiBold, dark,
                                tabular = true), maxLines = 1)
                    }
                    DrawSlider(opacity, dark) {
                        opacity = it.coerceIn(0.1f, 1f) }
                }
                Spacer(Modifier.height(6.dp))
                if (tool == "eraser") {
                    // Segmented: Stroke | Precise
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(11.dp))
                            .background(Color.Black
                                .copy(alpha = 0.06f))
                            .padding(2.dp)
                    ) {
                        listOf("stroke" to "Stroke",
                            "precise" to "Precise")
                            .forEach { (m, label) ->
                                Box(
                                    Modifier.weight(1f)
                                        .height(32.dp)
                                        .clip(RoundedCornerShape(
                                            9.dp))
                                        .background(
                                            if (eraserMode == m)
                                                Color.White
                                            else Color
                                                .Transparent)
                                        .noRippleClick(
                                            "draw_eraser_mode") {
                                            eraserMode = m },
                                    contentAlignment =
                                        Alignment.Center
                                ) {
                                    Text(label,
                                        style = cardText(13f,
                                            FontWeight.SemiBold,
                                            dark), maxLines = 1)
                                }
                            }
                    }
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier.fillMaxWidth().height(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFFFF3B30)
                                .copy(alpha = 0.10f))
                            .noRippleClick("draw_clear") {
                                confirmClear = true
                                showSettings = false },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Erase all",
                            style = cardText(14f,
                                FontWeight.SemiBold,
                                Color(0xFFFF3B30)),
                            maxLines = 1)
                    }
                } else if (tool == "shapes") {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement =
                            Arrangement.SpaceEvenly
                    ) {
                        listOf("line", "rect", "oval",
                            "arrow").forEach { sh ->
                            Box(
                                Modifier.size(48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (shape == sh) dark
                                        else Color.Black
                                            .copy(alpha = 0.05f))
                                    .noRippleClick(
                                        "draw_shape") {
                                        shape = sh },
                                contentAlignment =
                                    Alignment.Center
                            ) {
                                DrawToolIcon(sh,
                                    if (shape == sh)
                                        Color.White else dark)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (tool != "eraser") {
                    val grid = listOf(
                        Color(0xFF1C1C1E), Color(0xFF48484A),
                        Color(0xFF8E8E93), Color(0xFFA2845E),
                        Color(0xFFFF3B30), Color(0xFFFF9500),
                        Color(0xFFFFCC00),
                        Color(0xFF34C759), Color(0xFF00C7BE),
                        Color(0xFF30B0C7), Color(0xFF007AFF),
                        Color(0xFF5856D6), Color(0xFFAF52DE),
                        Color(0xFFFF2D55))
                    grid.chunked(7).forEach { rowColors ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement =
                                Arrangement.SpaceBetween
                        ) {
                            rowColors.forEach { c ->
                                Box(
                                    Modifier.size(38.dp)
                                        .noRippleClick(
                                            "draw_color") {
                                            color = c },
                                    contentAlignment =
                                        Alignment.Center
                                ) {
                                    if (color == c) {
                                        Box(Modifier.size(36.dp)
                                            .clip(CircleShape)
                                            .border(2.5.dp, c,
                                                CircleShape))
                                    }
                                    Box(Modifier.size(30.dp)
                                        .clip(CircleShape)
                                        .background(c)
                                        .border(0.5.dp,
                                            Color.Black.copy(
                                                alpha = 0.12f),
                                            CircleShape))
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }
        // Bottom tool picker — floating glass capsule
        Row(
            Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 12.dp)
                .graphicsLayer { alpha = chromeAlpha }
                .clip(RoundedCornerShape(30.dp))
                .background(glass)
                .border(0.5.dp,
                    Color.Black.copy(alpha = 0.08f),
                    RoundedCornerShape(30.dp))
                .padding(horizontal = 7.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val tools = listOf(
                "ballpoint", "fountain", "pen", "pencil",
                "highlighter", "eraser", "shapes")
            tools.forEach { key ->
                val sel = tool == key
                val selBg by animateColorAsState(
                    if (sel) dark else Color.Transparent,
                    tween(200), label = "drawToolSel")
                Box(
                    Modifier.size(46.dp)
                        .clip(CircleShape)
                        .background(selBg)
                        .noRippleClick("draw_tool") {
                            if (sel) showSettings =
                                !showSettings
                            else {
                                tool = key
                                showSettings = false
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    DrawToolIcon(key,
                        if (sel) Color.White
                        else dark.copy(alpha = 0.85f))
                    if (key != "eraser" && key != "shapes") {
                        Box(
                            Modifier.align(Alignment.BottomEnd)
                                .padding(end = 7.dp,
                                    bottom = 7.dp)
                                .size(7.dp).clip(CircleShape)
                                .background(color)
                                .border(1.dp, Color.White,
                                    CircleShape))
                    }
                }
            }
            Box(Modifier.width(0.5.dp).height(28.dp)
                .padding(horizontal = 2.dp)
                .background(Color.Black.copy(alpha = 0.12f)))
            Spacer(Modifier.width(5.dp))
            Box(
                Modifier.size(46.dp)
                    .noRippleClick("draw_colour") {
                        showSettings = !showSettings },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(32.dp).clip(CircleShape)
                        .background(color)
                        .border(2.dp, alertSolidWhite(), CircleShape)
                        .border(3.dp,
                            Color.Black.copy(alpha = 0.14f),
                            CircleShape))
            }
        }
        // Erase-all confirm
        if (confirmClear) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black
                        .copy(alpha = 0.32f))
                    .noRippleClick("draw_clear_cancel") {
                        confirmClear = false },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.fillMaxWidth(0.82f)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.White
                            .copy(alpha = 0.96f))
                        .padding(18.dp),
                    horizontalAlignment =
                        Alignment.CenterHorizontally
                ) {
                    Text("Erase all?",
                        style = cardText(16f, FontWeight.Bold,
                            dark), maxLines = 1)
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth()) {
                        Box(
                            Modifier.weight(1f).height(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black
                                    .copy(alpha = 0.06f))
                                .noRippleClick(
                                    "draw_clear_cancel") {
                                    confirmClear = false },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Cancel",
                                style = cardText(15f,
                                    FontWeight.SemiBold, dark),
                                maxLines = 1)
                        }
                        Spacer(Modifier.width(10.dp))
                        Box(
                            Modifier.weight(1f).height(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFFFF3B30))
                                .noRippleClick(
                                    "draw_clear_confirm") {
                                    strokes.clear()
                                    redoStack.clear()
                                    current = emptyList()
                                    confirmClear = false
                                    saved = false
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Erase all",
                                style = cardText(15f,
                                    FontWeight.Bold,
                                    Color.White), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawSlider(
    fraction: Float, tint: Color,
    onFraction: (Float) -> Unit
) {
    var widthPx by remember { mutableStateOf(1f) }
    val density = androidx.compose.ui.platform
        .LocalDensity.current
    Box(
        Modifier.fillMaxWidth().height(30.dp)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown()
                        down.consume()
                        onFraction((down.position.x / widthPx)
                            .coerceIn(0f, 1f))
                        var up = false
                        while (!up) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull()
                                ?: break
                            ch.consume()
                            if (ch.pressed) onFraction(
                                (ch.position.x / widthPx)
                                    .coerceIn(0f, 1f))
                            else up = true
                        }
                    }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(Modifier.fillMaxWidth().height(4.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(Color.Black.copy(alpha = 0.10f)))
        Box(
            Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(tint))
        val thumbX = with(density) {
            ((widthPx * fraction.coerceIn(0f, 1f))
                .toDp() - 12.dp).coerceAtLeast(0.dp)
        }
        Box(
            Modifier.offset(x = thumbX)
                .size(24.dp).clip(CircleShape)
                .background(alertSolidWhite())
                .border(0.5.dp,
                    Color.Black.copy(alpha = 0.14f),
                    CircleShape))
    }
}


private fun androidx.compose.ui.graphics.drawscope.DrawScope
    .drawDrawStroke(s: DrawStroke) {
    val style = androidx.compose.ui.graphics.drawscope.Stroke(
        width = s.width,
        cap = androidx.compose.ui.graphics.StrokeCap.Round,
        join = androidx.compose.ui.graphics.StrokeJoin.Round)
    when (s.shape) {
        "line", "arrow" -> {
            if (s.points.size >= 2) {
                drawLine(s.color, s.points.first(),
                    s.points.last(), s.width,
                    androidx.compose.ui.graphics
                        .StrokeCap.Round)
                if (s.shape == "arrow") {
                    val a = s.points.first()
                    val b = s.points.last()
                    val ang = kotlin.math.atan2(
                        b.y - a.y, b.x - a.x)
                    val len = 26f
                    for (off in listOf(2.6f, -2.6f)) {
                        drawLine(s.color, b,
                            androidx.compose.ui.geometry.Offset(
                                b.x + len * kotlin.math
                                    .cos(ang + off),
                                b.y + len * kotlin.math
                                    .sin(ang + off)),
                            s.width,
                            androidx.compose.ui.graphics
                                .StrokeCap.Round)
                    }
                }
            }
        }
        "rect" -> {
            if (s.points.size >= 2) {
                val a = s.points.first(); val b = s.points.last()
                drawRect(s.color,
                    topLeft = androidx.compose.ui.geometry
                        .Offset(minOf(a.x, b.x),
                            minOf(a.y, b.y)),
                    size = androidx.compose.ui.geometry.Size(
                        kotlin.math.abs(b.x - a.x),
                        kotlin.math.abs(b.y - a.y)),
                    style = style)
            }
        }
        "oval" -> {
            if (s.points.size >= 2) {
                val a = s.points.first(); val b = s.points.last()
                drawOval(s.color,
                    topLeft = androidx.compose.ui.geometry
                        .Offset(minOf(a.x, b.x),
                            minOf(a.y, b.y)),
                    size = androidx.compose.ui.geometry.Size(
                        kotlin.math.abs(b.x - a.x),
                        kotlin.math.abs(b.y - a.y)),
                    style = style)
            }
        }
        else -> {
            if (s.points.size == 1) {
                drawCircle(s.color, s.width / 2, s.points[0])
                return
            }
            val path = androidx.compose.ui.graphics.Path()
                .apply {
                    moveTo(s.points[0].x, s.points[0].y)
                    for (i in 1 until s.points.size) {
                        val prev = s.points[i - 1]
                        val cur = s.points[i]
                        quadraticBezierTo(prev.x, prev.y,
                            (prev.x + cur.x) / 2,
                            (prev.y + cur.y) / 2)
                    }
                }
            drawPath(path, s.color, style = style)
        }
    }
}

private fun saveDrawingPng(
    context: Context, strokes: List<DrawStroke>,
    w: Int, h: Int
): android.net.Uri? {
    return try {
        val scale = 2
        val bmp = android.graphics.Bitmap.createBitmap(
            w * scale, h * scale,
            android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        canvas.drawColor(android.graphics.Color.WHITE)
        val paint = android.graphics.Paint().apply {
            isAntiAlias = true
            style = android.graphics.Paint.Style.STROKE
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        strokes.forEach { s ->
            paint.color = android.graphics.Color.argb(
                (s.color.alpha * 255).toInt(),
                (s.color.red * 255).toInt(),
                (s.color.green * 255).toInt(),
                (s.color.blue * 255).toInt())
            paint.strokeWidth = s.width * scale
            val a = s.points.firstOrNull()
                ?: return@forEach
            val b = s.points.last()
            when (s.shape) {
                "line", "arrow" -> {
                    canvas.drawLine(a.x * scale, a.y * scale,
                        b.x * scale, b.y * scale, paint)
                    if (s.shape == "arrow") {
                        val ang = kotlin.math.atan2(
                            b.y - a.y, b.x - a.x)
                        for (off in listOf(2.6f, -2.6f)) {
                            canvas.drawLine(
                                b.x * scale, b.y * scale,
                                (b.x + 26f * kotlin.math
                                    .cos(ang + off)) * scale,
                                (b.y + 26f * kotlin.math
                                    .sin(ang + off)) * scale,
                                paint)
                        }
                    }
                }
                "rect" -> canvas.drawRect(
                    minOf(a.x, b.x) * scale,
                    minOf(a.y, b.y) * scale,
                    maxOf(a.x, b.x) * scale,
                    maxOf(a.y, b.y) * scale, paint)
                "oval" -> canvas.drawOval(
                    android.graphics.RectF(
                        minOf(a.x, b.x) * scale,
                        minOf(a.y, b.y) * scale,
                        maxOf(a.x, b.x) * scale,
                        maxOf(a.y, b.y) * scale), paint)
                else -> {
                    if (s.points.size == 1) {
                        paint.style =
                            android.graphics.Paint.Style.FILL
                        canvas.drawCircle(a.x * scale,
                            a.y * scale,
                            s.width * scale / 2, paint)
                        paint.style =
                            android.graphics.Paint.Style.STROKE
                    } else {
                        val path = android.graphics.Path()
                            .apply {
                                moveTo(a.x * scale,
                                    a.y * scale)
                                for (i in 1 until
                                    s.points.size) {
                                    val prev =
                                        s.points[i - 1]
                                    val cur = s.points[i]
                                    quadTo(prev.x * scale,
                                        prev.y * scale,
                                        (prev.x + cur.x) / 2 *
                                            scale,
                                        (prev.y + cur.y) / 2 *
                                            scale)
                                }
                            }
                        canvas.drawPath(path, paint)
                    }
                }
            }
        }
        val name = "Drawing-" +
            System.currentTimeMillis() + ".png"
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues()
                .apply {
                    put(android.provider.MediaStore.Images
                        .Media.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.Images
                        .Media.MIME_TYPE, "image/png")
                    put(android.provider.MediaStore.Images
                        .Media.RELATIVE_PATH,
                        android.os.Environment
                            .DIRECTORY_PICTURES +
                            "/Mohnish Island")
                    put(android.provider.MediaStore.Images
                        .Media.IS_PENDING, 1)
                }
            val uri = context.contentResolver.insert(
                android.provider.MediaStore.Images.Media
                    .EXTERNAL_CONTENT_URI, values)
                ?: return null
            context.contentResolver
                .openOutputStream(uri)?.use { out ->
                    bmp.compress(
                        android.graphics.Bitmap
                            .CompressFormat.PNG, 100, out)
                }
            values.clear()
            values.put(android.provider.MediaStore.Images
                .Media.IS_PENDING, 0)
            context.contentResolver.update(
                uri, values, null, null)
            uri
        } else null
    } catch (e: Exception) { null }
}
