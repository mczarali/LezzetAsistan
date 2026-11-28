package com.lezzetasistani.app

import com.lezzetasistani.app.data.GeminiApiService
import com.lezzetasistani.app.data.GeminiHttpException
import com.lezzetasistani.app.data.GeminiParseException
import com.lezzetasistani.app.data.MissingApiKeyException
import com.lezzetasistani.app.model.AlcoholPreference
import com.lezzetasistani.app.model.RecipeCategory
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlinx.coroutines.Dispatchers

class GeminiApiServiceTest {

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

    @Test(expected = MissingApiKeyException::class)
    fun `throws MissingApiKeyException when api key is blank`() = runBlocking {
        val service = GeminiApiService(
            baseUrl = mockWebServer.url("/").toString(),
            apiKeyProvider = { "" },
            retryDelayMs = 0L
        )
        service.fetchRecipes(RecipeCategory.YEMEK, listOf("tavuk"))
        Unit
    }

    @Test
    fun `parses valid recipe json and strips thought parts`() = runBlocking {
        val responseBody = """
            {
              "candidates": [
                {
                  "finishReason": "STOP",
                  "content": {
                    "parts": [
                      { "thought": true, "text": "Düşünme metni" },
                      {
                        "text": "{\"tarifler\":[{\"ad\":\"Tavuk Sote\",\"aciklama\":\"Lezzetli bir tavuk yemeği.\",\"mutfak\":\"Türk\",\"sureDakika\":25,\"kisiSayisi\":2,\"malzemeler\":[\"300 g tavuk\"],\"adimlar\":[\"Tavukları soteleyin.\"]}]}"
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        mockWebServer.enqueue(MockResponse().setResponseCode(200).setBody(responseBody))

        val service = GeminiApiService(
            baseUrl = mockWebServer.url("/").toString(),
            apiKeyProvider = { "test-api-key" },
            retryDelayMs = 0L
        )

        val recipes = service.fetchRecipes(RecipeCategory.YEMEK, listOf("tavuk"))
        assertEquals(1, recipes.size)
        assertEquals("Tavuk Sote", recipes.first().ad)
    }

    @Test
    fun `filters cocktail recipes strictly by alcoholPreference`() = runBlocking {
        val responseBody = """
            {
              "candidates": [
                {
                  "finishReason": "STOP",
                  "content": {
                    "parts": [
                      {
                        "text": "{\"tarifler\":[{\"ad\":\"Klasik Mojito\",\"aciklama\":\"Alkollü ferah kokteyl.\",\"mutfak\":\"Küba\",\"sureDakika\":5,\"kisiSayisi\":1,\"malzemeler\":[\"45 ml rom\"],\"adimlar\":[\"Karıştırın.\"],\"bardak\":\"Highball\",\"susleme\":\"Nane\",\"alkollu\":true},{\"ad\":\"Virgin Mojito\",\"aciklama\":\"Alkolsüz ferah kokteyl.\",\"mutfak\":\"Klasik\",\"sureDakika\":5,\"kisiSayisi\":1,\"malzemeler\":[\"100 ml soda\"],\"adimlar\":[\"Karıştırın.\"],\"bardak\":\"Highball\",\"susleme\":\"Limon\",\"alkollu\":false}]}"
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        mockWebServer.enqueue(MockResponse().setResponseCode(200).setBody(responseBody))

        val service = GeminiApiService(
            baseUrl = mockWebServer.url("/").toString(),
            apiKeyProvider = { "test-api-key" },
            retryDelayMs = 0L
        )

        val nonAlcoholic = service.fetchRecipes(
            category = RecipeCategory.KOKTEYL,
            ingredients = listOf("limon", "nane"),
            alcoholPreference = AlcoholPreference.NON_ALCOHOLIC
        )

        assertEquals(1, nonAlcoholic.size)
        assertEquals("Virgin Mojito", nonAlcoholic.first().ad)
        assertTrue(nonAlcoholic.all { it.alkollu == false })
    }

    @Test
    fun `falls back to next model when first model returns 503`() = runBlocking {
        mockWebServer.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"message":"Overloaded"}}"""))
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
                            "text": "{\"tarifler\":[{\"ad\":\"Sütlaç\",\"aciklama\":\"Klasik fırın sütlaç.\",\"mutfak\":\"Türk\",\"sureDakika\":40,\"kisiSayisi\":4,\"malzemeler\":[\"1 litre süt\"],\"adimlar\":[\"Pişirin.\"]}]}"
                          }
                        ]
                      }
                    }
                  ]
                }
                """.trimIndent()
            )
        )

        val service = GeminiApiService(
            baseUrl = mockWebServer.url("/").toString(),
            apiKeyProvider = { "test-api-key" },
            retryDelayMs = 0L,
            ioDispatcher = Dispatchers.Unconfined
        )

        val recipes = service.fetchRecipes(RecipeCategory.TATLI, listOf("süt", "pirinç"))
        assertEquals(1, recipes.size)
        assertEquals("Sütlaç", recipes.first().ad)
        assertEquals(2, mockWebServer.requestCount)
    }

    @Test(expected = GeminiHttpException::class)
    fun `does not retry other models on 401 unauthorized`() = runBlocking {
        mockWebServer.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Unauthorized"}}"""))

        val service = GeminiApiService(
            baseUrl = mockWebServer.url("/").toString(),
            apiKeyProvider = { "bad-key" },
            retryDelayMs = 0L,
            ioDispatcher = Dispatchers.Unconfined
        )

        try {
            service.fetchRecipes(RecipeCategory.MEZE, listOf("yoğurt"))
        } finally {
            assertEquals(1, mockWebServer.requestCount)
        }
        Unit
    }

    @Test(expected = GeminiParseException::class)
    fun `throws GeminiParseException when all fallback models hit MAX_TOKENS with empty text`() = runBlocking {
        repeat(4) {
            mockWebServer.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"candidates":[{"finishReason":"MAX_TOKENS","content":{"parts":[]}}]}"""
                )
            )
        }

        val service = GeminiApiService(
            baseUrl = mockWebServer.url("/").toString(),
            apiKeyProvider = { "test-api-key" },
            retryDelayMs = 0L,
            ioDispatcher = Dispatchers.Unconfined
        )

        service.fetchRecipes(RecipeCategory.YEMEK, listOf("domates"))
        Unit
    }
}
