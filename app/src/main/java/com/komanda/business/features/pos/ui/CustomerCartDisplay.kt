package com.komanda.business.features.pos.ui

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.VideoView
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.komanda.business.R
import com.komanda.business.core.network.CatalogItemDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

// Recibir solo productos y cantidades evita exponer datos del cliente en la pantalla trasera.
internal suspend fun observeCustomerCart(
    items: Flow<List<CatalogItemDto>>,
    quantities: Flow<Map<String, Int>>,
    show: (String?) -> Unit
) {
    try {
        combine(items, quantities) { catalog, counts ->
            catalog.mapNotNull { item ->
                val quantity = counts[item.id] ?: 0
                if (quantity > 0) "$quantity × ${item.name}" else null
            }.joinToString("\n").ifBlank { null }
        }.distinctUntilChanged().collect(show)
    } finally {
        // Volver al tablero también debe ocultar un pedido que quedó como borrador.
        show(null)
    }
}

internal class CustomerDisplayController(private val context: Context) :
    DefaultLifecycleObserver, DisplayManager.DisplayListener {
    private val displays = context.getSystemService(DisplayManager::class.java)
    private var presentation: CustomerPresentation? = null
    private var summary: String? = null
    private var started = false

    fun update(value: String?) {
        if (summary == value) return
        summary = value
        presentation?.render(value)
    }

    override fun onStart(owner: LifecycleOwner) {
        started = true
        displays.registerDisplayListener(this, null)
        refresh()
    }

    override fun onStop(owner: LifecycleOwner) {
        started = false
        displays.unregisterDisplayListener(this)
        close()
    }

    private fun close() {
        presentation?.dismiss()
        presentation = null
    }

    private fun refresh() {
        if (!started) return
        // El Telpo puede publicar la pantalla integrada como "Pantalla HDMI"
        // sin incluirla en DISPLAY_CATEGORY_PRESENTATION.
        val display = displays.displays.firstOrNull {
            it.isValid && it.displayId != Display.DEFAULT_DISPLAY && isCustomerScreen(it.name)
        } ?: displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .firstOrNull { it.isValid && it.displayId != Display.DEFAULT_DISPLAY && !isProjector(it.name) }
        if (presentation?.isShowing == true && presentation?.display?.displayId == display?.displayId) return
        close()
        if (display == null) return
        try {
            val next = CustomerPresentation(context, display)
            next.show()
            next.render(summary)
            presentation = next
        } catch (_: WindowManager.InvalidDisplayException) {
            // La pantalla puede desconectarse entre la consulta y show().
        }
    }

    override fun onDisplayAdded(id: Int) = refresh()
    override fun onDisplayChanged(id: Int) = refresh()
    override fun onDisplayRemoved(id: Int) = refresh()
}

private fun isProjector(name: String): Boolean =
    listOf("dub", "projector", "proyector", "wireless", "wifi", "cast").any { name.contains(it, ignoreCase = true) }

private fun isCustomerScreen(name: String): Boolean =
    !isProjector(name) && listOf("pantalla hdmi", "built-in", "customer", "sub").any { name.contains(it, ignoreCase = true) }

private class CustomerPresentation(context: Context, display: Display) : Presentation(context, display) {
    private lateinit var video: VideoView
    private lateinit var cart: View
    private lateinit var lines: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val frame = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
        val poster = ImageView(context).apply {
            setImageResource(R.drawable.rear_screen_komanda)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        video = VideoView(context).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE)
            }
            setOnPreparedListener {
                it.setVolume(0f, 0f)
                it.isLooping = true
            }
            setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) poster.visibility = View.GONE
                false
            }
            setOnErrorListener { _, _, _ ->
                poster.visibility = View.VISIBLE
                true
            }
        }
        frame.addView(video, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER
        ))
        frame.addView(poster)
        cart = createCartView(context)
        frame.addView(cart)
        setContentView(frame)
        video.setVideoURI(Uri.parse("android.resource://${context.packageName}/${R.raw.komanda_crt_tv}"))
    }

    fun render(summary: String?) {
        if (summary == null) {
            lines.text = ""
            cart.visibility = View.GONE
            video.start()
        } else {
            video.pause()
            lines.text = summary
            cart.visibility = View.VISIBLE
        }
    }

    override fun onStop() {
        video.stopPlayback()
        super.onStop()
    }

    private fun createCartView(screen: Context): View {
        val metrics = screen.resources.displayMetrics
        val shortSide = minOf(metrics.widthPixels, metrics.heightPixels) / metrics.density
        val scale = (shortSide / 600f).coerceIn(0.75f, 1.4f)
        fun dp(value: Int) = (value * scale * metrics.density).toInt()
        val root = FrameLayout(screen)
        root.addView(ImageView(screen).apply {
            setImageResource(R.drawable.business_mountains)
            scaleType = ImageView.ScaleType.CENTER_CROP
        })
        root.addView(View(screen).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xEB101013.toInt(), 0xBA101013.toInt(), 0x24101013))
        })
        val panel = LinearLayout(screen).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(32), dp(24), dp(32), dp(16))
        }
        root.addView(panel)
        fun label(size: Int, font: Int) = TextView(screen).apply {
            textSize = size * scale
            typeface = ResourcesCompat.getFont(screen, font)
            setTextColor(Color.WHITE)
            includeFontPadding = false
            setShadowLayer(dp(3).toFloat(), 0f, 1f, Color.BLACK)
        }
        panel.addView(label(36, R.font.instrument_sans_regular).apply {
            text = "Komanda"
            letterSpacing = -0.05f
        })
        panel.addView(label(64, R.font.instrument_sans_bold).apply {
            text = "Tu pedido"
            setPadding(0, dp(16), 0, dp(12))
        })
        lines = label(48, R.font.instrument_sans_semibold).apply {
            setLineSpacing(dp(7).toFloat(), 1f)
        }
        panel.addView(ScrollView(screen).apply { addView(lines) })
        return root
    }
}
