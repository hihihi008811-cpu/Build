package com.modstudio.app.ui.navigation

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.modstudio.app.AppContainer
import com.modstudio.app.ui.AppViewModelFactory
import com.modstudio.app.ui.apk.ApkManagerScreen
import com.modstudio.app.ui.apk.ApkManagerViewModel
import com.modstudio.app.ui.editor.AssistantViewModel
import com.modstudio.app.ui.editor.EditorScreen
import com.modstudio.app.ui.editor.EditorViewModel
import com.modstudio.app.ui.mod.ModScreen
import com.modstudio.app.ui.mod.ModViewModel
import com.modstudio.app.ui.mod.PatchLabViewModel
import com.modstudio.app.ui.settings.SettingsScreen
import com.modstudio.app.ui.settings.SettingsViewModel
import com.modstudio.app.ui.studio.GeminiStudioScreen
import com.modstudio.app.ui.studio.StudioViewModel

enum class Screen(val route: String, val label: String, val icon: ImageVector) {
    Mod("mod", "Mod", Icons.Filled.Extension),
    Apk("apk", "APK", Icons.Filled.Inventory2),
    Editor("editor", "Editor", Icons.Filled.Code),
    Studio("studio", "Studio", Icons.Filled.AutoAwesome),
    Settings("settings", "Cài đặt", Icons.Filled.Settings),
}

private fun NavHostController.goTab(s: Screen) {
    navigate(s.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun ModStudioRoot(container: AppContainer) {
    val factory = remember(container) { AppViewModelFactory(container) }

    // ViewModel gắn với Activity -> giữ nguyên trạng thái khi chuyển tab / xoay màn hình.
    val apkVm: ApkManagerViewModel = viewModel(factory = factory)
    val editorVm: EditorViewModel = viewModel(factory = factory)
    val assistantVm: AssistantViewModel = viewModel(factory = factory)
    val studioVm: StudioViewModel = viewModel(factory = factory)
    val settingsVm: SettingsViewModel = viewModel(factory = factory)
    val modVm: ModViewModel = viewModel(factory = factory)
    val labVm: PatchLabViewModel = viewModel(factory = factory)

    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route

    // File .zip/.apk/.xapk được mở từ app khác -> nhảy sang tab Mod và xử lý.
    val incoming by container.incoming.collectAsState()
    LaunchedEffect(incoming) {
        incoming?.let { uri ->
            container.incoming.value = null
            nav.goTab(Screen.Mod)
            modVm.handleIncoming(uri)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        // Từng màn hình tự xử lý inset status bar (TopAppBar); NavigationBar tự xử lý inset đáy.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            NavigationBar {
                Screen.entries.forEach { s ->
                    NavigationBarItem(
                        selected = route == s.route,
                        onClick = { nav.goTab(s) },
                        icon = { Icon(s.icon, contentDescription = s.label) },
                        label = { Text(s.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = Screen.Mod.route,
            modifier = Modifier.padding(padding).consumeWindowInsets(padding).imePadding(),
        ) {
            composable(Screen.Mod.route) {
                ModScreen(
                    vm = modVm,
                    lab = labVm,
                    snackbar = snackbar,
                    onGoApk = { nav.goTab(Screen.Apk) },
                    onOpenSettings = { nav.goTab(Screen.Settings) },
                )
            }
            composable(Screen.Apk.route) {
                ApkManagerScreen(
                    vm = apkVm,
                    snackbar = snackbar,
                    onOpenFile = { file ->
                        editorVm.open(file)
                        nav.goTab(Screen.Editor)
                    },
                )
            }
            composable(Screen.Editor.route) {
                EditorScreen(
                    vm = editorVm,
                    assistant = assistantVm,
                    snackbar = snackbar,
                    onOpenSettings = { nav.goTab(Screen.Settings) },
                    onGoApk = { nav.goTab(Screen.Apk) },
                )
            }
            composable(Screen.Studio.route) {
                GeminiStudioScreen(
                    vm = studioVm,
                    snackbar = snackbar,
                    onOpenSettings = { nav.goTab(Screen.Settings) },
                )
            }
            composable(Screen.Settings.route) {
                SettingsScreen(vm = settingsVm, snackbar = snackbar)
            }
        }
    }
}
