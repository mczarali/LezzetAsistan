package com.lezzetasistani.app.data

import com.lezzetasistani.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class PixabayApiService {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun searchImage(query: String): String? = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext null
        val apiKey = BuildConfig.PIXABAY_API_KEY.trim()
        if (apiKey.isBlank() || apiKey.startsWith("BURAYA_")) return@withContext null

        try {
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val url = "https://pixabay.com/api/?key=$apiKey&q=$encodedQuery&image_type=photo&category=food&per_page=3"

            val request = Request.Builder().url(url).build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null

                val body = response.body?.string() ?: return@withContext null
                val result = json.decodeFromString<PixabayResponse>(body)

                // Return the webformatURL of the best hit, or null if none
                return@withContext result.hits.firstOrNull()?.webformatURL
            }
        } catch (_: Exception) {
            // Sessiz hata yutma (Silent fail)
            return@withContext null
        }
    }
}

@Serializable
private data class PixabayResponse(
    @SerialName("hits") val hits: List<PixabayHit> = emptyList()
)

@Serializable
private data class PixabayHit(
    @SerialName("webformatURL") val webformatURL: String? = null,
    @SerialName("largeImageURL") val largeImageURL: String? = null
)
