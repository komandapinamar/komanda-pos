package com.komanda.business.pi

import android.app.AlertDialog
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.komanda.business.BuildConfig
import com.komanda.business.PosUpdates
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val CHECK_INTERVAL = 15 * 60_000L
private const val RETRY = "No se pudo actualizar. Se reintentará automáticamente."

class PiApplication : Application(), PosUpdates {
    override var status by mutableStateOf("Buscando actualizaciones…")
        private set
    private val confirmation = MutableStateFlow<Intent?>(null)

    override fun start(activity: ComponentActivity, ready: () -> Boolean) {
        if (!packageManager.canRequestPackageInstalls()) {
            status = "Falta autorizar las actualizaciones en Ajustes"
            AlertDialog.Builder(activity)
                .setTitle("Actualizaciones de Komanda POS")
                .setMessage("Permití que Komanda POS instale sus actualizaciones en esta Raspberry Pi. " +
                    "Activá «Permitir desde esta fuente» y volvé al POS.")
                .setPositiveButton("Abrir ajustes") { _, _ ->
                    val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
                    if (settings.resolveActivity(packageManager) != null) activity.startActivity(settings)
                    else activity.startActivity(Intent(Settings.ACTION_SETTINGS))
                }
                .setNegativeButton("Más tarde", null)
                .show()
        }
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (!packageManager.canRequestPackageInstalls()) return@repeatOnLifecycle
                while (true) {
                    try {
                        val pending = confirmation.value
                        if (pending != null) {
                            if (ready()) {
                                confirmation.value = null
                                activity.startActivity(pending)
                            }
                            delay(15_000)
                            continue
                        }
                        val release = withContext(Dispatchers.IO) {
                            PiChannel.latest(BuildConfig.VERSION_CODE.toLong())
                        }
                        if (release == null) {
                            status = "Última versión publicada"
                        } else {
                            status = "Actualización disponible. Esperando una pausa en las ventas."
                            // Mientras hay pedidos basta consultar el estado local.
                            val idle = withTimeoutOrNull(CHECK_INTERVAL) {
                                while (!ready()) delay(15_000)
                                true
                            } ?: false
                            if (!idle) continue
                            prepare(release, ready)
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        status = RETRY
                    }
                    withTimeoutOrNull(CHECK_INTERVAL) { confirmation.filterNotNull().first() }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun verify(file: File, release: PiRelease) {
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val apk = requireNotNull(packageManager.getPackageArchiveInfo(file.path, flags))
        val installed = packageManager.getPackageInfo(packageName, flags)
        val signer = requireNotNull(installed.signingInfo?.apkContentsSigners?.singleOrNull())
        require(release.code > installed.longVersionCode)
        require(release.matches(apk.packageName, apk.longVersionCode, apk.versionName,
            apk.signingInfo?.apkContentsSigners?.singleOrNull() == signer))
    }

    private suspend fun prepare(release: PiRelease, ready: () -> Boolean) {
        status = "Descargando actualización…"
        withContext(Dispatchers.IO) {
            val file = File.createTempFile("pos-", ".apk", cacheDir)
            try {
                PiChannel.download(release, file)
                verify(file, release)
                val installer = packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(packageName)
                    setSize(file.length())
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
                var committed = false
                try {
                    installer.openSession(id).use { session ->
                        session.openWrite("base.apk", 0, file.length()).use { output ->
                            file.inputStream().use { it.copyTo(output) }
                            session.fsync(output)
                        }
                        // El operador pudo empezar una venta durante la descarga o la copia.
                        withContext(Dispatchers.Main.immediate) {
                            if (ready() && packageManager.canRequestPackageInstalls()) {
                                val callback = PendingIntent.getBroadcast(this@PiApplication, id,
                                    Intent(this@PiApplication, InstallResultReceiver::class.java),
                                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                                status = "Instalando actualización…"
                                session.commit(callback.intentSender)
                                committed = true
                            } else {
                                status = "Actualización aplazada hasta la próxima pausa"
                            }
                        }
                    }
                } finally {
                    if (!committed) installer.abandonSession(id)
                }
            } finally {
                file.delete()
            }
        }
    }

    internal fun result(intent: Intent) {
        status = when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> "Actualización instalada"
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                confirmation.value = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                "Android requiere confirmar la actualización"
            }
            else -> RETRY
        }
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as PiApplication).result(intent)
    }
}
