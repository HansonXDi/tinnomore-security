package com.tinnomore.ui.navigation

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.tinnomore.data.db.entity.UserRole
import com.tinnomore.ui.screen.admin.AdminScreen
import com.tinnomore.ui.screen.auth.LoginScreen
import com.tinnomore.ui.screen.auth.RegisterScreen
import com.tinnomore.crisis.CrisisQuickScreen
import com.tinnomore.ui.screen.patient.*
import com.tinnomore.ui.screen.specialist.SpecialistHomeScreen
import com.tinnomore.util.NotchProcessor
import com.tinnomore.viewmodel.AuthViewModel

// Curvas y duraciones de movimiento de Material 3 para transiciones entre pantallas.
private val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
private const val MotionEnterMs = 350
private const val MotionExitMs = 200

sealed class Screen(val route: String) {
    object Login : Screen("login")
    object Register : Screen("register")
    object PatientMain : Screen("patient_main?noiseType={noiseType}&openTherapy={openTherapy}")
    object Crisis : Screen("crisis")
    object SpecialistHome : Screen("specialist_home")
    object Admin : Screen("admin")
    object History : Screen("history")
    object Profile : Screen("profile")
    object EditProfile : Screen("edit_profile")
    object Settings : Screen("settings")
    object Connections : Screen("connections")
}

