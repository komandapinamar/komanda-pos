package com.komanda.business.features.tv

import android.view.ViewGroup
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import coil.compose.AsyncImage
import com.komanda.business.core.network.CatalogItemDto
import com.komanda.business.ui.theme.InstrumentSansFontFamily
import kotlinx.coroutines.delay

/** A fixed 16:9 stage scales to the physical display, independent of its Android density. */
@Composable
fun TvMenuScreen(
    manager: TvMenuManager?,
    modifier: Modifier = Modifier,
    playVideos: Boolean = true
) {
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, fontScale = 1f),
        LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = InstrumentSansFontFamily)
    ) {
        BoxWithConstraints(
            modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center
        ) {
            val scale = minOf(maxWidth.value / 960f, maxHeight.value / 540f)
            // Required size preserves the design canvas before graphics scaling.
            Box(
                Modifier.requiredSize(960.dp, 540.dp)
                    .graphicsLayerScale(scale)
                    .background(Color.Black)
            ) {
                if (manager == null) {
                    TvMessage("Komanda", "Iniciá sesión en el POS para mostrar el menú.")
                } else {
                    val state by manager.state.collectAsState()
                    if (state.items.isEmpty()) {
                        TvMessage(
                            manager.tenantName,
                            when {
                                state.loading -> "Preparando nuestro menú…"
                                state.refreshFailed -> "El menú no está disponible por el momento."
                                else -> "Pronto vas a conocer nuestro menú."
                            }
                        )
                    } else {
                        key(manager) { TvPlaylist(manager, state, playVideos) }
                    }
                }
            }
        }
    }
}

private fun Modifier.graphicsLayerScale(scale: Float): Modifier =
    this.then(Modifier.graphicsLayer {
        scaleX = scale
        scaleY = scale
    })

@Composable
private fun TvMessage(name: String, message: String) {
    Column(Modifier.fillMaxSize().padding(48.dp), verticalArrangement = Arrangement.Center) {
        KomandaTvWordmark()
        if (name != "Komanda") {
            Spacer(Modifier.height(16.dp))
            Text(name, color = Color.White, fontSize = 24.sp)
        }
        Spacer(Modifier.height(24.dp))
        Text(message, color = Color(0xFFBBBBBB), fontSize = 24.sp)
    }
}

@Composable
private fun KomandaTvWordmark() {
    Text(
        "Komanda", fontFamily = InstrumentSansFontFamily,
        color = Color.White, fontSize = 60.sp, lineHeight = 60.sp,
        fontWeight = FontWeight.Normal, letterSpacing = (-0.05).em,
        modifier = Modifier.testTag("tv-wordmark")
    )
}

