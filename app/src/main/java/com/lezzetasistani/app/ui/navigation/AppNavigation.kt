package com.lezzetasistani.app.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.lezzetasistani.app.ui.components.UpdateDialog
import com.lezzetasistani.app.ui.screens.HomeScreen
import com.lezzetasistani.app.ui.screens.IngredientsScreen
import com.lezzetasistani.app.ui.screens.RecipeDetailScreen
import com.lezzetasistani.app.ui.screens.ResultsScreen
import com.lezzetasistani.app.update.UpdateState
import com.lezzetasistani.app.viewmodel.RecipeViewModel
import com.lezzetasistani.app.viewmodel.UpdateViewModel
import kotlinx.coroutines.launch

private object Routes {
    const val HOME = "home"
    const val INGREDIENTS = "ingredients"
    const val RESULTS = "results"
    const val DETAIL = "detail"
}

@Composable
fun AppNavigation() {
    val context = LocalContext.current.applicationContext
    val recipeViewModel: RecipeViewModel = viewModel(
        factory = RecipeViewModel.factory(context)
    )
    val updateViewModel: UpdateViewModel = viewModel()

    val navController = rememberNavController()
    val uiState by recipeViewModel.uiState.collectAsStateWithLifecycle()
    val updateState by updateViewModel.updateState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(Unit) {
        updateViewModel.checkForUpdatesIfNeeded()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                updateViewModel.onAppResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = Routes.HOME
        ) {
            composable(Routes.HOME) {
                HomeScreen(
                    onCategorySelected = { category ->
                        recipeViewModel.selectCategory(category)
                        navController.navigate(Routes.INGREDIENTS) {
                            launchSingleTop = true
                        }
                    }
                )
            }

            composable(Routes.INGREDIENTS) {
                IngredientsScreen(
                    uiState = uiState,
                    onBackClick = { navController.popBackStack() },
                    onInputChanged = recipeViewModel::onIngredientInputChange,
                    onAddIngredient = recipeViewModel::addIngredient,
                    onRemoveIngredient = recipeViewModel::removeIngredient,
                    onAlcoholPreferenceSelected = recipeViewModel::selectAlcoholPreference,
                    onSearchClick = {
                        if (recipeViewModel.searchRecipes()) {
                            navController.navigate(Routes.RESULTS) {
                                launchSingleTop = true
                            }
                        }
                    }
                )
            }

            composable(Routes.RESULTS) {
                ResultsScreen(
                    uiState = uiState,
                    onBackClick = { navController.popBackStack() },
                    onRetryClick = recipeViewModel::retrySearch,
                    onRecipeClick = { recipe ->
                        recipeViewModel.selectRecipe(recipe)
                        navController.navigate(Routes.DETAIL) {
                            launchSingleTop = true
                        }
                    }
                )
            }

            composable(Routes.DETAIL) {
                RecipeDetailScreen(
                    category = uiState.selectedCategory,
                    recipe = uiState.selectedRecipe,
                    onBackClick = { navController.popBackStack() }
                )
            }
        }

        UpdateDialog(
            updateState = updateState,
            onUpdateClick = updateViewModel::startDownloadAndInstall,
            onInstallClick = updateViewModel::installDownloadedApk,
            onDismissClick = updateViewModel::dismissUpdate
        )
    }
}

