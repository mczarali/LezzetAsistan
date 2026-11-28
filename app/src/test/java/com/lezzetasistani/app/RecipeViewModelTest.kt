package com.lezzetasistani.app

import com.lezzetasistani.app.data.GeminiApiService
import com.lezzetasistani.app.data.InMemoryIngredientHistoryStore
import com.lezzetasistani.app.data.RecipeRepository
import com.lezzetasistani.app.model.RecipeCategory
import com.lezzetasistani.app.viewmodel.RecipeViewModel
import com.lezzetasistani.app.viewmodel.SearchUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var mockWebServer: MockWebServer
    private lateinit var historyStore: InMemoryIngredientHistoryStore
    private lateinit var viewModel: RecipeViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockWebServer = MockWebServer()
        mockWebServer.start()

        historyStore = InMemoryIngredientHistoryStore()
        val apiService = GeminiApiService(
            baseUrl = mockWebServer.url("/").toString(),
            apiKeyProvider = { "test-key" },
            retryDelayMs = 0L,
            ioDispatcher = testDispatcher
        )
        viewModel = RecipeViewModel(
            repository = RecipeRepository(apiService),
            historyStore = historyStore
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        mockWebServer.shutdown()
    }

    @Test
    fun `default category is YEMEK`() {
        val state = viewModel.uiState.value
        assertEquals(RecipeCategory.YEMEK, state.selectedCategory)
        assertTrue(state.ingredients.isEmpty())
        assertTrue(state.recentIngredients.isEmpty())
        assertEquals(SearchUiState.Idle, state.searchState)
    }

    @Test
    fun `selecting new category resets active ingredients but keeps history`() {
        viewModel.onIngredientInputChange("Patlıcan")
        viewModel.addIngredient()
        assertEquals(1, viewModel.uiState.value.ingredients.size)

        viewModel.selectCategory(RecipeCategory.MEZE)
        val state = viewModel.uiState.value
        assertEquals(RecipeCategory.MEZE, state.selectedCategory)
        assertTrue(state.ingredients.isEmpty())
    }

    @Test
    fun `adding comma separated ingredients adds all unique items`() {
        viewModel.onIngredientInputChange("Havuç, Yoğurt, havuç")
        viewModel.addIngredient()

        val state = viewModel.uiState.value
        assertEquals(listOf("Havuç", "Yoğurt"), state.ingredients)
        assertEquals("", state.ingredientInput)
        assertTrue(state.inputWarning != null)
    }

    @Test
    fun `adding duplicate ingredient sets warning`() {
        viewModel.onIngredientInputChange("Tavuk")
        viewModel.addIngredient()

        viewModel.onIngredientInputChange("tavuk")
        viewModel.addIngredient()

        val state = viewModel.uiState.value
        assertEquals(listOf("Tavuk"), state.ingredients)
        assertEquals("\"tavuk\" zaten listede olduğu için tekrar eklenmedi.", state.inputWarning)
    }

    @Test
    fun `search clears active ingredients for next search and saves to history`() = runTest {
        enqueueSuccessResponse("Tavuk Sote")
        enqueueSuccessResponse("Patlıcan Musakka")

        // 1. Arama: Tavuk, Yoğurt
        viewModel.onIngredientInputChange("Tavuk")
        viewModel.addIngredient()
        viewModel.onIngredientInputChange("Yoğurt")
        assertTrue(viewModel.searchRecipes())
        advanceUntilIdle()

        // Aktif taslak liste 2. arama için sıfırlanmış olmalı; sonuçlar ve geçmiş korunmalı
        val afterFirst = viewModel.uiState.value
        assertTrue(afterFirst.ingredients.isEmpty())
        assertEquals(listOf("Tavuk", "Yoğurt"), afterFirst.activeSearchIngredients)
        assertEquals(listOf("Tavuk", "Yoğurt"), afterFirst.recentIngredients)
        assertTrue(afterFirst.searchState is SearchUiState.Success)

        // 2. Arama: Sadece Patlıcan — Tavuk ve Yoğurt karışmamalı
        viewModel.onIngredientInputChange("Patlıcan")
        viewModel.addIngredient()
        assertTrue(viewModel.searchRecipes())
        advanceUntilIdle()

        val afterSecond = viewModel.uiState.value
        assertEquals(listOf("Patlıcan"), afterSecond.activeSearchIngredients)
        assertEquals(listOf("Patlıcan", "Tavuk", "Yoğurt"), afterSecond.recentIngredients)
        assertTrue(afterSecond.ingredients.isEmpty())
    }

    @Test
    fun `toggling recent ingredient adds and removes from active list`() = runTest {
        enqueueSuccessResponse("Menemen")

        viewModel.onIngredientInputChange("Domates, Biber")
        viewModel.addIngredient()
        viewModel.searchRecipes()
        advanceUntilIdle()

        // Geçmişten "Domates" seç -> aktif listeye eklensin
        viewModel.toggleRecentIngredient("Domates")
        assertEquals(listOf("Domates"), viewModel.uiState.value.ingredients)

        // Tekrar dokun -> aktif listeden çıksın ama geçmişte kalsın
        viewModel.toggleRecentIngredient("Domates")
        assertTrue(viewModel.uiState.value.ingredients.isEmpty())
        assertEquals(listOf("Domates", "Biber"), viewModel.uiState.value.recentIngredients)

        // Geçmişi temizle
        viewModel.clearIngredientHistory()
        assertTrue(viewModel.uiState.value.recentIngredients.isEmpty())
        assertFalse(viewModel.searchRecipes())
    }

    @Test
    fun `removing ingredient updates active list`() {
        viewModel.onIngredientInputChange("Yoğurt")
        viewModel.addIngredient()
        assertNull(viewModel.uiState.value.inputWarning)

        viewModel.removeIngredient("Yoğurt")
        assertTrue(viewModel.uiState.value.ingredients.isEmpty())
    }

    private fun enqueueSuccessResponse(recipeName: String) {
        mockWebServer.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "candidates": [
                    {
                      "finishReason": "STOP",
                      "content": {
                        "parts": [
                          {
                            "text": "{\"tarifler\":[{\"ad\":\"$recipeName\",\"aciklama\":\"Harika bir tarif.\",\"mutfak\":\"Türk\",\"sureDakika\":20,\"kisiSayisi\":2,\"malzemeler\":[\"1 birim\"],\"adimlar\":[\"Hazırlayın.\"]}]}"
                          }
                        ]
                      }
                    }
                  ]
                }
                """.trimIndent()
            )
        )
    }
}
