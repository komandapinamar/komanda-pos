package com.komanda.business.features.projector

import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.komanda.business.R
import com.komanda.business.features.tv.TvMenuManager
import com.komanda.business.features.tv.TvMenuScreen
import com.komanda.business.ui.theme.KomandaTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ExternalDisplayInfo(
    val displayId: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val uniqueId: String = ""
)

/**
 * Manages secondary displays connected to the Telpo:
 * 1. The Telpo's built-in rear customer display ("Pantalla HDMI") automatically and permanently
 *    shows the Komanda brand artwork ([R.drawable.rear_screen_komanda]).
 * 2. The selected HDMI TV shows the tenant's rotating menu, independently of POS navigation.
 *    An explicit selection can override the Telpo's ambiguous "Pantalla HDMI" display name.
 */
class ProjectorDisplayController(
    private val activity: ComponentActivity,
    private val configStore: ProjectorConfigStore
) {
    private val tag = "ProjectorDisplayCtrl"
    private val displayManager =
        activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

    private val _connectedDisplays = MutableStateFlow<List<ExternalDisplayInfo>>(emptyList())
    val connectedDisplays: StateFlow<List<ExternalDisplayInfo>> = _connectedDisplays.asStateFlow()

    private val _isPresentingExternal = MutableStateFlow(false)
    val isPresentingExternal: StateFlow<Boolean> = _isPresentingExternal.asStateFlow()

    private var rearPresentation: RearCustomerPresentation? = null
    private var activePresentation: TvMenuPresentation? = null
    private val menuManagerFlow = MutableStateFlow<TvMenuManager?>(null)

    fun bindMenu(manager: TvMenuManager?) {
        menuManagerFlow.value = manager
        refreshDisplays()
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            Log.i(tag, "External display added: id=$displayId")
            refreshDisplays()
        }

        override fun onDisplayRemoved(displayId: Int) {
            Log.i(tag, "External display removed: id=$displayId")
            if (rearPresentation?.display?.displayId == displayId) {
                dismissRearPresentation()
            }
            if (activePresentation?.display?.displayId == displayId) {
                dismissPresentation()
            }
            refreshDisplays()
        }

        override fun onDisplayChanged(displayId: Int) {
            // Recreate with fresh display metrics rather than retaining the old surface size.
            if (activePresentation?.display?.displayId == displayId) dismissPresentation()
            if (rearPresentation?.display?.displayId == displayId) dismissRearPresentation()
            refreshDisplays()
        }
    }

    fun start() {
        displayManager.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        refreshDisplays()
    }

    fun stop() {
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        dismissRearPresentation()
        dismissPresentation()
    }

    fun refreshDisplays() {
        val presentationDisplays = displayManager
            .getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .toList()
        val allSecondaryDisplays = displayManager.displays
            .filter { it.displayId != Display.DEFAULT_DISPLAY }

        val secondaryDisplays = (presentationDisplays + allSecondaryDisplays)
            .distinctBy { it.displayId }

        val selectedId = configStore.config.value.tvDisplayUniqueId
        val tvDisplay = if (selectedId != null) {
            secondaryDisplays.firstOrNull { displaySelectionKey(it) == selectedId }
        } else {
            secondaryDisplays.filterNot { isRearCustomerDisplay(it) }
                .maxByOrNull { displayPixelArea(it) }
        }

        // 1. Rear customer screen on the back of the Telpo ("Pantalla HDMI")
        val rearDisplay = secondaryDisplays.firstOrNull {
            isRearCustomerDisplay(it) && it.displayId != tvDisplay?.displayId
        }
        if (rearDisplay != null) {
            if (rearPresentation?.display?.displayId != rearDisplay.displayId ||
                rearPresentation?.isShowing != true
            ) {
                showRearOnDisplay(rearDisplay)
            }
        } else {
            dismissRearPresentation()
        }

        _connectedDisplays.value = secondaryDisplays.map { display ->
            val metrics = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            display.getRealMetrics(metrics)
            ExternalDisplayInfo(
                displayId = display.displayId,
                name = display.name ?: "Pantalla #${display.displayId}",
                width = metrics.widthPixels,
                height = metrics.heightPixels,
                uniqueId = displaySelectionKey(display)
            )
        }

        val firstProjector = tvDisplay
        val shouldPresentProjector = configStore.config.value.autoProjectOnExternalDisplay &&
            firstProjector != null

        if (shouldPresentProjector) {
            if (activePresentation?.display?.displayId != firstProjector.displayId ||
                activePresentation?.isShowing != true
            ) {
                showOnDisplay(firstProjector)
            }
        } else {
            dismissPresentation()
        }
    }

    private fun showRearOnDisplay(display: Display) {
        dismissRearPresentation()
        runCatching {
            val presentation = RearCustomerPresentation(
                activity = activity,
                display = display
            )
            presentation.show()
            rearPresentation = presentation
            Log.i(tag, "Rear customer Presentation active on '${display.name}' (${display.displayId})")
        }.onFailure { err ->
            Log.w(tag, "Failed to show Rear Customer Presentation on '${display.name}'", err)
        }
    }

    private fun dismissRearPresentation() {
        runCatching { rearPresentation?.dismiss() }
        rearPresentation = null
    }

    private fun showOnDisplay(display: Display) {
        dismissPresentation()
        runCatching {
            val presentation = TvMenuPresentation(
                activity = activity,
                display = display,
                menuManagerFlow = menuManagerFlow
            )
            presentation.show()
            activePresentation = presentation
            _isPresentingExternal.value = true
        }.onFailure { err ->
            Log.w(tag, "Failed to show Presentation on external display", err)
            _isPresentingExternal.value = false
        }
    }

    fun dismissPresentation() {
        runCatching { activePresentation?.dismiss() }
        activePresentation = null
        _isPresentingExternal.value = false
    }

    private fun isRearCustomerDisplay(display: Display): Boolean {
        val name = (display.name ?: "").lowercase()
        val isExplicitProjector = name.contains("dub") ||
            name.contains("projector") ||
            name.contains("proyector") ||
            name.contains("wireless") ||
            name.contains("wifi") ||
            name.contains("miracast") ||
            name.contains("cast")
        if (isExplicitProjector) return false
        return name.contains("pantalla hdmi") ||
            name.contains("built-in") ||
            name.contains("customer") ||
            name.contains("sub")
    }

    // Android's stable Display.uniqueId is a hidden API. Public display id plus name prevents
    // silently routing to a different device; after a reboot the operator may need to reselect.
    private fun displaySelectionKey(display: Display): String = "${display.displayId}:${display.name}"

    private fun displayPixelArea(display: Display): Int {
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        display.getRealMetrics(metrics)
        return metrics.widthPixels * metrics.heightPixels
    }

    /**
     * Opens Android's native Wireless Display / Miracast / Cast settings on the Telpo
     * so the operator can pair with the Home Cinema DUB2800 / DUB3800 without leaving Komanda.
     */
    fun openWirelessDisplaySettings() {
        val actions = listOf(
            Settings.ACTION_CAST_SETTINGS,
            "android.settings.WIFI_DISPLAY_SETTINGS",
            Settings.ACTION_DISPLAY_SETTINGS,
            Settings.ACTION_SETTINGS
        )
        for (action in actions) {
            val intent = Intent(action).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val started = runCatching {
                activity.startActivity(intent)
                true
            }.getOrDefault(false)
            if (started) return
        }
    }
}

