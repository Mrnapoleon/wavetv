package com.wavetv.iptv.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage

object WaveColors {
    val BgPrimary = Color(0xFF0F0F0F)
    val BgElevated = Color(0xFF181818)
    val BgCard = Color(0xFF212121)
    val BgFocus = Color(0xFF2C2C2C)
    val AccentRed = Color(0xFFFF0033)
    val LiveRed = Color(0xFFCC0000)
    val TextPrimary = Color(0xFFF1F1F1)
    val TextSecondary = Color(0xFFAAAAAA)
    val TextMuted = Color(0xFF717171)
    val BorderSubtle = Color(0xFF2E2E2E)
    val FocusBorder = Color(0xFFFFFFFF)
    val SuccessGreen = Color(0xFF2ECC71)
}

private val WaveDarkColorScheme = darkColorScheme(
    primary = WaveColors.AccentRed,
    onPrimary = Color.White,
    secondary = WaveColors.TextPrimary,
    onSecondary = WaveColors.BgPrimary,
    background = WaveColors.BgPrimary,
    onBackground = WaveColors.TextPrimary,
    surface = WaveColors.BgElevated,
    onSurface = WaveColors.TextPrimary,
    surfaceVariant = WaveColors.BgCard,
    onSurfaceVariant = WaveColors.TextSecondary,
    outline = WaveColors.BorderSubtle
)

@Composable
fun WaveTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WaveDarkColorScheme,
        content = content
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TvFocusableSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onFocused: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(12.dp),
    normalColor: Color = WaveColors.BgCard,
    focusedColor: Color = WaveColors.BgFocus,
    selected: Boolean = false,
    selectedColor: Color = Color(0xFFF1F1F1),
    focusScale: Float = 1.04f,
    borderWidth: Dp = 2.5.dp,
    content: @Composable BoxScope.(isFocused: Boolean) -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val scaleAnim = animateFloatAsState(
        targetValue = if (isFocused) focusScale else 1f,
        animationSpec = tween(durationMillis = 90, easing = FastOutSlowInEasing),
        label = "tvScale"
    )
    val bgColorAnim = animateColorAsState(
        targetValue = when {
            isFocused && selected -> Color.White
            isFocused -> focusedColor
            selected -> selectedColor
            else -> normalColor
        },
        animationSpec = tween(durationMillis = 90, easing = FastOutSlowInEasing),
        label = "tvBg"
    )

    val currentOnFocused by rememberUpdatedState(onFocused)
    LaunchedEffect(isFocused) {
        if (isFocused) {
            currentOnFocused?.invoke()
        }
    }

    val borderModifier = if (isFocused) {
        Modifier.border(borderWidth, WaveColors.FocusBorder, shape)
    } else if (!selected) {
        Modifier.border(1.dp, WaveColors.BorderSubtle.copy(alpha = 0.6f), shape)
    } else {
        Modifier
    }

    val menuKeyModifier = if (onLongClick != null) {
        Modifier.onPreviewKeyEvent { ev ->
            val code = ev.nativeKeyEvent.keyCode
            if (code == android.view.KeyEvent.KEYCODE_MENU ||
                code == android.view.KeyEvent.KEYCODE_INFO
            ) {
                if (ev.type == KeyEventType.KeyUp) onLongClick()
                true
            } else {
                false
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .zIndex(if (isFocused) 1f else 0f)
            .then(menuKeyModifier)
            .graphicsLayer {
                val s = scaleAnim.value
                scaleX = s
                scaleY = s
                this.shape = shape
                clip = true
            }
            .drawBehind {
                drawRect(bgColorAnim.value)
            }
            .then(borderModifier)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        content(isFocused)
    }
}

@Composable
fun LiveBadgePill(modifier: Modifier = Modifier, text: String = "LIVE") {
    Surface(
        modifier = modifier,
        color = WaveColors.LiveRed,
        shape = RoundedCornerShape(4.dp)
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.6.sp,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
fun TechBadgePill(text: String, modifier: Modifier = Modifier) {
    if (text.isBlank()) return
    Surface(
        modifier = modifier,
        color = Color(0xFF282828),
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, Color(0xFF3E3E3E))
    ) {
        Text(
            text = text,
            color = WaveColors.TextPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

private val monogramPalettes = listOf(
    Color(0xFFB71C1C) to Color(0xFF4A0A0A),
    Color(0xFF1565C0) to Color(0xFF0A2A52),
    Color(0xFF2E7D32) to Color(0xFF0F3512),
    Color(0xFF6A1B9A) to Color(0xFF2E0847),
    Color(0xFF00695C) to Color(0xFF002E28),
    Color(0xFFD84315) to Color(0xFF561805),
    Color(0xFF283593) to Color(0xFF101644)
)

private val LOGO_WHITESPACE_REGEX = Regex("\\s+")

@Composable
fun ChannelLogoBox(
    channelName: String,
    logoUrl: String,
    size: Dp,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 8.dp
) {
    val idx = Math.floorMod(channelName.hashCode(), monogramPalettes.size)
    val (c1, c2) = monogramPalettes[idx]
    val initials = remember(channelName) {
        val words = channelName.trim().split(LOGO_WHITESPACE_REGEX).filter { it.isNotEmpty() }
        when {
            words.size >= 2 -> "${words[0].first()}${words[1].first()}".uppercase()
            words.size == 1 -> words[0].take(3).uppercase()
            else -> "TV"
        }
    }

    var loadFailed by remember(logoUrl) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(Brush.linearGradient(listOf(c1.copy(alpha = 0.45f), c2.copy(alpha = 0.85f)))),
        contentAlignment = Alignment.Center
    ) {
        if (logoUrl.isNotBlank() && !loadFailed) {
            AsyncImage(
                model = logoUrl,
                contentDescription = channelName,
                contentScale = ContentScale.Fit,
                onError = { loadFailed = true },
                modifier = Modifier
                    .size(size)
                    .padding(4.dp)
            )
        } else {
            Text(
                text = initials,
                color = Color.White,
                fontSize = (size.value * 0.30f).sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
