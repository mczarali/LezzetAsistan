package com.lezzetasistani.app.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.lezzetasistani.app.data.IngredientHistoryStore
import com.lezzetasistani.app.data.InMemoryIngredientHistoryStore
import com.lezzetasistani.app.data.RecipeFetchResult
import com.lezzetasistani.app.data.RecipeRepository
import com.lezzetasistani.app.data.SharedPreferencesIngredientHistoryStore
import com.lezzetasistani.app.model.AlcoholPreference
import com.lezzetasistani.app.model.Recipe
import com.lezzetasistani.app.model.RecipeCategory
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

sealed interface SearchUiState {
    data object Idle : SearchUiState
    data object Loading : SearchUiState
    data class Success(val recipes: List<Recipe>) : SearchUiState
    data object Empty : SearchUiState
    data class Error(
        val message: String,
        val isNetworkError: Boolean = false
    ) : SearchUiState
}

data class RecipeUiState(
    val selectedCategory: RecipeCategory = RecipeCategory.YEMEK,
    val alcoholPreference: AlcoholPreference = AlcoholPreference.ANY,
    val ingredientInput: String = "",
    val ingredients: List<String> = emptyList(),
    val activeSearchIngredients: List<String> = emptyList(),
    val recentIngredients: List<String> = emptyList(),
    val inputWarning: String? = null,
    val searchState: SearchUiState = SearchUiState.Idle,
    val selectedRecipe: Recipe? = null
)

