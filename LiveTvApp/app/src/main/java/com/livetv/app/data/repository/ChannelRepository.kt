package com.livetv.app.data.repository

import android.content.Context
import com.livetv.app.R
import com.livetv.app.data.model.Category
import com.livetv.app.data.model.Channel
import com.livetv.app.data.parser.M3uParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL

class ChannelRepository(private val context: Context) {

    companion object {
        const val MAIN_PLAYLIST_URL = "https://iptv-org.github.io/iptv/languages/tam.m3u"
        private const val CACHED_PLAYLIST_FILE = "main_tam_playlist.m3u"
    }

    private val prefs = context.getSharedPreferences("livetv_prefs", Context.MODE_PRIVATE)
    private val favoritesKey = "favorite_channel_ids"
    private val coroutineScope = CoroutineScope(Dispatchers.IO)

    private val _channels = MutableStateFlow<List<Channel>>(emptyList())
    val channels: StateFlow<List<Channel>> = _channels.asStateFlow()

    private val favoriteIds = mutableSetOf<String>()

    init {
        loadFavoriteIds()
    }

    private fun loadFavoriteIds() {
        val saved = prefs.getStringSet(favoritesKey, emptySet()) ?: emptySet()
        favoriteIds.clear()
        favoriteIds.addAll(saved)
    }

    private fun saveFavoriteIds() {
        prefs.edit().putStringSet(favoritesKey, HashSet(favoriteIds)).apply()
    }

    suspend fun loadChannels(): List<Channel> = withContext(Dispatchers.IO) {
        // Step 1: Instant load from cached file or bundled raw resource
        val cachedFile = File(context.filesDir, CACHED_PLAYLIST_FILE)
        val initialList = try {
            if (cachedFile.exists() && cachedFile.length() > 0) {
                FileInputStream(cachedFile).use { M3uParser.parse(it) }
            } else {
                context.resources.openRawResource(R.raw.sample_channels).use { M3uParser.parse(it) }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            emptyList()
        }

        // Apply favorite state
        val updated = initialList.map { channel ->
            channel.copy(isFavorite = favoriteIds.contains(channel.id))
        }
        _channels.value = updated

        // Step 2: Asynchronously sync with the latest online playlist in the background
        coroutineScope.launch {
            syncOnlinePlaylist()
        }

        updated
    }

    suspend fun syncOnlinePlaylist(): Result<List<Channel>> = withContext(Dispatchers.IO) {
        try {
            val url = URL(MAIN_PLAYLIST_URL)
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 15000
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/122.0.0.0")

            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val content = conn.inputStream.bufferedReader().use { it.readText() }
                if (content.isNotBlank() && content.contains("#EXTM3U")) {
                    // Cache to disk
                    val cachedFile = File(context.filesDir, CACHED_PLAYLIST_FILE)
                    cachedFile.writeText(content)

                    val parsed = M3uParser.parse(content.byteInputStream())
                    val updated = parsed.map { channel ->
                        channel.copy(isFavorite = favoriteIds.contains(channel.id))
                    }
                    _channels.value = updated
                    return@withContext Result.success(updated)
                }
            }
            Result.failure(Exception("HTTP error code: ${conn.responseCode}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun toggleFavorite(channelId: String): Boolean {
        val isFav = if (favoriteIds.contains(channelId)) {
            favoriteIds.remove(channelId)
            false
        } else {
            favoriteIds.add(channelId)
            true
        }
        saveFavoriteIds()

        // Update list state
        _channels.value = _channels.value.map {
            if (it.id == channelId) it.copy(isFavorite = isFav) else it
        }
        return isFav
    }

    fun getFilteredChannels(category: Category): List<Channel> {
        val all = _channels.value
        return when (category) {
            Category.ALL -> all
            Category.FAVORITES -> all.filter { it.isFavorite }
            else -> all.filter { it.category.equals(category.displayName, ignoreCase = true) }
        }
    }
}
