package com.swipewipe.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.swipewipe.core.model.AppSettings
import com.swipewipe.core.model.MediaCategory
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.model.ReviewFilter
import com.swipewipe.core.model.ReviewSessionConfig
import com.swipewipe.core.ui.components.EmptyState
import com.swipewipe.core.ui.theme.SwipeWipeTheme
import com.swipewipe.feature.albums.AlbumsScreen
import com.swipewipe.feature.albums.AlbumsViewModel
import com.swipewipe.feature.clean.CleanScreen
import com.swipewipe.feature.clean.CleanViewModel
import com.swipewipe.feature.gallery.GalleryScreen
import com.swipewipe.feature.gallery.GalleryViewModel
import com.swipewipe.feature.settings.SettingsScreen
import com.swipewipe.feature.settings.SettingsViewModel
import com.swipewipe.feature.storage.StorageScreen
import com.swipewipe.feature.storage.StorageViewModel
import com.swipewipe.feature.trash.TrashScreen
import com.swipewipe.feature.trash.TrashViewModel
import com.swipewipe.feature.viewer.ViewerScreen
import com.swipewipe.feature.viewer.ViewerViewModel
import kotlinx.coroutines.launch

private data class Destination(val route: String, val label: String, val icon: ImageVector)
private data class MediaAccess(val hasAccess: Boolean, val limited: Boolean)

private val destinations = listOf(
    Destination("gallery", "Gallery", Icons.Filled.PhotoLibrary),
    Destination("albums", "Albums", Icons.Filled.Album),
    Destination("clean", "Clean", Icons.Filled.CleaningServices),
    Destination("bin", "Recycle Bin", Icons.Filled.Delete),
    Destination("settings", "Settings", Icons.Filled.Settings),
)