/**
 * Fullscreen static artwork presentation shown on the Telpo's rear customer screen ("Pantalla HDMI").
 */
private class RearCustomerPresentation(
    activity: ComponentActivity,
    display: Display
) : Presentation(activity, display) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val imageView = ImageView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(AndroidColor.BLACK)
            setImageResource(R.drawable.rear_screen_komanda)
        }
        setContentView(imageView)
    }
}

private class TvMenuPresentation(
    private val activity: ComponentActivity,
    display: Display,
    private val menuManagerFlow: StateFlow<TvMenuManager?>
) : Presentation(activity, display) {
    private var content: ComposeView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window?.let {
            androidx.core.view.WindowCompat.getInsetsController(it, it.decorView).apply {
                systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            }
        }

        val composeView = ComposeView(context).apply {
            setViewTreeLifecycleOwner(activity)
            setViewTreeViewModelStoreOwner(activity)
            setViewTreeSavedStateRegistryOwner(activity)
            setContent {
                KomandaTheme {
                    val menuManager by menuManagerFlow.collectAsState()
                    TvMenuScreen(menuManager)
                }
            }
        }
        content = composeView
        setContentView(composeView)
    }

    override fun onStop() {
        content?.disposeComposition()
        content = null
        super.onStop()
    }
}
