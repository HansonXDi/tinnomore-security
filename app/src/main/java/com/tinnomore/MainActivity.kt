package com.tinnomore

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tinnomore.ui.navigation.AppNavigation
import com.tinnomore.ui.theme.TinNoMoreTheme
import com.tinnomore.viewmodel.GlobalNotchViewModel

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* no-op */ }

    private fun consumeDestination(intent: android.content.Intent?) {
        intent?.getStringExtra("sprint_destination")?.takeIf { it in setOf("therapy","connections","crisis") }?.let {
            com.tinnomore.sprint3.SprintDestination.pending.value = it
            intent.removeExtra("sprint_destination")
        }
    }
    /** 0.5.9: accesos rápidos al mantener presionado el ícono (Android 7.1+). */
    private fun publishShortcuts() {
        fun shortcut(id: String, label: String, icon: Int, destination: String) =
            androidx.core.content.pm.ShortcutInfoCompat.Builder(this, id)
                .setShortLabel(label)
                .setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(this, icon))
                .setIntent(android.content.Intent(this, MainActivity::class.java)
                    .setAction(android.content.Intent.ACTION_VIEW)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("sprint_destination", destination))
                .build()
        runCatching {
            androidx.core.content.pm.ShortcutManagerCompat.setDynamicShortcuts(this, listOf(
                shortcut("therapy", "Iniciar terapia", R.drawable.shortcut_therapy, "therapy"),
                shortcut("crisis", "Modo crisis", R.drawable.shortcut_crisis, "crisis")
            ))
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeDestination(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        // Debe ir antes de super.onCreate: muestra el logo mientras arranca la app.
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        consumeDestination(intent)
        publishShortcuts()

        // Necesario en API 33+ para poder mostrar la notificación persistente
        // del foreground service del notch global.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            TinNoMoreTheme {
                val globalNotchVm: GlobalNotchViewModel = viewModel()
                // Si el usuario dejó el notch global activado en una sesión
                // anterior, relanza el servicio (Android puede haber matado
                // el proceso en background).
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    globalNotchVm.restoreIfNeeded()
                }
                androidx.compose.material3.Surface(color=androidx.compose.material3.MaterialTheme.colorScheme.background) { AppNavigation() }
            }
        }
    }
}