@Composable
private fun TvPlaylist(manager: TvMenuManager, state: TvMenuState, playVideos: Boolean) {
    val ids = state.items.map { it.id }
    var index by remember(ids) { mutableIntStateOf(0) }
    var cycle by remember(ids) { mutableIntStateOf(0) }
    val item = state.items[index.coerceIn(state.items.indices)]
    val next by rememberUpdatedState(newValue = {
        index = (index + 1) % state.items.size
        cycle++
    })
    val listState = rememberLazyListState()
    LaunchedEffect(item.id) {
        listState.animateScrollToItem((index - 2).coerceAtLeast(0))
    }
    Row(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalArrangement = Arrangement.spacedBy(32.dp)
    ) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            KomandaTvWordmark()
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    if (manager.tenantName == "Komanda") "Nuestro menú" else manager.tenantName,
                    color = Color(0xFFBBBBBB), fontSize = 16.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(16.dp))
                Text("${index + 1} / ${state.items.size}", color = Color(0xFFBBBBBB), fontSize = 16.sp)
            }
            Spacer(Modifier.height(24.dp))
            LazyColumn(
                state = listState, userScrollEnabled = false,
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("tv-product-list"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(state.items, key = { _, product -> product.id }) { rowIndex, product ->
                    val active = rowIndex == index
                    Row(
                        Modifier.fillMaxWidth().height(64.dp)
                            .background(
                                if (active) Color(0xFF663399) else Color(0xFF181818),
                                RoundedCornerShape(8.dp)
                            )
                            .semantics { selected = active }
                            .testTag("tv-menu-item-${product.id}")
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(
                            product.name, modifier = Modifier.weight(1f),
                            color = Color.White,
                            fontSize = 20.sp, lineHeight = 24.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            tvPrice(product), color = if (active) Color.White else Color(0xFFBBBBBB),
                            fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 144.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("Pedilo en el mostrador", color = Color(0xFFBBBBBB), fontSize = 16.sp)
        }
        Column(Modifier.weight(1f).fillMaxHeight().testTag("tv-product-preview")) {
            Box(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF181818))) {
                key(item.id, item.imageAssetId, item.videoAssetId, cycle) {
                    TvProductMedia(item, manager, playVideos, onNext = { next() })
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                item.name, color = Color.White, fontSize = 30.sp, lineHeight = 36.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("tv-preview-title")
            )
            if (!item.description.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    item.description, color = Color(0xFFCCCCCC), fontSize = 18.sp,
                    lineHeight = 28.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                tvPrice(item), color = Color.White, fontSize = 36.sp, lineHeight = 40.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("tv-preview-price")
            )
        }
    }
}

@Composable
private fun TvProductMedia(
    item: CatalogItemDto, manager: TvMenuManager, playVideos: Boolean, onNext: () -> Unit
) {
    var videoFailed by remember { mutableStateOf(false) }
    var imageFailed by remember { mutableStateOf(false) }
    var imageLoaded by remember { mutableStateOf(false) }
    val videoUrl = manager.mediaUrl(item.videoAssetId)
    val imageUrl = manager.mediaUrl(item.imageAssetId)
    val currentNext by rememberUpdatedState(onNext)
    if (playVideos && videoUrl != null && !videoFailed) {
        TvVideo(videoUrl, onFinished = { currentNext() }, onError = { videoFailed = true })
    } else {
        LaunchedEffect(Unit) {
            delay(10_000)
            currentNext()
        }
        if (imageUrl != null && !imageFailed) {
            AsyncImage(
                model = imageUrl, contentDescription = item.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().testTag("tv-product-image").semantics {
                    stateDescription = if (imageLoaded) "Imagen cargada" else "Cargando imagen"
                },
                onSuccess = { imageLoaded = true },
                onError = { imageFailed = true }
            )
        } else {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(item.name, color = Color.White, fontSize = 36.sp,
                    fontWeight = FontWeight.Bold, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun TvVideo(url: String, onFinished: () -> Unit, onError: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentFinished by rememberUpdatedState(onFinished)
    val currentError by rememberUpdatedState(onError)
    var view by remember { mutableStateOf<VideoView?>(null) }
    var finished by remember { mutableStateOf(false) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> view?.pause()
                Lifecycle.Event.ON_START -> if (!finished) view?.start()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            finished = true
            lifecycle.removeObserver(observer)
            view?.setOnPreparedListener(null)
            view?.setOnCompletionListener(null)
            view?.setOnErrorListener(null)
            view?.stopPlayback()
            view = null
        }
    }
    // Bound startup and stalled streams, not the video duration. Never strand the playlist.
    LaunchedEffect(url) {
        var lastPosition = -1
        var stalledSeconds = 0
        while (!finished) {
            delay(1_000)
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) continue
            val position = view?.currentPosition ?: 0
            stalledSeconds = if (position > lastPosition) 0 else stalledSeconds + 1
            lastPosition = position
            if (stalledSeconds >= 15) {
                finished = true
                currentError()
            }
        }
    }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            VideoView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                setOnPreparedListener {
                    it.setVolume(0f, 0f)
                    it.isLooping = false
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) start()
                }
                setOnCompletionListener {
                    if (!finished) {
                        finished = true
                        currentFinished()
                    }
                }
                setOnErrorListener { _, _, _ ->
                    if (!finished) {
                        finished = true
                        currentError()
                    }
                    true
                }
                view = this
                setVideoURI(android.net.Uri.parse(url))
            }
        }
    )
}