@Composable
fun AppNavigation() {
    val nav=rememberNavController()
    val appContext=LocalContext.current.applicationContext
    val auth: AuthViewModel=viewModel()
    val user by auth.currentUser.collectAsState()
    val loading by auth.isSessionLoading.collectAsState()
    var routedUserId by rememberSaveable { mutableStateOf<Long?>(null) }
    var routedRole by rememberSaveable { mutableStateOf<String?>(null) }
    if(loading && user==null) {
        // 0.5.8: pantalla de carga con la marca, continuación visual del splash.
        Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
            androidx.compose.foundation.Image(
                painter=androidx.compose.ui.res.painterResource(if(com.tinnomore.ui.theme.isTinDarkTheme()) com.tinnomore.R.drawable.logo_tinnomore_dark else com.tinnomore.R.drawable.logo_tinnomore_light),
                contentDescription="TinNoMore",
                modifier=Modifier.width(200.dp)
            )
            Spacer(Modifier.height(24.dp))
            CircularProgressIndicator(Modifier.size(28.dp),strokeWidth=3.dp)
            Spacer(Modifier.height(12.dp))
            Text("Recuperando tu sesión…",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    // One navigation owner: successful login/registration updates the session.
    LaunchedEffect(user?.id,user?.role) {
        com.tinnomore.widget.TherapyWidgetProvider.refresh(appContext)
        // Preserve the restored route (including a pending camera result) for the same account.
        val restoredRoute=nav.currentDestination?.route
        if(user!=null && routedUserId==user?.id && routedRole==user?.role?.name && restoredRoute!=null && restoredRoute!="login" && restoredRoute!="register") return@LaunchedEffect
        routedUserId=user?.id
        routedRole=user?.role?.name
        val destination=when(user?.role) {
            UserRole.PATIENT -> "patient_main"
            UserRole.SPECIALIST -> Screen.SpecialistHome.route
            UserRole.ADMIN -> Screen.Admin.route
            null -> Screen.Login.route
        }
        nav.navigate(destination) { popUpTo(0) { inclusive=true }; launchSingleTop=true }
    }
    val lifecycleOwner=androidx.compose.ui.platform.LocalLifecycleOwner.current
    LaunchedEffect(user?.id,lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            // 0.5.9: antes se sincronizaba cada 60 s con la app abierta (varias consultas por minuto
            // y por persona al VPS). Ahora: al volver a la app si pasaron 2 min, y luego cada 5 min.
            // Guardar datos sigue sincronizando al momento (ApiSyncWorker.changed()).
            if(user!=null) while(true) {
                com.tinnomore.data.remote.ApiSyncWorker.enqueueIfStale(appContext,maxAgeMs=2*60_000L)
                kotlinx.coroutines.delay(5*60_000L)
            }
        }
    }
    val requested by com.tinnomore.sprint3.SprintDestination.pending.collectAsState()
    LaunchedEffect(user?.id,requested) {
        if(user != null) {
            com.tinnomore.sprint3.TherapyReminders.restore(appContext)
            if(requested == "therapy" && user?.role == UserRole.PATIENT) nav.navigate("patient_main?openTherapy=true") { launchSingleTop=true }
            if(requested == "connections") nav.navigate("connections")
            // 0.5.9: acceso rápido «Modo crisis» desde el ícono de la app.
            if(requested == "crisis" && user?.role == UserRole.PATIENT) nav.navigate(Screen.Crisis.route) { launchSingleTop=true }
            com.tinnomore.sprint3.SprintDestination.pending.value = null
        } else com.tinnomore.sprint3.TherapyReminders.cancel(appContext)
    }
    val backStack by nav.currentBackStackEntryAsState()
    CompositionLocalProvider(com.tinnomore.sprint3.LocalTutorialUser provides (user?.id ?: 0L)) {
    Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally) {
    // 0.5.10: aviso para reconectar cuando vence la sesión del servidor (el paciente sigue dentro).
    val reauth by com.tinnomore.data.remote.ApiRuntime.initialize(appContext).needsReauth.collectAsState()
    val showReauth=reauth && user?.role==UserRole.PATIENT
    user?.let { com.tinnomore.ui.components.ReauthBanner(it,Modifier.windowInsetsPadding(WindowInsets.statusBars)) }
    // 0.5.8: transición de eje compartido de Material 3 (entra con "emphasized decelerate",
    // sale con "emphasized accelerate"), más corta que el fundido de 700 ms por defecto.
    // En tablets y plegables el contenido se limita a 840 dp de ancho (guía MD3).
    NavHost(navController=nav,startDestination=Screen.Login.route,modifier=Modifier.weight(1f).widthIn(max=840.dp).fillMaxWidth().then(if(showReauth) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier),
        enterTransition={ fadeIn(tween(MotionEnterMs,delayMillis=50,easing=EmphasizedDecelerate)) + slideInHorizontally(tween(MotionEnterMs,easing=EmphasizedDecelerate)) { it/12 } },
        exitTransition={ fadeOut(tween(MotionExitMs,easing=EmphasizedAccelerate)) },
        popEnterTransition={ fadeIn(tween(MotionEnterMs,delayMillis=50,easing=EmphasizedDecelerate)) + slideInHorizontally(tween(MotionEnterMs,easing=EmphasizedDecelerate)) { -it/12 } },
        popExitTransition={ fadeOut(tween(MotionExitMs,easing=EmphasizedAccelerate)) + slideOutHorizontally(tween(MotionExitMs,easing=EmphasizedAccelerate)) { it/12 } }) {
        helpComposable(Screen.Login.route) {
            LoginScreen(authViewModel=auth,onLoginSuccess={},onRegister={ nav.navigate(Screen.Register.route) })
        }
        helpComposable(Screen.Register.route) {
            RegisterScreen(authViewModel=auth,onRegistered={},onBack={ nav.popBackStack() })
        }
        helpComposable(Screen.PatientMain.route,arguments=listOf(navArgument("noiseType") {
            type=NavType.StringType; nullable=true
        }, navArgument("openTherapy") { type=NavType.BoolType; defaultValue=false })) { entry ->
            if(user?.role==UserRole.PATIENT) {
                val noise=runCatching { entry.arguments?.getString("noiseType")?.let { NotchProcessor.NoiseType.valueOf(it) } }.getOrNull()
                PatientMainScreen(user=user,onCrisisClick={ nav.navigate(Screen.Crisis.route) },
                    onLogout={ auth.logout() },initialNoiseType=noise,openTherapy=entry.arguments?.getBoolean("openTherapy")==true,
                    onProfile={ nav.navigate(Screen.Profile.route) },onHistory={ nav.navigate(Screen.History.route) },
                    onSettings={ nav.navigate(Screen.Settings.route) })
            }
        }
        helpComposable(Screen.Crisis.route) {
            if(user?.role==UserRole.PATIENT) CrisisQuickScreen(user!!.id,onBack={ nav.popBackStack() },onNavigateToTherapy={ noise ->
                nav.navigate(if(noise==null) "patient_main" else "patient_main?noiseType=${noise.name}") {
                    popUpTo(Screen.PatientMain.route) { inclusive=true }
                }
            })
        }
        helpComposable(Screen.History.route) {
            if(user?.role==UserRole.PATIENT) PatientHistoryScreen(user!!.id,onBack={ nav.popBackStack() })
        }
        helpComposable(Screen.Profile.route) {
            if(user?.role==UserRole.PATIENT) PatientProfileScreen(user!!,onBack={ nav.popBackStack() },
                onEdit={ nav.navigate(Screen.EditProfile.route) },onHistory={ nav.navigate(Screen.History.route) },
                onConnections={ nav.navigate(Screen.Connections.route) },onPhoto={nav.navigate("photo")})
        }
        helpComposable(Screen.EditProfile.route) {
            if(user?.role in listOf(UserRole.PATIENT, UserRole.SPECIALIST)) EditProfileScreen(user!!,onBack={ nav.popBackStack() },onUpdated={
                auth.refreshCurrentUser(); nav.popBackStack()
            })
        }
        helpComposable("photo") { user?.let { com.tinnomore.sprint3.PhotoScreen(it) {nav.popBackStack()} } }
        helpComposable("library") { com.tinnomore.sprint3.LibraryScreen { nav.popBackStack() } }
        helpComposable(Screen.Settings.route) {
            if(user!=null) SettingsScreen(user,onLogout={ auth.logout() },onBack={ nav.popBackStack() },
                showBackButton=true,onConnections={ nav.navigate(Screen.Connections.route) },onProfile={ nav.navigate(if(user?.role==UserRole.PATIENT) Screen.Profile.route else Screen.EditProfile.route) },onLibrary={nav.navigate("library")})
        }
        helpComposable(Screen.Connections.route) {
            user?.let { com.tinnomore.sprint3.ConnectionsScreen(it,onBack={nav.popBackStack()}) }
        }
        helpComposable(Screen.SpecialistHome.route) {
            if(user?.role==UserRole.SPECIALIST) SpecialistHomeScreen(specialist=user,onLogout={ auth.logout() },onPhoto={nav.navigate("photo")},onConnections={nav.navigate("connections")},onSettings={nav.navigate("settings")},onEdit={nav.navigate(Screen.EditProfile.route)})
        }
        helpComposable(Screen.Admin.route) {
            if(user?.role==UserRole.ADMIN) AdminScreen(user=user,onLogout={ auth.logout() })
        }
    }
    if(user?.role == UserRole.PATIENT && backStack?.destination?.route?.substringBefore('?') != "patient_main") {
        NotchTherapyMiniPlayer(patientId = user!!.id, modifier = Modifier.fillMaxWidth().navigationBarsPadding())
    }

}
    }

}

/** Keep help tied to its entry, including while the previous screen animates out. */
internal fun androidx.navigation.NavGraphBuilder.helpComposable(
    route: String,
    arguments: List<androidx.navigation.NamedNavArgument> = emptyList(),
    content: @Composable (androidx.navigation.NavBackStackEntry) -> Unit
) {
    composable(route, arguments = arguments) { entry ->
        val help = when(route.substringBefore('?')) {
            "patient_main" -> "general"
            "specialist_home" -> "specialist"
            else -> route.substringBefore('?')
        }
        CompositionLocalProvider(com.tinnomore.sprint3.LocalScreenHelp provides help) { content(entry) }
    }
}
