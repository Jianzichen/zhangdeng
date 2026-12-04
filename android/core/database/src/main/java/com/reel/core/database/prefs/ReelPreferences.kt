package com.reel.core.database.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.reelDataStore by preferencesDataStore(name = "reel_prefs")

@Singleton
class ReelPreferences @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private object Keys {
        val ACTIVE_SITE_KEY = stringPreferencesKey("active_site_key")
        val TMDB_BASE_URL = stringPreferencesKey("tmdb_base_url")
        val TMDB_IMAGE_BASE_URL = stringPreferencesKey("tmdb_image_base_url")
        val TMDB_API_KEY = stringPreferencesKey("tmdb_api_key")
        val DOUBAN_HOT_ENABLED = booleanPreferencesKey("douban_hot_enabled")
        val SPIDER_WARNING_ACCEPTED = booleanPreferencesKey("spider_warning_accepted")
        val SEARCH_HISTORY = stringPreferencesKey("search_history_v1")
        val HOME_SECTION_PREFS = stringPreferencesKey("home_section_prefs_v1")
    }

    val activeSiteKey: Flow<String?> = context.reelDataStore.data.map { it[Keys.ACTIVE_SITE_KEY] }

    val tmdbBaseUrl: Flow<String> = context.reelDataStore.data.map {
        it[Keys.TMDB_BASE_URL]?.takeIf(String::isNotBlank) ?: DEFAULT_TMDB_BASE_URL
    }

    val tmdbImageBaseUrl: Flow<String> = context.reelDataStore.data.map {
        it[Keys.TMDB_IMAGE_BASE_URL]?.takeIf(String::isNotBlank) ?: DEFAULT_TMDB_IMAGE_URL
    }

    val tmdbApiKey: Flow<String> = context.reelDataStore.data.map {
        it[Keys.TMDB_API_KEY].orEmpty()
    }

    val doubanHotEnabled: Flow<Boolean> = context.reelDataStore.data.map {
        it[Keys.DOUBAN_HOT_ENABLED] ?: false
    }

    val spiderWarningAccepted: Flow<Boolean> = context.reelDataStore.data.map {
        it[Keys.SPIDER_WARNING_ACCEPTED] ?: false
    }

    val searchHistory: Flow<List<String>> = context.reelDataStore.data.map { prefs ->
        prefs[Keys.SEARCH_HISTORY].orEmpty()
            .split("\u001F")
            .map { it.trim() }
            .filter { it.isNotBlank() }
    }

    suspend fun addSearchHistory(keyword: String) {
        val kw = keyword.trim()
        if (kw.isBlank()) return
        context.reelDataStore.edit { prefs ->
            val existing = prefs[Keys.SEARCH_HISTORY].orEmpty()
                .split("\u001F")
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.equals(kw, ignoreCase = true) }
            val updated = (listOf(kw) + existing).take(20)
            prefs[Keys.SEARCH_HISTORY] = updated.joinToString("\u001F")
        }
    }

    suspend fun removeSearchHistory(keyword: String) {
        context.reelDataStore.edit { prefs ->
            val updated = prefs[Keys.SEARCH_HISTORY].orEmpty()
                .split("\u001F")
                .map { it.trim() }
                .filter { it.isNotBlank() && it != keyword }
            prefs[Keys.SEARCH_HISTORY] = updated.joinToString("\u001F")
        }
    }

    suspend fun clearSearchHistory() {
        context.reelDataStore.edit { it.remove(Keys.SEARCH_HISTORY) }
    }

    val homeSectionPrefs: Flow<List<com.reel.core.model.HomeSectionPref>> = context.reelDataStore.data.map { prefs ->
        val raw = prefs[Keys.HOME_SECTION_PREFS].orEmpty()
        val defaults = com.reel.core.model.HomeSectionDefaults.DEFAULT_SECTIONS
        if (raw.isBlank()) return@map defaults
        val parsed = raw.split("|").mapNotNull { token ->
            val parts = token.split(":")
            val id = parts.getOrNull(0)?.trim().orEmpty()
            val enabled = parts.getOrNull(1) != "0"
            val def = defaults.firstOrNull { it.id == id } ?: return@mapNotNull null
            def.copy(enabled = enabled)
        }
        val missing = defaults.filter { def -> parsed.none { it.id == def.id } }
        parsed + missing
    }

    suspend fun saveHomeSectionPrefs(sections: List<com.reel.core.model.HomeSectionPref>) {
        val encoded = sections.joinToString("|") { "${it.id}:${if (it.enabled) "1" else "0"}" }
        context.reelDataStore.edit { it[Keys.HOME_SECTION_PREFS] = encoded }
    }

    suspend fun resetHomeSectionPrefs() {
        context.reelDataStore.edit { it.remove(Keys.HOME_SECTION_PREFS) }
    }

    suspend fun getTmdbBaseUrl(): String = tmdbBaseUrl.first()
    suspend fun getTmdbImageBaseUrl(): String = tmdbImageBaseUrl.first()
    suspend fun getTmdbApiKey(): String = tmdbApiKey.first()
    suspend fun isDoubanHotEnabled(): Boolean = doubanHotEnabled.first()

    suspend fun setActiveSiteKey(key: String) {
        context.reelDataStore.edit { it[Keys.ACTIVE_SITE_KEY] = key }
    }

    suspend fun clearActiveSiteKey() {
        context.reelDataStore.edit { it.remove(Keys.ACTIVE_SITE_KEY) }
    }

    suspend fun setTmdbConfig(baseUrl: String, imageBaseUrl: String, apiKey: String) {
        context.reelDataStore.edit {
            it[Keys.TMDB_BASE_URL] = baseUrl.trim().trimEnd('/')
            it[Keys.TMDB_IMAGE_BASE_URL] = imageBaseUrl.trim().trimEnd('/')
            it[Keys.TMDB_API_KEY] = apiKey.trim()
        }
    }

    suspend fun setDoubanHotEnabled(enabled: Boolean) {
        context.reelDataStore.edit { it[Keys.DOUBAN_HOT_ENABLED] = enabled }
    }

    suspend fun setSpiderWarningAccepted(accepted: Boolean) {
        context.reelDataStore.edit { it[Keys.SPIDER_WARNING_ACCEPTED] = accepted }
    }

    companion object {
        const val DEFAULT_TMDB_BASE_URL = "https://api.themoviedb.org/3"
        const val DEFAULT_TMDB_IMAGE_URL = "https://image.tmdb.org/t/p"
    }
}
