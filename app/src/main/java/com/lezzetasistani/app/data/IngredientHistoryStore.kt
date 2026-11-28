package com.lezzetasistani.app.data

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

interface IngredientHistoryStore {
    fun getRecentIngredients(): List<String>
    fun saveIngredients(ingredients: List<String>): List<String>
    fun removeIngredient(ingredient: String): List<String>
    fun clearHistory(): List<String>
}

class InMemoryIngredientHistoryStore(
    initialItems: List<String> = emptyList(),
    private val maxItems: Int = DEFAULT_MAX_ITEMS
) : IngredientHistoryStore {

    private val turkishLocale = Locale.forLanguageTag("tr-TR")
    private val items = initialItems.toMutableList()

    override fun getRecentIngredients(): List<String> = items.toList()

    override fun saveIngredients(ingredients: List<String>): List<String> {
        val merged = mergeRecentIngredients(
            existing = items,
            newItems = ingredients,
            locale = turkishLocale,
            maxItems = maxItems
        )
        items.clear()
        items.addAll(merged)
        return items.toList()
    }

    override fun removeIngredient(ingredient: String): List<String> {
        val normalizedTarget = ingredient.trim().lowercase(turkishLocale)
        items.removeAll { it.trim().lowercase(turkishLocale) == normalizedTarget }
        return items.toList()
    }

    override fun clearHistory(): List<String> {
        items.clear()
        return emptyList()
    }

    companion object {
        const val DEFAULT_MAX_ITEMS = 30
    }
}

class SharedPreferencesIngredientHistoryStore(
    context: Context,
    private val maxItems: Int = InMemoryIngredientHistoryStore.DEFAULT_MAX_ITEMS
) : IngredientHistoryStore {

    private val turkishLocale = Locale.forLanguageTag("tr-TR")
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    override fun getRecentIngredients(): List<String> {
        val raw = prefs.getString(KEY_RECENT_INGREDIENTS, null) ?: return emptyList()
        return try {
            json.decodeFromString<List<String>>(raw)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    override fun saveIngredients(ingredients: List<String>): List<String> {
        val merged = mergeRecentIngredients(
            existing = getRecentIngredients(),
            newItems = ingredients,
            locale = turkishLocale,
            maxItems = maxItems
        )
        persist(merged)
        return merged
    }

    override fun removeIngredient(ingredient: String): List<String> {
        val normalizedTarget = ingredient.trim().lowercase(turkishLocale)
        val updated = getRecentIngredients().filterNot {
            it.lowercase(turkishLocale) == normalizedTarget
        }
        persist(updated)
        return updated
    }

    override fun clearHistory(): List<String> {
        prefs.edit().remove(KEY_RECENT_INGREDIENTS).apply()
        return emptyList()
    }

    private fun persist(list: List<String>) {
        prefs.edit().putString(KEY_RECENT_INGREDIENTS, json.encodeToString(list)).apply()
    }

    companion object {
        private const val PREFS_NAME = "lezzet_asistani_prefs"
        private const val KEY_RECENT_INGREDIENTS = "recent_ingredients_v1"
    }
}

internal fun mergeRecentIngredients(
    existing: List<String>,
    newItems: List<String>,
    locale: Locale,
    maxItems: Int
): List<String> {
    val result = mutableListOf<String>()
    val seenNormalized = HashSet<String>()

    val combined = newItems + existing
    for (item in combined) {
        val cleaned = item.trim()
        if (cleaned.isEmpty()) continue
        val key = cleaned.lowercase(locale)
        if (seenNormalized.add(key)) {
            result.add(cleaned)
            if (result.size >= maxItems) break
        }
    }
    return result
}
