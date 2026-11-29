package com.lezzetasistani.app.data

import com.lezzetasistani.app.BuildConfig
import com.lezzetasistani.app.model.AlcoholPreference
import com.lezzetasistani.app.model.Recipe
import com.lezzetasistani.app.model.RecipeCategory
import com.lezzetasistani.app.model.RecipeResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class OpenRouterApiService(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val apiKeyProvider: () -> String = { KeyObfuscator.getSecureApiKey(BuildConfig.OPENROUTER_API_KEY) },
    private val retryDelayMs: Long = 300L,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    companion object {
        const val DEFAULT_BASE_URL = "https://openrouter.ai/api/v1"
        private val MODEL_FALLBACK_CHAIN = listOf(
            "openai/gpt-oss-20b:free",
            "mistralai/mistral-nemo:free",
            "qwen/qwen3.7-flash"
        )
        private const val MAX_RECIPES = 20
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun fetchRecipes(
        category: RecipeCategory,
        ingredients: List<String>,
        alcoholPreference: AlcoholPreference = AlcoholPreference.ANY
    ): List<Recipe> = withContext(ioDispatcher) {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isBlank()) {
            throw MissingApiKeyException()
        }

        var lastError: Exception? = null
        val normalizedBaseUrl = baseUrl.trimEnd('/')

        for ((index, modelId) in MODEL_FALLBACK_CHAIN.withIndex()) {
            val url = "$normalizedBaseUrl/chat/completions"
            val systemPrompt = buildSystemInstruction(category, alcoholPreference)
            val userPrompt = buildUserPrompt(category, ingredients, alcoholPreference)

            val payload = json.encodeToString(
                OpenRouterRequest.serializer(),
                OpenRouterRequest(
                    model = modelId,
                    messages = listOf(
                        OpenRouterMessage(role = "system", content = systemPrompt),
                        OpenRouterMessage(role = "user", content = userPrompt)
                    )
                )
            )

            val request = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .addHeader("HTTP-Referer", "https://lezzetasistani.app")
                .addHeader("X-Title", "Lezzet Asistani")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            try {
                return@withContext executeAndParse(request, modelId, category, alcoholPreference)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (index < MODEL_FALLBACK_CHAIN.lastIndex && retryDelayMs > 0L) {
                    delay(retryDelayMs)
                }
            }
        }

        throw lastError ?: GeminiHttpException(503, "Tüm OpenRouter yedek modellerinde yoğunluk var veya yanıt alınamadı.")
    }

    private fun executeAndParse(
        request: Request,
        modelId: String,
        category: RecipeCategory,
        alcoholPreference: AlcoholPreference
    ): List<Recipe> {
        client.newCall(request).execute().use { response ->
            val responseBody = response.body?.string() ?: ""

            if (!response.isSuccessful) {
                throw GeminiHttpException(
                    statusCode = response.code,
                    message = "[$modelId] OpenRouter HTTP ${response.code}"
                )
            }

            if (responseBody.isBlank()) {
                throw GeminiParseException("[$modelId] OpenRouter boş yanıt döndü.")
            }

            val apiResponse = try {
                json.decodeFromString<OpenRouterResponse>(responseBody)
            } catch (e: Exception) {
                throw GeminiParseException("[$modelId] OpenRouter yanıtı çözümlenemedi: ${e.message}")
            }

            val content = apiResponse.choices.firstOrNull()?.message?.content
            if (content.isNullOrBlank()) {
                return emptyList()
            }

            val cleanJsonText = stripMarkdownCodeFences(content)
            val parsed = try {
                json.decodeFromString<RecipeResponse>(cleanJsonText)
            } catch (e: Exception) {
                throw GeminiParseException("[$modelId] Tarif JSON verisi ayrıştırılamadı: ${e.message}")
            }

            return parsed.tarifler
                .filter { it.ad.isNotBlank() && it.malzemeler.isNotEmpty() && it.adimlar.isNotEmpty() }
                .filter { recipe ->
                    if (category != RecipeCategory.KOKTEYL) {
                        true
                    } else {
                        when (alcoholPreference) {
                            AlcoholPreference.ALCOHOLIC -> recipe.alkollu == true
                            AlcoholPreference.NON_ALCOHOLIC -> recipe.alkollu == false
                            AlcoholPreference.ANY -> true
                        }
                    }
                }
                .take(MAX_RECIPES)
        }
    }

    private fun buildSystemInstruction(
        category: RecipeCategory,
        alcoholPreference: AlcoholPreference
    ): String {
        val categoryRule = when (category) {
            RecipeCategory.YEMEK ->
                "Yalnızca Türk mutfağından ve dünya mutfağından bilinen, lezzeti kanıtlanmış YEMEK tarifleri öner (ana yemek, çorba, makarna, pilav, börek, salata vb.). Meze, tatlı veya kokteyl önerme."

            RecipeCategory.MEZE ->
                "Yalnızca Türk mutfağından, Akdeniz, Ege, Orta Doğu ve dünya mutfağından bilinen, lezzeti kanıtlanmış MEZE tarifleri öner. Ana yemek, tatlı veya kokteyl önerme."

            RecipeCategory.TATLI ->
                "Yalnızca bilinen, denenmiş ve lezzeti kanıtlanmış TATLI tarifleri öner (şerbetli, sütlü, çikolatalı, meyveli veya fırın tatlıları). Yemek, meze veya kokteyl önerme."

            RecipeCategory.KOKTEYL -> {
                val alcoholRule = when (alcoholPreference) {
                    AlcoholPreference.ALCOHOLIC -> "Kullanıcı ALKOLLÜ kokteyl istedi. Önerdiğin tüm kokteyller mutlaka alkollü olmalıdır (alkollu: true)."
                    AlcoholPreference.NON_ALCOHOLIC -> "Kullanıcı ALKOLSÜZ kokteyl (mocktail) istedi. Önerdiğin tüm kokteyller mutlaka alkolsüz olmalıdır (alkollu: false)."
                    AlcoholPreference.ANY -> "Kullanıcının alkol tercihi fark etmez. Hem alkollü hem alkolsüz kokteyller önerebilirsin."
                }
                "Yalnızca uluslararası ve yerel barmenlik literatüründe bilinen, dengeli ve beğenilen KOKTEYL tarifleri öner. $alcoholRule Her kokteyl için bardak türünü, süslemeyi ve alkollü olup olmadığını doğru belirt."
            }
        }

        return """
            Sen deneyimli bir şef, gastronomi uzmanı ve miksologsun.
            Görevin, kullanıcının verdiği malzemelerle yapılabilecek en iyi tarifleri Türkçe ve SADECE geçerli bir JSON formatında sunmaktır. Asla ek açıklama veya Markdown dışı metin yazma.

            KESİN KURALLAR:
            1. $categoryRule
            2. Kullanıcının girdiği malzemeleri öncelikle ana malzeme olarak kullanan tarifleri listele.
            3. Yağ, tuz, karabiber, temel baharatlar, su ve buz temel kiler/bar malzemesi sayılır; bunlar kullanıcının listesinde yok diye tarifleri eleme.
            4. Yalnızca gerçek, bilinen, lezzeti kanıtlanmış tarifler ver. Asla uydurma kombinasyonlar üretme.
            5. "aramaTerimi" alanı için Pixabay görsel araması üzere İngilizce anahtar kelime yaz (Örn: "chocolate cake").
        """.trimIndent()
    }

    private fun buildUserPrompt(
        category: RecipeCategory,
        ingredients: List<String>,
        alcoholPreference: AlcoholPreference
    ): String {
        val formattedIngredients = ingredients.joinToString(separator = ", ")
        val alcoholText = if (category == RecipeCategory.KOKTEYL) " (Tercih: ${alcoholPreference.label})" else ""
        return """
            Bölüm: ${category.title}$alcoholText
            Elimdeki malzemeler: $formattedIngredients

            Yukarıdaki malzemeleri kullanan en başarılı tarifleri JSON formatında listele.
        """.trimIndent()
    }

    private fun stripMarkdownCodeFences(raw: String): String {
        val fence = "`".repeat(3)
        val trimmed = raw.trim()
        if (!trimmed.startsWith(fence)) return trimmed
        return trimmed
            .removePrefix("${fence}json")
            .removePrefix("${fence}JSON")
            .removePrefix(fence)
            .removeSuffix(fence)
            .trim()
    }
}

@Serializable
private data class OpenRouterRequest(
    @SerialName("model") val model: String,
    @SerialName("messages") val messages: List<OpenRouterMessage>
)

@Serializable
private data class OpenRouterMessage(
    @SerialName("role") val role: String,
    @SerialName("content") val content: String
)

@Serializable
private data class OpenRouterResponse(
    @SerialName("choices") val choices: List<OpenRouterChoice> = emptyList()
)

@Serializable
private data class OpenRouterChoice(
    @SerialName("message") val message: OpenRouterMessageContent? = null
)

@Serializable
private data class OpenRouterMessageContent(
    @SerialName("content") val content: String? = null
)
