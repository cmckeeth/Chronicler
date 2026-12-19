package app.chronicler

import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.NavType

class MainActivity : androidx.appcompat.app.AppCompatActivity() {
    private lateinit var auth: AuthStore
    private var coldStart = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Turning the phone round rebuilds the screen; that isn't a fresh start, so don't lock for it.
        coldStart = savedInstanceState == null
        CrashReporter.install()
        enableEdgeToEdge()
        requestNotificationPermission()
        auth = AuthStore(applicationContext)
        // Restore the saved theme before first composition so the app paints the right look.
        Theme.themeMode = auth.loadThemeMode()
        openFromWidget(intent)
        ChroniclerWidget.refresh(applicationContext)   // after an update or a forced stop, redraw it
        setContent { App(auth) }
    }

    override fun onStart() {
        super.onStart()
        AppLock.onStart(this, auth.useAppLock && auth.isAuthenticated, coldStart)
        coldStart = false
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) AppLock.onStop()
    }

    // The home-screen widget opens a book (and maybe starts it). singleTop, so a widget tap
    // while the app is open arrives here instead of stacking a second copy of the app.
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        openFromWidget(intent)
    }

    private fun openFromWidget(intent: android.content.Intent?) {
        val id = intent?.getIntExtra(ChroniclerWidget.EXTRA_BOOK, 0) ?: 0
        if (id > 0) WidgetLaunch.pending = WidgetLaunch.Target(id, intent!!.getBooleanExtra(ChroniclerWidget.EXTRA_PLAY, false))
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }
}

// A book the widget asked to open, waiting for the signed-in NavHost to pick it up.
object WidgetLaunch {
    data class Target(val bookId: Int, val play: Boolean)
    var pending by androidx.compose.runtime.mutableStateOf<Target?>(null)
}

