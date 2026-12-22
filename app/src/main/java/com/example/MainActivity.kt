package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.core.firebase.configureAppCheck
import com.example.ui.components.VoxelWorkshopBackground
import com.example.ui.screens.AnalysisScreen
import com.example.ui.screens.ConversionScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ImportScreen
import com.example.ui.screens.MyAddonsScreen
import com.example.ui.screens.ReportScreen
import com.example.ui.screens.ResultScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.BasaltSurface
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.Java2BedrockTheme
import com.example.ui.theme.TextMuted
import com.example.ui.viewmodel.AnalysisUiState
import com.example.ui.viewmodel.ConversionUiState
import com.example.ui.viewmodel.MainViewModel

object AppRoutes {
    const val HOME = "home"
    const val IMPORT = "import"
    const val ANALYSIS = "analysis"
    const val REPORT = "report"
    const val CONVERSION = "conversion"
    const val RESULT = "result"
    const val MY_ADDONS = "my_addons"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
}

private data class TopLevelDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val topDestinations = listOf(
    TopLevelDestination(AppRoutes.HOME, "Início", Icons.Filled.Home, Icons.Outlined.Home),
    TopLevelDestination(AppRoutes.IMPORT, "Importar", Icons.Filled.FileUpload, Icons.Outlined.FileUpload),
    TopLevelDestination(AppRoutes.MY_ADDONS, "Add-ons", Icons.Filled.Inventory2, Icons.Outlined.Inventory2),
    TopLevelDestination(AppRoutes.HISTORY, "Histórico", Icons.Filled.History, Icons.Outlined.History),
    TopLevelDestination(AppRoutes.SETTINGS, "Ajustes", Icons.Filled.Settings, Icons.Outlined.Settings),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before rendering UI or creating ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            Java2BedrockTheme {
                Java2BedrockApp()
            }
        }
    }
}

