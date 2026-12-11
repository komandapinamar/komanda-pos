package com.komanda.business.features.pos.ui

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.content.res.ResourcesCompat
import com.komanda.business.R
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
internal fun CustomerCartDisplay(summary: String) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val controller = remember(context) { CustomerDisplayController(context) }
    SideEffect { controller.update(summary) }
    DisposableEffect(lifecycle, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> controller.start()
                Lifecycle.Event.ON_STOP -> controller.stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            controller.stop()
        }
    }
}

private class CustomerDisplayController(private val context: Context) : DisplayManager.DisplayListener {
    private val displays = context.getSystemService(DisplayManager::class.java)
    private var window: Presentation? = null
    private var content: TextView? = null
    private var summary = ""

    fun update(value: String) {
        if (value != summary) {
            summary = value
            content?.text = value
        }
    }

    fun start() {
        displays.registerDisplayListener(this, null)
        refresh()
    }

    fun stop() {
        displays.unregisterDisplayListener(this)
        close()
    }

    private fun close() {
        window?.dismiss()
        window = null
        content = null
    }

    private fun refresh() {
        val display = displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull()
        if (window?.isShowing == true && window?.display?.displayId == display?.displayId) return
        close()
        if (display == null) return
        val next = Presentation(context, display)
        val screen = next.context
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
        val brand = LinearLayout(screen).apply { gravity = Gravity.CENTER_VERTICAL }
        brand.addView(ImageView(screen).apply {
            setImageResource(R.drawable.ic_launcher_foreground)
            scaleX = 1.65f
            scaleY = 1.65f
        }, dp(58), dp(58))
        brand.addView(label(36, R.font.instrument_sans_bold).apply { text = "Komanda" })
        panel.addView(brand)
        panel.addView(label(64, R.font.instrument_sans_bold).apply {
            text = "Tu pedido"
            setPadding(0, dp(16), 0, dp(12))
        })
        val lines = label(48, R.font.instrument_sans_semibold).apply {
            text = summary
            setLineSpacing(dp(7).toFloat(), 1f)
        }
        panel.addView(ScrollView(screen).apply { addView(lines) })
        next.setContentView(root)
        try {
            next.show()
            window = next
            content = lines
        } catch (_: WindowManager.InvalidDisplayException) {
            next.dismiss()
        }
    }

    override fun onDisplayAdded(id: Int) = refresh()
    override fun onDisplayChanged(id: Int) = refresh()
    override fun onDisplayRemoved(id: Int) = refresh()
}