@Composable
fun SwipeWipeApp(container: AppContainer, activity: MainActivity) {
    val settings by container.settingsRepository.settings.collectAsState(initial = AppSettings())
    var authenticated by remember { mutableStateOf(false) }
    var authenticationError by remember { mutableStateOf<String?>(null) }
    val locked = settings.biometricProtection && !authenticated
    val scope = rememberCoroutineScope()
    LaunchedEffect(locked) {
        if (locked) {
            activity.authenticate { success, error ->
                authenticated = success
                authenticationError = if (success) null else error
            }
        }
    }
    SwipeWipeTheme(themeMode = settings.themeMode, dynamicColor = settings.dynamicColor) {
        when {
            locked -> EmptyState(
                icon = Icons.Filled.Lock,
                title = "SwipeWipe is locked",
                body = authenticationError ?: "Use biometrics or your device screen lock to open your private library.",
                actionLabel = "Unlock",
                onAction = {
                    activity.authenticate { success, error ->
                        authenticated = success
                        authenticationError = if (success) null else error
                    }
                },
            )
            else -> MediaPermissionGate(container) {
                MainNavigation(
                    container = container,
                    settings = settings,
                    onBiometricChange = { enabled ->
                        activity.authenticate { success, error ->
                            if (success) {
                                scope.launch { container.settingsRepository.setBiometricProtection(enabled) }
                                authenticated = enabled
                                authenticationError = null
                            } else authenticationError = error
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun MediaPermissionGate(container: AppContainer, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var permissionVersion by remember { mutableIntStateOf(0) }
    val access = remember(permissionVersion) { mediaAccess(context) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionVersion++
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permissionVersion++
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(access.hasAccess) {
        if (access.hasAccess) container.mediaRepository.synchronize()
    }
    if (!access.hasAccess) {
        EmptyState(
            icon = Icons.Filled.PhotoLibrary,
            title = "Let SwipeWipe find your media",
            body = "Photos and videos stay on this device. You can grant full library access or choose only selected items in Android's photo picker.",
            actionLabel = "Choose media access",
            onAction = { launcher.launch(mediaPermissions()) },
        )
    } else {
        Box(Modifier.fillMaxSize()) {
            content()
            if (access.limited) {
                Button(
                    onClick = { launcher.launch(mediaPermissions()) },
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 100.dp),
                ) { Text("Limited access · add photos") }
            }
        }
    }
}

@Composable
private fun MainNavigation(
    container: AppContainer,
    settings: AppSettings,
    onBiometricChange: (Boolean) -> Unit,
) {
    val navController = rememberNavController()
    val currentEntry by navController.currentBackStackEntryAsState()
    val route = currentEntry?.destination?.route
    val mainRoute = route == null || destinations.any { route.startsWith(it.route) }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun navigate(destination: Destination) {
        navController.navigate(destination.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Scaffold(
            bottomBar = {
                if (mainRoute && !wide) {
                    NavigationBar {
                        destinations.forEach { destination ->
                            NavigationBarItem(
                                selected = route?.startsWith(destination.route) == true,
                                onClick = { navigate(destination) },
                                icon = { Icon(destination.icon, contentDescription = destination.label) },
                                label = { Text(destination.label) },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(Modifier.fillMaxSize().padding(innerPadding)) {
                if (mainRoute && wide) {
                    NavigationRail {
                        destinations.forEach { destination ->
                            NavigationRailItem(
                                selected = route?.startsWith(destination.route) == true,
                                onClick = { navigate(destination) },
                                icon = { Icon(destination.icon, contentDescription = destination.label) },
                                label = { Text(destination.label) },
                            )
                        }
                    }
                }
                NavHost(
                    navController = navController,
                    startDestination = "gallery",
                    modifier = Modifier.weight(1f),
                ) {
                    composable(
                        route = "gallery?bucket={bucket}&category={category}",
                        arguments = listOf(
                            navArgument("bucket") { nullable = true; defaultValue = null },
                            navArgument("category") { nullable = true; defaultValue = null },
                        ),
                    ) { entry ->
                        val bucket = entry.arguments?.getString("bucket")
                        val category = entry.arguments?.getString("category")?.let { runCatching { MediaCategory.valueOf(it) }.getOrNull() }
                        val gallery: GalleryViewModel = viewModel {
                            GalleryViewModel(container.mediaRepository, container.settingsRepository, container.trashRepository, bucket, category)
                        }
                        GalleryScreen(
                            viewModel = gallery,
                            title = when {
                                bucket != null -> "Album"
                                category != null -> category.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
                                else -> "Gallery"
                            },
                            onOpenViewer = { item -> navController.navigate("viewer/${android.net.Uri.encode(item.key)}") },
                        )
                    }
                    composable("albums") {
                        val albums: AlbumsViewModel = viewModel { AlbumsViewModel(container.mediaRepository, container.settingsRepository) }
                        AlbumsScreen(
                            viewModel = albums,
                            onOpenAlbum = { album -> navController.navigate("gallery?bucket=${android.net.Uri.encode(album.key)}") },
                            onOpenCategory = { category -> navController.navigate("gallery?category=${category.name}") },
                        )
                    }
                    composable(
                        route = "clean?category={category}",
                        arguments = listOf(navArgument("category") { nullable = true; defaultValue = null }),
                    ) { entry ->
                        val category = entry.arguments?.getString("category")?.let { runCatching { MediaCategory.valueOf(it) }.getOrNull() }
                        val clean: CleanViewModel = viewModel {
                            CleanViewModel(container.mediaRepository, container.reviewRepository, container.trashRepository, container.settingsRepository)
                        }
                        LaunchedEffect(category) {
                            if (category != null) {
                                clean.startSession(ReviewSessionConfig(filter = ReviewFilter(category = category, unreviewedOnly = true)))
                            }
                        }
                        CleanScreen(viewModel = clean)
                    }
                    composable("bin") {
                        val trash: TrashViewModel = viewModel { TrashViewModel(container.trashRepository) }
                        TrashScreen(viewModel = trash)
                    }
                    composable("settings") {
                        val settingsViewModel: SettingsViewModel = viewModel {
                            SettingsViewModel(container.settingsRepository, container.reviewRepository, container.trashRepository)
                        }
                        SettingsScreen(
                            viewModel = settingsViewModel,
                            onOpenStorage = { navController.navigate("storage") },
                            onOpenAlbums = { navigate(destinations[1]) },
                            onRequestNotifications = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            },
                            onBiometricChange = onBiometricChange,
                        )
                    }
                    composable("storage") {
                        val storage: StorageViewModel = viewModel { StorageViewModel(container.storageRepository) }
                        StorageScreen(
                            viewModel = storage,
                            onBack = { navController.popBackStack() },
                            onClean = { category -> navController.navigate("clean?category=${category.name}") },
                        )
                    }
                    composable(
                        route = "viewer/{key}",
                        arguments = listOf(navArgument("key") { nullable = false }),
                    ) { entry ->
                        val key = entry.arguments?.getString("key").orEmpty()
                        val viewer: ViewerViewModel = viewModel {
                            ViewerViewModel(key, container.mediaRepository, container.trashRepository)
                        }
                        ViewerScreen(viewModel = viewer, settings = settings, onClose = { navController.popBackStack() })
                    }
                }
            }
        }
    }
}

private fun mediaPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
    )
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun mediaAccess(context: Context): MediaAccess {
    fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
            val full = granted(Manifest.permission.READ_MEDIA_IMAGES) && granted(Manifest.permission.READ_MEDIA_VIDEO)
            val selected = granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            MediaAccess(full || selected || granted(Manifest.permission.READ_MEDIA_IMAGES) || granted(Manifest.permission.READ_MEDIA_VIDEO), !full)
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            val images = granted(Manifest.permission.READ_MEDIA_IMAGES)
            val videos = granted(Manifest.permission.READ_MEDIA_VIDEO)
            MediaAccess(images || videos, !(images && videos))
        }
        else -> MediaAccess(granted(Manifest.permission.READ_EXTERNAL_STORAGE), false)
    }
}
