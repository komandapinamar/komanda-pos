package com.komanda.business

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.komanda.business.core.audio.OrderAnnouncer
import com.komanda.business.core.auth.BackofficeAccess
import com.komanda.business.core.auth.AuthManager
import com.komanda.business.core.auth.AuthState
import com.komanda.business.core.auth.SecureSessionStorage
import com.komanda.business.core.auth.ui.LoginScreen
import com.komanda.business.core.auth.ui.NoActiveTenantScreen
import com.komanda.business.core.auth.ui.TenantSelectionScreen
import com.komanda.business.core.network.KomandaApi
import com.komanda.business.core.network.MobileLoginRequest
import com.komanda.business.core.network.NetworkClient
import com.komanda.business.core.network.SharedPreferencesSseCursorStorage
import com.komanda.business.core.network.SseOrderEventListener
import com.komanda.business.features.billing.BillingService
import com.komanda.business.features.orders.OrderManager
import com.komanda.business.features.orders.SnapshotState
import com.komanda.business.features.orders.ui.OrdersDashboardScreen
import com.komanda.business.features.orders.ui.OrderHistoryScreen
import com.komanda.business.features.pos.CheckoutAttemptStore
import com.komanda.business.features.pos.PosManager
import com.komanda.business.features.pos.ui.CustomerDisplayController
import com.komanda.business.features.pos.ui.PosScreen
import com.komanda.business.features.pos.ui.observeCustomerCart
import com.komanda.business.features.settings.ui.PrinterSettingsScreen
import com.komanda.business.hardware.printing.PrinterRouter
import com.komanda.business.hardware.printing.drivers.UsbEscPosDriver
import com.komanda.business.ui.theme.Amber400
import com.komanda.business.ui.theme.KomandaTheme
import com.komanda.business.ui.theme.Zinc950
import kotlinx.coroutines.launch

enum class Screen {
    ORDERS_DASHBOARD,
    ORDER_HISTORY,
    TAKE_ORDER,
    BACKOFFICE,
}

class MainActivity : ComponentActivity() {

    private companion object {
        const val STATE_SCREEN_PIN_REQUESTED = "screen_pin_requested"
    }

    private var screenPinRequested = false
    private var dashboardVisible = false
    private var lastInteraction by mutableLongStateOf(SystemClock.elapsedRealtime())

    override fun onUserInteraction() {
        super.onUserInteraction()
        lastInteraction = SystemClock.elapsedRealtime()
    }

    private fun readyForUpdate(): Boolean {
        if (!hasWindowFocus() || SystemClock.elapsedRealtime() - lastInteraction < 180_000L) return false
        return when (authManager.authState.value) {
            AuthState.LoggedOut -> true
            is AuthState.Authenticated -> {
                val orders = activeOrderManager ?: return false
                val cart = activePosManager ?: return false
                dashboardVisible && orders.snapshotState.value == SnapshotState.Ready &&
                    orders.orders.value.isEmpty() && orders.transitioningOrderId.value == null &&
                    !cart.submitting.value && cart.selectedCount == 0 && cart.customerName.value.isBlank() &&
                    cart.notes.value.isBlank() && cart.promotion.value.code.isBlank()
            }
            else -> false
        }
    }