@Composable
fun Java2BedrockApp(
    viewModel: MainViewModel = viewModel(),
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AppRoutes.HOME

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val storageStats by viewModel.storageStats.collectAsStateWithLifecycle()
    val importedFile by viewModel.importedFile.collectAsStateWithLifecycle()
    val analysisState by viewModel.analysisState.collectAsStateWithLifecycle()
    val conversionState by viewModel.conversionState.collectAsStateWithLifecycle()
    val addonsList by viewModel.addonsList.collectAsStateWithLifecycle()
    val historyList by viewModel.historyList.collectAsStateWithLifecycle()
    val validationDialog by viewModel.selectedAddonValidation.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearSnackbar()
    }

    // Automatic navigation when analysis or conversion finishes
    LaunchedEffect(analysisState, currentRoute) {
        if (analysisState is AnalysisUiState.Success && currentRoute == AppRoutes.ANALYSIS) {
            navController.navigate(AppRoutes.REPORT) {
                popUpTo(AppRoutes.ANALYSIS) { inclusive = true }
            }
        }
    }

    LaunchedEffect(conversionState, currentRoute) {
        if (conversionState is ConversionUiState.Success && currentRoute == AppRoutes.CONVERSION) {
            navController.navigate(AppRoutes.RESULT) {
                popUpTo(AppRoutes.CONVERSION) { inclusive = true }
            }
        }
    }

    val showTopLevelNav = currentRoute in topDestinations.map { it.route }

    fun navigateTopLevel(route: String) {
        navController.navigate(route) {
            popUpTo(AppRoutes.HOME) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        VoxelWorkshopBackground {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = {
                    if (showTopLevelNav && !useNavigationRail) {
                        NavigationBar(
                            containerColor = BasaltSurface,
                            modifier = Modifier.navigationBarsPadding(),
                        ) {
                            topDestinations.forEach { dest ->
                                val selected = currentRoute == dest.route
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTopLevel(dest.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = dest.label,
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = dest.label,
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = EmeraldBright,
                                        selectedTextColor = EmeraldBright,
                                        indicatorColor = EmeraldContainer,
                                        unselectedIconColor = TextMuted,
                                        unselectedTextColor = TextMuted,
                                    ),
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    if (showTopLevelNav && useNavigationRail) {
                        NavigationRail(
                            containerColor = BasaltSurface,
                            modifier = Modifier.fillMaxHeight(),
                        ) {
                            topDestinations.forEach { dest ->
                                val selected = currentRoute == dest.route
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTopLevel(dest.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = dest.label,
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = dest.label,
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = EmeraldBright,
                                        selectedTextColor = EmeraldBright,
                                        indicatorColor = EmeraldContainer,
                                        unselectedIconColor = TextMuted,
                                        unselectedTextColor = TextMuted,
                                    ),
                                )
                            }
                        }
                    }

                    NavHost(
                        navController = navController,
                        startDestination = AppRoutes.HOME,
                        modifier = Modifier.weight(1f),
                    ) {
                        composable(AppRoutes.HOME) {
                            HomeScreen(
                                storageStats = storageStats,
                                recentHistory = historyList,
                                addonsCount = addonsList.size,
                                onImportClick = { navigateTopLevel(AppRoutes.IMPORT) },
                                onHistoryClick = { navigateTopLevel(AppRoutes.HISTORY) },
                                onMyAddonsClick = { navigateTopLevel(AppRoutes.MY_ADDONS) },
                                onSettingsClick = { navigateTopLevel(AppRoutes.SETTINGS) },
                            )
                        }

                        composable(AppRoutes.IMPORT) {
                            ImportScreen(
                                importedFile = importedFile,
                                onModSelected = { uri -> viewModel.importModUri(uri) },
                                onAuxiliarySelected = { uri -> viewModel.addAuxiliaryUri(uri) },
                                onClearSelection = { viewModel.clearImportedFile() },
                                onStartAnalysis = {
                                    viewModel.startAnalysis()
                                    navController.navigate(AppRoutes.ANALYSIS)
                                },
                            )
                        }

                        composable(AppRoutes.ANALYSIS) {
                            AnalysisScreen(
                                analysisState = analysisState,
                                onCancel = {
                                    viewModel.cancelAnalysis()
                                    navController.popBackStack()
                                },
                                onRetry = { viewModel.startAnalysis() },
                                onBackToImport = { navController.popBackStack() },
                            )
                        }

                        composable(AppRoutes.REPORT) {
                            val report = (analysisState as? AnalysisUiState.Success)?.report
                            if (report != null) {
                                ReportScreen(
                                    report = report,
                                    settings = settings,
                                    onStartConversion = { cfg ->
                                        viewModel.startConversion(cfg)
                                        navController.navigate(AppRoutes.CONVERSION)
                                    },
                                    onBack = { navController.popBackStack() },
                                )
                            }
                        }

                        composable(AppRoutes.CONVERSION) {
                            ConversionScreen(
                                conversionState = conversionState,
                                onCancel = { viewModel.cancelConversion() },
                                onRetry = { viewModel.startConversion() },
                                onBackToReport = { navController.popBackStack() },
                            )
                        }

                        composable(AppRoutes.RESULT) {
                            val result = (conversionState as? ConversionUiState.Success)?.result
                            if (result != null) {
                                ResultScreen(
                                    result = result,
                                    onExportToUri = { src, uri, label ->
                                        viewModel.exportFileToUri(src, uri, label)
                                    },
                                    onFeedbackMessage = { viewModel.postMessage(it) },
                                    onBackHome = { navigateTopLevel(AppRoutes.HOME) },
                                )
                            }
                        }

                        composable(AppRoutes.MY_ADDONS) {
                            MyAddonsScreen(
                                addons = addonsList,
                                validationDialogData = validationDialog,
                                onDismissValidationDialog = { viewModel.dismissValidationDialog() },
                                onRevalidateAddon = { viewModel.revalidateAddon(it) },
                                onDeleteAddon = { viewModel.deleteAddon(it) },
                                onExportToUri = { src, uri, label ->
                                    viewModel.exportFileToUri(src, uri, label)
                                },
                                onFeedbackMessage = { viewModel.postMessage(it) },
                                onGoImport = { navigateTopLevel(AppRoutes.IMPORT) },
                            )
                        }

                        composable(AppRoutes.HISTORY) {
                            HistoryScreen(
                                history = historyList,
                                onDeleteItem = { viewModel.deleteHistoryEntry(it) },
                                onClearAll = { viewModel.clearHistory() },
                            )
                        }

                        composable(AppRoutes.SETTINGS) {
                            SettingsScreen(
                                settings = settings,
                                storageStats = storageStats,
                                onAiToggle = { viewModel.setAiEnabled(it) },
                                onScriptApiToggle = { viewModel.setScriptApiEnabled(it) },
                                onBedrockVersionChange = { viewModel.setTargetBedrockVersion(it) },
                                onSeparatePacksToggle = { viewModel.setExportSeparatePacks(it) },
                                onTechCommentsToggle = { viewModel.setIncludeTechnicalComments(it) },
                                onAutoCleanToggle = { viewModel.setAutoCleanImports(it) },
                                onClearTempStorage = { viewModel.clearTempStorage() },
                            )
                        }
                    }
                }
            }
        }
    }
}
