package com.ketabkhan.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ketabkhan.app.data.model.TtsModelRepository
import com.ketabkhan.app.data.pdf.BookRepository
import com.ketabkhan.app.data.reading.ReadingSettingsRepository
import com.ketabkhan.app.data.tts.`native`.TtsEngineProvider
import com.ketabkhan.app.domain.tts.UnavailableTtsEngine
import com.ketabkhan.app.ui.diagnostics.DiagnosticsScreen
import com.ketabkhan.app.ui.diagnostics.DiagnosticsViewModel
import com.ketabkhan.app.ui.models.ModelsScreen
import com.ketabkhan.app.ui.models.ModelsViewModel
import com.ketabkhan.app.ui.screens.BookScreen
import com.ketabkhan.app.ui.screens.BookViewModel
import com.ketabkhan.app.ui.screens.LibraryScreen
import com.ketabkhan.app.ui.screens.LibraryViewModel
import com.ketabkhan.app.ui.theme.KetabkhanTheme

private const val ROUTE_LIBRARY = "library"
private const val ROUTE_BOOK = "book/{bookId}"
private const val ROUTE_MODELS = "models"
private const val ROUTE_DIAGNOSTICS = "diagnostics"

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      KetabkhanTheme {
        KetabkhanApp()
      }
    }
  }

  override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    TtsEngineProvider.onTrimMemory(level)
  }
}

@Composable
fun KetabkhanApp() {
  val context = LocalContext.current.applicationContext
  val repository = remember(context) { BookRepository(context) }
  val readingSettingsRepository = remember(context) { ReadingSettingsRepository(context) }
  val modelRepository = remember(context) { TtsModelRepository(context) }
  val ttsEngine = remember(modelRepository) { TtsEngineProvider.getOrCreate(context, modelRepository) }
  val navController = rememberNavController()

  LaunchedEffect(modelRepository) {
    modelRepository.loadModels()
  }

  NavHost(
    navController = navController,
    startDestination = ROUTE_LIBRARY,
  ) {
    composable(ROUTE_LIBRARY) {
      val libraryViewModel: LibraryViewModel = viewModel(
        factory = LibraryViewModel.Factory(
          repository = repository,
          modelRepository = modelRepository,
        ),
      )
      LibraryScreen(
        viewModel = libraryViewModel,
        onOpenBook = { bookId ->
          navController.navigate("book/$bookId") {
            launchSingleTop = true
          }
        },
        onOpenModels = {
          navController.navigate(ROUTE_MODELS) {
            launchSingleTop = true
          }
        },
        onOpenDiagnostics = {
          navController.navigate(ROUTE_DIAGNOSTICS) {
            launchSingleTop = true
          }
        },
      )
    }

    composable(ROUTE_MODELS) {
      val modelsViewModel: ModelsViewModel = viewModel(
        factory = ModelsViewModel.Factory(modelRepository),
      )
      ModelsScreen(
        viewModel = modelsViewModel,
        onNavigateBack = { navController.popBackStack() },
      )
    }

    composable(ROUTE_DIAGNOSTICS) {
      val diagnosticsViewModel: DiagnosticsViewModel = viewModel(
        factory = DiagnosticsViewModel.Factory(
          appContext = context,
          modelRepository = modelRepository,
        ),
      )
      DiagnosticsScreen(
        viewModel = diagnosticsViewModel,
        onNavigateBack = { navController.popBackStack() },
      )
    }

    composable(
      route = ROUTE_BOOK,
      arguments = listOf(
        navArgument("bookId") { type = NavType.StringType },
      ),
    ) { backStackEntry ->
      val bookId = backStackEntry.arguments?.getString("bookId").orEmpty()
      val bookViewModel: BookViewModel = viewModel(
        key = "book_$bookId",
        factory = BookViewModel.Factory(
          bookId = bookId,
          repository = repository,
          ttsEngine = ttsEngine,
          readingSettingsRepository = readingSettingsRepository,
        ),
      )
      BookScreen(
        viewModel = bookViewModel,
        onNavigateBack = { navController.popBackStack() },
        onOpenModels = {
          navController.navigate(ROUTE_MODELS) {
            launchSingleTop = true
          }
        },
      )
    }
  }
}