@Composable
fun App(auth: AuthStore) {
    MaterialTheme {
        val base = LocalDensity.current
        CompositionLocalProvider(
            // Bump all text larger app-wide.
            // ARCADE's VT323 body face reads small, so it gets a further 1.18x on top.
            LocalDensity provides Density(base.density,
                base.fontScale * 1.32f * (if (Theme.themeMode == ThemeMode.ARCADE) 1.18f else 1f)),
            LocalTextStyle provides TextStyle(fontFamily = Theme.body, color = Theme.parchment)
        ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Theme.bg) {
          Box(Modifier.fillMaxSize()) {
            // Full-screen electric backdrop behind every screen — the whole app buzzes.
            // Suppressed on the book page until playback starts (see BookPlayerScreen).
            // STEAMPUNK has NO electricity, so the animated backdrop only runs in TESLA mode.
            if (Theme.themeMode == ThemeMode.TESLA) {
                // Static cold backdrop (cyan radial glow + circuit grid) under the bolts.
                TeslaBackdrop(modifier = Modifier.fillMaxSize())
                if (!ElectricState.suppressed) {
                    ElectricBackground(intensity = 1.4f, modifier = Modifier.fillMaxSize())
                }
            } else if (Theme.themeMode == ThemeMode.GARDEN) {
                // Calm verdant backdrop: dark green field + soft green/pink blooms, no electricity.
                GardenBackdrop(modifier = Modifier.fillMaxSize())
            } else if (Theme.themeMode == ThemeMode.ACADEMIA) {
                // Espresso field + brass lamplight + rain on the glass, no electricity.
                AcademiaBackdrop(modifier = Modifier.fillMaxSize())
            } else if (Theme.themeMode == ThemeMode.NOIR) {
                // Near-black field + drifting fog + heavy vignette, no electricity.
                NoirBackdrop(modifier = Modifier.fillMaxSize())
            } else if (Theme.themeMode == ThemeMode.WEST) {
                // Desert dusk: low sun, mesas + saguaros, hanging dust, tumbleweeds.
                WestBackdrop(modifier = Modifier.fillMaxSize())
            } else if (Theme.themeMode == ThemeMode.NEON) {
                // Vaporwave: banded sun, scrolling perspective grid, palms, scanlines.
                NeonBackdrop(modifier = Modifier.fillMaxSize())
            } else if (Theme.themeMode == ThemeMode.FORGE) {
                // Obsidian and lava: glowing fissures, molten pool, spitting sparks.
                ForgeBackdrop(modifier = Modifier.fillMaxSize())
            } else if (Theme.themeMode == ThemeMode.RANSOM) {
                // Photocopied paper: halftone, toner streaks, tape at the corners.
                RansomBackdrop(modifier = Modifier.fillMaxSize())
            } else if (Theme.themeMode == ThemeMode.ABYSS) {
                // The deep: light shafts, marine snow, jellyfish, a lure — and the eyes.
                AbyssBackdrop(modifier = Modifier.fillMaxSize())
            } else if (Theme.themeMode == ThemeMode.ARCADE) {
                // 8-bit cabinet: pixel stars, marching invaders, a ship, a UFO, scanlines.
                ArcadeBackdrop(modifier = Modifier.fillMaxSize())
            }
            // Inset content below the status bar / camera cutout and above the nav bar.
            Box(Modifier.fillMaxSize().systemBarsPadding()) {
                if (!auth.isAuthenticated) {
                    // Signing in needs the server; downloaded books don't — so the login
                    // screen can hand off straight to the offline library.
                    val offlineNav = rememberNavController()
                    NavHost(navController = offlineNav, startDestination = "login") {
                        composable("login") { LoginScreen(auth, onOfflineLibrary = { offlineNav.navigate("offline") }) }
                        composable("offline") {
                            OfflineScreen(auth, onBack = { offlineNav.popBackStack() },
                                onOpenBook = { offlineNav.navigate("book/$it") })
                        }
                        composable(
                            "book/{id}",
                            arguments = listOf(navArgument("id") { type = NavType.IntType })
                        ) { entry ->
                            BookPlayerScreen(
                                auth, offlineNav,
                                bookId = entry.arguments?.getInt("id") ?: 0
                            )
                        }
                    }
                } else {
                    val nav = rememberNavController()
                    androidx.compose.runtime.LaunchedEffect(WidgetLaunch.pending) {
                        val target = WidgetLaunch.pending ?: return@LaunchedEffect
                        WidgetLaunch.pending = null
                        val here = nav.currentBackStackEntry
                        val sameBook = here?.destination?.route?.startsWith("book/") == true &&
                            here.arguments?.getInt("id") == target.bookId
                        // Already on that book: leave its player alone. Otherwise open it.
                        if (!sameBook) nav.navigate("book/${target.bookId}?play=${target.play}")
                    }
                    NavHost(navController = nav, startDestination = "landing") {
                        composable("landing") { LandingScreen(auth, nav) }
                        composable("archive") { ArchiveScreen(auth, nav) }
                        composable("offline") {
                            OfflineScreen(auth, onBack = { nav.popBackStack() },
                                onOpenBook = { nav.navigate("book/$it") })
                        }
                        composable(
                            "collection/{id}",
                            arguments = listOf(navArgument("id") { type = NavType.IntType })
                        ) { entry ->
                            CollectionScreen(
                                auth, nav,
                                collectionId = entry.arguments?.getInt("id") ?: 0
                            )
                        }
                        composable(
                            "book/{id}?play={play}",
                            arguments = listOf(
                                navArgument("id") { type = NavType.IntType },
                                navArgument("play") { type = NavType.BoolType; defaultValue = false },
                            )
                        ) { entry ->
                            BookPlayerScreen(
                                auth, nav,
                                bookId = entry.arguments?.getInt("id") ?: 0,
                                autoplay = entry.arguments?.getBoolean("play") ?: false
                            )
                        }
                    }
                }
            }
            // Fingerprint / face lock: covers everything (playback carries on underneath).
            if (auth.isAuthenticated && AppLock.locked) LockScreen()
          }
        }
        }
    }
}
