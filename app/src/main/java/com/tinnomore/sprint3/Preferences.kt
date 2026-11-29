package com.tinnomore.sprint3

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

enum class Appearance(val label: String) { SYSTEM("Igual al sistema"), LIGHT("Modo claro"), DARK("Modo oscuro") }

class SprintPreferences(context: Context) {
    val prefs: SharedPreferences = context.applicationContext.getSharedPreferences("sprint3_preferences", Context.MODE_PRIVATE)
    fun appearance(): Appearance = runCatching { Appearance.valueOf(prefs.getString("appearance", "SYSTEM")!!) }.getOrDefault(Appearance.SYSTEM)
    fun appearance(value: Appearance) { prefs.edit().putString("appearance", value.name).apply() }
    fun tutorialDone(id: Long, screen: String = "general") = prefs.getBoolean("tutorial_screen_${id}_$screen", false)
    fun tutorialSeen(id: Long, screen: String) = tutorialDone(id, screen) || prefs.getBoolean("tutorial_seen_${id}_$screen", false)
    fun markTutorialSeen(id: Long, screen: String) { prefs.edit().putBoolean("tutorial_seen_${id}_$screen", true).apply() }
    fun finishTutorial(id: Long, screen: String = "general") { prefs.edit().putBoolean("tutorial_screen_${id}_$screen", true).apply() }
    fun askComparison(id: Long) = prefs.getBoolean("compare_$id", true)
    fun disableComparison(id: Long) { prefs.edit().putBoolean("compare_$id", false).apply() }
    val changes get() = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(System.nanoTime()) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(System.nanoTime())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
}

@Composable
fun rememberSprintPreferences(): SprintPreferences {
    val context = LocalContext.current.applicationContext
    return remember(context) { SprintPreferences(context) }
}

@Composable
fun appearancePreference(): Appearance {
    val store = rememberSprintPreferences()
    val revision by remember(store) { store.changes }.collectAsState(0L)
    return remember(revision) { store.appearance() }
}

/** Navigation intent stays in memory until authentication completes; it never starts audio. */
object SprintDestination {
    val pending = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}