    private lateinit var announcer: OrderAnnouncer
    private lateinit var printerRouter: PrinterRouter
    private lateinit var usbDriver: UsbEscPosDriver
    private lateinit var authManager: AuthManager
    private lateinit var api: KomandaApi

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (UsbEscPosDriver.ACTION_USB_PERMISSION == intent?.action) {
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }
                Log.i("MainActivity", "USB permission broadcast received for ${device?.productName ?: device?.deviceName}: granted=$granted")
            }
        }
    }

    private var activeOrderManager: OrderManager? = null
    private var activePosManager: PosManager? = null
    private var activeBillingService: BillingService? = null

    private var currentBaseUrl by mutableStateOf(BuildConfig.DEFAULT_BASE_URL)

    private fun createSessionApi(baseUrl: String) = NetworkClient.create(
        baseUrl = baseUrl,
        tokenProvider = { authManager.currentToken },
        onInvalidSession = { token ->
            lifecycleScope.launch {
                if (currentBaseUrl == baseUrl) authManager.onInvalidSession(token)
            }
        }
    )

    private fun updateServerUrl(newUrl: String) {
        val trimmed = newUrl.trim().trimEnd('/')
        if (trimmed.isBlank() || trimmed == currentBaseUrl) return
        currentBaseUrl = trimmed
        getSharedPreferences("komanda_pos_prefs", MODE_PRIVATE)
            .edit()
            .putString("server_base_url", trimmed)
            .apply()

        api = createSessionApi(trimmed)
        val sessionStorage = SecureSessionStorage(this)
        authManager = AuthManager(
            api = api,
            sessionStorage = sessionStorage
        )
        lifecycleScope.launch {
            authManager.initialize()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screenPinRequested = savedInstanceState?.getBoolean(STATE_SCREEN_PIN_REQUESTED) == true
        enableEdgeToEdge()
        hideNavigationBar()

        val prefs = getSharedPreferences("komanda_pos_prefs", MODE_PRIVATE)
        val savedBaseUrl = prefs.getString("server_base_url", null)
        currentBaseUrl = if (savedBaseUrl.isNullOrBlank() || savedBaseUrl == "http://127.0.0.1:3000") {
            BuildConfig.DEFAULT_BASE_URL
        } else {
            savedBaseUrl
        }

        // Register USB permission broadcast receiver
        val filter = IntentFilter(UsbEscPosDriver.ACTION_USB_PERMISSION)
        // El broadcast de permiso USB lo emite el sistema hacia este componente explicito,
        // por eso NOT_EXPORTED: ninguna otra app puede inyectarlo.
        ContextCompat.registerReceiver(
            this,
            usbReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        // 1. Audio Announcer (Native Android TextToSpeech offline for speaker)
        announcer = OrderAnnouncer(this)

        // 2. Printing Subsystem (Multi-printer router with DantSu engine)
        printerRouter = PrinterRouter(this)
        usbDriver = UsbEscPosDriver(this)
        // Request USB permission on startup if a USB printer is connected
        usbDriver.requestPermission()

        // 3. Network API configured with dynamic bearer token provider
        api = createSessionApi(currentBaseUrl)

        // 4. Secure Auth Manager (AES256-GCM Keystore-backed)
        val sessionStorage = SecureSessionStorage(this)
        authManager = AuthManager(
            api = api,
            sessionStorage = sessionStorage
        )

        // 5. Initialize persisted session check
        lifecycleScope.launch {
            authManager.initialize()
        }
        (application as? PosUpdates)?.start(this, ::readyForUpdate)

        val customerDisplay = CustomerDisplayController(this)
        lifecycle.addObserver(customerDisplay)

        setContent {
            KomandaTheme {
                val authState by authManager.authState.collectAsStateWithLifecycle()

                when (val state = authState) {
                    is AuthState.Initializing -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Zinc950),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = Amber400)
                        }
                    }
                    is AuthState.LoggedOut, is AuthState.Loading, is AuthState.Error -> {
                        // Teardown any previously active managers
                        activeOrderManager?.stopListening()
                        activeOrderManager = null
                        activePosManager = null
                        activeBillingService = null

                        LoginScreen(
                            isLoading = state is AuthState.Loading,
                            errorMessage = (state as? AuthState.Error)?.message,
                            onLogin = { email, password ->
                                lifecycleScope.launch {
                                    authManager.login(email, password)
                                }
                            }
                        )
                    }
                    is AuthState.SelectTenant -> {
                        activeOrderManager?.stopListening()
                        activeOrderManager = null
                        activePosManager = null
                        activeBillingService = null

                        TenantSelectionScreen(
                            tenants = state.tenants,
                            onSelectTenant = { tenantId ->
                                lifecycleScope.launch {
                                    authManager.selectTenant(
                                        token = state.token,
                                        expiresAt = state.expiresAt,
                                        tenantId = tenantId,
                                        availableTenants = state.tenants
                                    )
                                }
                            },
                            onLogout = {
                                lifecycleScope.launch {
                                    authManager.logout()
                                }
                            }
                        )
                    }
                    is AuthState.NoActiveTenant -> {
                        activeOrderManager?.stopListening()
                        activeOrderManager = null
                        activePosManager = null
                        activeBillingService = null

                        NoActiveTenantScreen(
                            onLogout = {
                                lifecycleScope.launch {
                                    authManager.logout()
                                }
                            }
                        )
                    }
                    is AuthState.Authenticated -> {
                        val session = state.session
                        var currentScreen by remember(session.token, session.tenantId) { mutableStateOf(Screen.ORDERS_DASHBOARD) }
                        androidx.activity.compose.BackHandler(currentScreen != Screen.ORDERS_DASHBOARD) {
                            currentScreen = Screen.ORDERS_DASHBOARD
                        }

                        val orderMgr = remember(session.tenantId, session.token, currentBaseUrl) {
                            val sseListener = SseOrderEventListener(
                                baseUrl = currentBaseUrl,
                                tenantId = session.tenantId,
                                authToken = session.token,
                                cursorStorage = SharedPreferencesSseCursorStorage(this@MainActivity)
                            )
                            OrderManager(
                                tenantId = session.tenantId,
                                api = api,
                                sseListener = sseListener,
                                announcer = announcer,
                                printerRouter = printerRouter,
                                tenantName = session.tenantName,
                                baseUrl = currentBaseUrl
                            ).also {
                                activeOrderManager?.stopListening()
                                activeOrderManager = it
                            }
                        }

                        DisposableEffect(orderMgr) {
                            val observer = LifecycleEventObserver { _, event ->
                                when (event) {
                                    Lifecycle.Event.ON_START -> orderMgr.startListening()
                                    Lifecycle.Event.ON_STOP -> orderMgr.stopListening()
                                    else -> Unit
                                }
                            }
                            lifecycle.addObserver(observer)
                            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) orderMgr.startListening()
                            onDispose {
                                lifecycle.removeObserver(observer)
                                orderMgr.stopListening()
                            }
                        }

                        val attemptStore = remember { CheckoutAttemptStore(this@MainActivity) }

                        val activeTenant = state.activeTenants.firstOrNull { it.id == session.tenantId }
                        val role = activeTenant?.role
                        val posMgr = remember(session.tenantId, currentBaseUrl, role, activeTenant?.slug) {
                            PosManager(
                                tenantId = session.tenantId,
                                tenantSlug = activeTenant?.slug,
                                api = api,
                                printerRouter = printerRouter,
                                tenantName = session.tenantName,
                                baseUrl = currentBaseUrl,
                                attemptStore = attemptStore,
                                canPreviewDiscount = role == "owner" || role == "admin"
                            ).also { activePosManager = it }
                        }

                        val billingSvc = remember(session.tenantId, session.token, currentBaseUrl) {
                            BillingService(
                                api = api,
                                tenantId = session.tenantId,
                                tenantName = session.tenantName,
                                printCounter = printerRouter::printInvoice
                            ).also { activeBillingService = it }
                        }

                        when (currentScreen) {
                            Screen.ORDERS_DASHBOARD -> {
                                var kitchenMode by rememberSaveable(session.tenantId) { mutableStateOf(false) }
                                if (kitchenMode) {
                                    DisposableEffect(Unit) {
                                        val bars = WindowCompat.getInsetsController(window, window.decorView)
                                        bars.hide(WindowInsetsCompat.Type.systemBars())
                                        onDispose { bars.show(WindowInsetsCompat.Type.statusBars()) }
                                    }
                                }
                                OrdersDashboardScreen(
                                    orderManager = orderMgr,
                                    kitchenMode = kitchenMode,
                                    onKitchenModeChange = { kitchenMode = it },
                                    onAnnounceCancellation = announcer::announceOrderCancelled,
                                    onVisibilityChange = { dashboardVisible = it },
                                    billingService = billingSvc,
                                    tenantName = session.tenantName.ifBlank { null },
                                    onNavigateToPos = { currentScreen = Screen.TAKE_ORDER },
                                    onOpenHistory = { currentScreen = Screen.ORDER_HISTORY },
                                    onOpenBackoffice = { currentScreen = Screen.BACKOFFICE }
                                )
                            }
                            Screen.ORDER_HISTORY -> OrderHistoryScreen(
                                orderManager = orderMgr,
                                billingService = billingSvc,
                                tenantName = session.tenantName,
                                onBack = { currentScreen = Screen.ORDERS_DASHBOARD }
                            )
                            Screen.TAKE_ORDER -> {
                                LaunchedEffect(posMgr) {
                                    observeCustomerCart(posMgr.items, posMgr.quantities, customerDisplay::update)
                                }
                                PosScreen(
                                    posManager = posMgr,
                                    onOrderCreated = {
                                        currentScreen = Screen.ORDERS_DASHBOARD
                                        orderMgr.refreshOrders()
                                    },
                                    onBack = { currentScreen = Screen.ORDERS_DASHBOARD }
                                )
                            }
                            Screen.BACKOFFICE -> BackofficeFlow(
                                tenant = session.tenantName,
                                server = currentBaseUrl,
                                lastInteraction = { lastInteraction },
                                verify = { email, password ->
                                    BackofficeAccess.open(
                                        session.tenantId, role, api, MobileLoginRequest(email, password),
                                        ownerClient = { token -> NetworkClient.create(currentBaseUrl, token) },
                                        onSaved = posMgr::onProductSaved
                                    )
                                },
                                onServerChange = { url -> lifecycleScope.launch { authManager.logout(); updateServerUrl(url) } },
                                onLogout = { lifecycleScope.launch { authManager.logout() } },
                                onBack = { currentScreen = Screen.ORDERS_DASHBOARD },
                                printers = { back -> PrinterSettingsScreen(router = printerRouter, onBack = back) }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun requestScreenPinOnce() {
        if (screenPinRequested || getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        // Permitir que el operador abra Ajustes durante la activación inicial de la Pi.
        if (application is PosUpdates && Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) return

        // No insistir si el operador cancela el aviso o desfija el POS manualmente.
        screenPinRequested = true
        val activityManager = getSystemService(ActivityManager::class.java)
        if (activityManager.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE) {
            try {
                startLockTask()
            } catch (error: SecurityException) {
                Log.w("MainActivity", "Android no permitió fijar la pantalla", error)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SCREEN_PIN_REQUESTED, screenPinRequested)
    }

    private fun hideNavigationBar() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.navigationBars())
        }
    }

    override fun onResume() {
        super.onResume()
        hideNavigationBar()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideNavigationBar()
            requestScreenPinOnce()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        announcer.shutdown()
        activeOrderManager?.stopListening()
        try {
            unregisterReceiver(usbReceiver)
        } catch (_: Exception) {}
    }
}
