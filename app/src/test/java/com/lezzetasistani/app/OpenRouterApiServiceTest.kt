package com.lezzetasistani.app

import com.lezzetasistani.app.data.OpenRouterApiService
import com.lezzetasistani.app.model.RecipeCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class OpenRouterApiServiceTest {

    private lateinit var mockWebServer: MockWebServer

    @Before
    fun setUp() {
        mockWebServer = MockWebServer()
        mockWebServer.start()
    }

    @After
    fun tearDown() {
        mockWebServer.shutdown()
    }

    @Test
    fun `openrouter falls back and succeeds on final model`() = runBlocking {
        // İlk 2 model (gpt-oss-20b, mistral-nemo) 404 dönsün
        mockWebServer.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"message":"Not found"}}"""))
        mockWebServer.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"message":"Not found"}}"""))

        // 3. model (qwen/qwen3.7-flash) başarılı JSON dönsün
        val successBody = """
            {
              "choices": [
                {
                  "message": {
                    "content": "{\"tarifler\":[{\"ad\":\"Menemen\",\"aramaTerimi\":\"menemen eggs\",\"aciklama\":\"Klasik kahvaltı.\",\"mutfak\":\"Türk\",\"sureDakika\":15,\"kisiSayisi\":2,\"malzemeler\":[\"2 yumurta\",\"2 domates\"],\"adimlar\":[\"Domatesleri kavurun.\"]}]}"
                  }
                }
              ]
            }
        """.trimIndent()
        mockWebServer.enqueue(MockResponse().setResponseCode(200).setBody(successBody))

        val service = OpenRouterApiService(
            baseUrl = mockWebServer.url("/").toString(),
            apiKeyProvider = { "test-or-key" },
            retryDelayMs = 0L,
            ioDispatcher = Dispatchers.Unconfined
        )

        val recipes = service.fetchRecipes(RecipeCategory.YEMEK, listOf("domates", "yumurta"))
        assertEquals(1, recipes.size)
        assertEquals("Menemen", recipes.first().ad)
        assertEquals("menemen eggs", recipes.first().aramaTerimi)
        assertEquals(3, mockWebServer.requestCount)
    }
}
