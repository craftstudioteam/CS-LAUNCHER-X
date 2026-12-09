package pro.cslauncher.app.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import pro.cslauncher.app.R
import pro.cslauncher.app.ui.theme.LocalPalette
import pro.cslauncher.app.ui.theme.LocalReduceMotion
import pro.cslauncher.app.ui.theme.pressable

/**
 * The illustrated cards (art supplied by the user). Each picture carries its own title and subtitle, so it is only
 * used where that text is true: Saved Worlds opens the worlds page, Mods & Packs the installed mods, Play with friends
 * the Friends page, My skin the skin upload, Shop the Browse catalogue.
 *
 * Every picture is keyed to transparency around the artwork and trimmed to its own content, so the card is exactly
 * the picture: no panel, rim or clip behind it. [RATIO] is the slot the art is fitted into, not a crop box.
 */
enum class Picture(@DrawableRes val res: Int, val title: String, val subtitle: String) {
    WORLDS(R.drawable.card_worlds, "Saved Worlds", "Open your worlds folder"),
    MODS(R.drawable.card_mods, "Mods & Packs", "Open installed mods"),
    FRIENDS(R.drawable.card_friends, "Play with friends", "Add your server"),
    SKIN(R.drawable.card_skin, "My skin", "Upload yours"),
    SHOP(R.drawable.card_shop, "Shop", "Bonus waiting");

    companion object { const val RATIO = 1.38f }
}

/**
 * One picture card: the artwork exactly as it is (its own shape, transparent around it), a press squeeze when it does
 * something, and one soft light sweep that is composited onto the picture itself, never onto what is behind it
 * (drawn in the draw phase only; off with reduced motion).
 */
@Composable
fun PictureCard(pic: Picture, modifier: Modifier = Modifier, description: String = "${pic.title}. ${pic.subtitle}", onClick: (() -> Unit)? = null) {
    val still = LocalReduceMotion.current || LocalInspectionMode.current
    val sweep = remember { Animatable(if (still) 2f else -0.6f) }
    LaunchedEffect(pic, still) {
        if (still) { sweep.snapTo(2f); return@LaunchedEffect }
        sweep.snapTo(-0.6f); delay(220); sweep.animateTo(1.6f, tween(950, easing = FastOutSlowInEasing))
    }
    Box(modifier.aspectRatio(Picture.RATIO)
        .then(if (onClick != null) Modifier.pressable(scaleTo = 0.96f, onClick = onClick) else Modifier)
        .semantics { contentDescription = description }
        .then(if (still) Modifier else Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen })
        .drawWithContent {
            drawContent()
            val v = sweep.value
            if (v > -0.6f && v < 1.6f) {
                // SrcAtop against the offscreen layer: the shine can only land on pixels the artwork itself painted.
                val x = size.width * v
                drawRect(Brush.linearGradient(listOf(Color.Transparent, Color(0x2EFFFFFF), Color.Transparent),
                    start = Offset(x - size.width * 0.22f, 0f), end = Offset(x + size.width * 0.22f, size.height)),
                    blendMode = BlendMode.SrcAtop)
            }
        }) {
        Image(painterResource(pic.res), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    }
}

/**
 * Swipeable picture carousel for Home. It moves on by itself every few seconds only while the launcher is in front,
 * the player is not touching it and reduced motion is off; dots underneath show where you are.
 */
@Composable
fun PictureCarousel(items: List<Pair<Picture, () -> Unit>>, modifier: Modifier = Modifier) {
    if (items.isEmpty()) return
    val p = LocalPalette.current
    val pager = rememberPagerState { items.size }
    val still = LocalReduceMotion.current || LocalInspectionMode.current
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val dragged by pager.interactionSource.collectIsDraggedAsState()
    var touching by remember { mutableStateOf(false) }
    LaunchedEffect(pager, still, dragged, touching, items.size) {
        if (still || dragged || touching || items.size < 2) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(4800)
                val next = (pager.currentPage + 1) % items.size
                if (next == 0) pager.scrollToPage(0) else pager.animateScrollToPage(next, animationSpec = tween(520, easing = FastOutSlowInEasing))
            }
        }
    }
    Column(modifier) {
        HorizontalPager(pager, Modifier.fillMaxWidth().aspectRatio(Picture.RATIO)
            .pointerInputTouching { touching = it }, pageSpacing = 8.dp, key = { items[it].first.name }) { page ->
            val (pic, action) = items[page]
            PictureCard(pic, Modifier.fillMaxSize(), onClick = action)
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            items.indices.forEach { i ->
                val sel = i == pager.currentPage
                val w by animateDpAsState(if (sel) 14.dp else 5.dp, tween(if (still) 0 else 220), label = "dotW")
                val c by animateColorAsState(if (sel) p.accent else Color(0x40FFFFFF), tween(if (still) 0 else 220), label = "dotC")
                Box(Modifier.padding(horizontal = 2.dp).height(5.dp).width(w).background(c, CircleShape))
            }
        }
    }
}

/** Reports whether a finger is down on the element (pauses the carousel while the player holds it). Never consumes events. */
private fun Modifier.pointerInputTouching(onChange: (Boolean) -> Unit): Modifier = this.then(
    Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false); onChange(true)
            do { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial) } while (e.changes.any { it.pressed })
            onChange(false)
        }
    })
