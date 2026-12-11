package com.komanda.business.features.pos.ui

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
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
        val panel = LinearLayout(next.context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(android.graphics.Color.BLACK)
            val inset = (16 * resources.displayMetrics.density).toInt()
            setPadding(inset, inset, inset, inset)
        }
        fun label(size: Float) = TextView(next.context).apply {
            textSize = size
            setTextColor(android.graphics.Color.WHITE)
        }
        panel.addView(label(30f).apply { text = "Tu pedido" })
        val lines = label(24f).apply { text = summary }
        panel.addView(ScrollView(next.context).apply { addView(lines) })
        next.setContentView(panel)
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