class RecipeViewModel(
    private val repository: RecipeRepository = RecipeRepository(),
    private val historyStore: IngredientHistoryStore = InMemoryIngredientHistoryStore()
) : ViewModel() {

    private val turkishLocale = Locale.forLanguageTag("tr-TR")

    private val _uiState = MutableStateFlow(
        RecipeUiState(recentIngredients = historyStore.getRecentIngredients())
    )
    val uiState: StateFlow<RecipeUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    fun selectCategory(category: RecipeCategory) {
        _uiState.update { current ->
            if (current.selectedCategory == category) {
                current.copy(
                    ingredientInput = "",
                    ingredients = emptyList(),
                    inputWarning = null,
                    selectedRecipe = null
                )
            } else {
                searchJob?.cancel()
                RecipeUiState(
                    selectedCategory = category,
                    recentIngredients = current.recentIngredients
                )
            }
        }
    }

    fun selectAlcoholPreference(preference: AlcoholPreference) {
        _uiState.update { current ->
            if (current.alcoholPreference == preference) {
                current
            } else {
                current.copy(alcoholPreference = preference)
            }
        }
    }

    fun onIngredientInputChange(newValue: String) {
        _uiState.update { current ->
            current.copy(
                ingredientInput = newValue,
                inputWarning = null
            )
        }
    }

    fun addIngredient() {
        val rawInput = _uiState.value.ingredientInput
        val tokens = parseIngredientTokens(rawInput)
        if (tokens.isEmpty()) {
            return
        }

        val currentIngredients = _uiState.value.ingredients
        val existingNormalized = currentIngredients.map { it.lowercase(turkishLocale) }.toHashSet()
        val added = mutableListOf<String>()
        var firstDuplicate: String? = null

        for (token in tokens) {
            val normalized = token.lowercase(turkishLocale)
            if (existingNormalized.add(normalized)) {
                added.add(token)
            } else if (firstDuplicate == null) {
                firstDuplicate = token
            }
        }

        if (added.isEmpty() && firstDuplicate != null) {
            _uiState.update { current ->
                current.copy(
                    ingredientInput = "",
                    inputWarning = "\"$firstDuplicate\" zaten listede olduğu için tekrar eklenmedi."
                )
            }
            return
        }

        _uiState.update { current ->
            current.copy(
                ingredients = current.ingredients + added,
                ingredientInput = "",
                inputWarning = if (firstDuplicate != null) {
                    "\"$firstDuplicate\" zaten listede olduğu için tekrar eklenmedi."
                } else {
                    null
                }
            )
        }
    }

    fun removeIngredient(ingredient: String) {
        val normalizedTarget = ingredient.lowercase(turkishLocale)
        _uiState.update { current ->
            current.copy(
                ingredients = current.ingredients.filterNot {
                    it.lowercase(turkishLocale) == normalizedTarget
                },
                inputWarning = null
            )
        }
    }

    fun toggleRecentIngredient(ingredient: String) {
        val cleaned = ingredient.trim()
        if (cleaned.isEmpty()) return
        val normalizedTarget = cleaned.lowercase(turkishLocale)

        _uiState.update { current ->
            val existsInActive = current.ingredients.any {
                it.lowercase(turkishLocale) == normalizedTarget
            }
            val updatedIngredients = if (existsInActive) {
                current.ingredients.filterNot { it.lowercase(turkishLocale) == normalizedTarget }
            } else {
                current.ingredients + cleaned
            }
            current.copy(
                ingredients = updatedIngredients,
                inputWarning = null
            )
        }
    }

    fun removeRecentIngredient(ingredient: String) {
        val updatedHistory = historyStore.removeIngredient(ingredient)
        _uiState.update { current ->
            current.copy(recentIngredients = updatedHistory)
        }
    }

    fun clearIngredientHistory() {
        val updatedHistory = historyStore.clearHistory()
        _uiState.update { current ->
            current.copy(recentIngredients = updatedHistory)
        }
    }

    fun restoreLastSearchIngredients() {
        _uiState.update { current ->
            if (current.activeSearchIngredients.isEmpty()) {
                current
            } else {
                current.copy(
                    ingredients = current.activeSearchIngredients,
                    inputWarning = null
                )
            }
        }
    }

    fun searchRecipes(): Boolean {
        val currentState = _uiState.value
        val pendingTokens = parseIngredientTokens(currentState.ingredientInput)
        val combinedIngredients = mergeUniqueIngredients(currentState.ingredients, pendingTokens)
        if (combinedIngredients.isEmpty()) return false

        val updatedRecent = historyStore.saveIngredients(combinedIngredients)

        _uiState.update { current ->
            current.copy(
                ingredientInput = "",
                ingredients = emptyList(),
                activeSearchIngredients = combinedIngredients,
                recentIngredients = updatedRecent,
                inputWarning = null,
                searchState = SearchUiState.Loading,
                selectedRecipe = null
            )
        }

        launchSearch(
            category = currentState.selectedCategory,
            ingredients = combinedIngredients,
            alcoholPreference = currentState.alcoholPreference
        )
        return true
    }

    fun retrySearch() {
        val currentState = _uiState.value
        val targetIngredients = currentState.activeSearchIngredients.ifEmpty { currentState.ingredients }
        if (targetIngredients.isEmpty()) return

        _uiState.update {
            it.copy(
                searchState = SearchUiState.Loading,
                selectedRecipe = null
            )
        }

        launchSearch(
            category = currentState.selectedCategory,
            ingredients = targetIngredients,
            alcoholPreference = currentState.alcoholPreference
        )
    }

    private fun launchSearch(
        category: RecipeCategory,
        ingredients: List<String>,
        alcoholPreference: AlcoholPreference
    ) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            when (
                val result = repository.searchRecipes(
                    category = category,
                    ingredients = ingredients,
                    alcoholPreference = alcoholPreference
                )
            ) {
                is RecipeFetchResult.Success -> {
                    _uiState.update {
                        it.copy(searchState = SearchUiState.Success(result.recipes))
                    }
                }

                RecipeFetchResult.Empty -> {
                    _uiState.update {
                        it.copy(searchState = SearchUiState.Empty)
                    }
                }

                is RecipeFetchResult.Error -> {
                    _uiState.update {
                        it.copy(
                            searchState = SearchUiState.Error(
                                message = result.message,
                                isNetworkError = result.isNetworkError
                            )
                        )
                    }
                }
            }
        }
    }

    fun selectRecipe(recipe: Recipe) {
        _uiState.update { current ->
            current.copy(selectedRecipe = recipe)
        }
    }

    private fun parseIngredientTokens(rawInput: String): List<String> {
        return rawInput
            .split(',', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun mergeUniqueIngredients(
        existing: List<String>,
        additions: List<String>
    ): List<String> {
        val result = existing.toMutableList()
        val seen = existing.map { it.lowercase(turkishLocale) }.toHashSet()
        for (item in additions) {
            if (seen.add(item.lowercase(turkishLocale))) {
                result.add(item)
            }
        }
        return result
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return RecipeViewModel(
                        repository = RecipeRepository(),
                        historyStore = SharedPreferencesIngredientHistoryStore(appContext)
                    ) as T
                }
            }
        }
    }
}