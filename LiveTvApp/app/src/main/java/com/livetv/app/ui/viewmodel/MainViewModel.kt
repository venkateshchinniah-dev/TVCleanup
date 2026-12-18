package com.livetv.app.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.livetv.app.data.model.Category
import com.livetv.app.data.model.Channel
import com.livetv.app.data.repository.ChannelRepository
import com.livetv.app.player.LivePlayerManager
import com.livetv.app.player.PlaybackState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = ChannelRepository(application)
    val playerManager = LivePlayerManager(application)

    private val _selectedCategory = MutableStateFlow(Category.ALL)
    val selectedCategory: StateFlow<Category> = _selectedCategory.asStateFlow()

    private val _currentPlayingChannel = MutableStateFlow<Channel?>(null)
    val currentPlayingChannel: StateFlow<Channel?> = _currentPlayingChannel.asStateFlow()

    private val _isPlayerFullscreen = MutableStateFlow(false)
    val isPlayerFullscreen: StateFlow<Boolean> = _isPlayerFullscreen.asStateFlow()

    private val _isOverlayVisible = MutableStateFlow(true)
    val isOverlayVisible: StateFlow<Boolean> = _isOverlayVisible.asStateFlow()

    val playbackState: StateFlow<PlaybackState> = playerManager.playbackState

    val filteredChannels: StateFlow<List<Channel>> = combine(
        repository.channels,
        _selectedCategory
    ) { allChannels, category ->
        when (category) {
            Category.ALL -> allChannels
            Category.FAVORITES -> allChannels.filter { it.isFavorite }
            else -> allChannels.filter { it.category.equals(category.displayName, ignoreCase = true) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        loadChannels()
    }

    private fun loadChannels() {
        viewModelScope.launch {
            val list = repository.loadChannels()
            // Auto-select first channel as preview if none selected
            if (_currentPlayingChannel.value == null && list.isNotEmpty()) {
                _currentPlayingChannel.value = list.first()
            }
        }
    }

    fun selectCategory(category: Category) {
        _selectedCategory.value = category
    }

    fun playChannel(channel: Channel, fullscreen: Boolean = true) {
        _currentPlayingChannel.value = channel
        _isPlayerFullscreen.value = fullscreen
        _isOverlayVisible.value = true
        playerManager.playChannel(channel)
    }

    fun toggleFavorite(channel: Channel) {
        repository.toggleFavorite(channel.id)
        if (_currentPlayingChannel.value?.id == channel.id) {
            _currentPlayingChannel.value = _currentPlayingChannel.value?.copy(
                isFavorite = !channel.isFavorite
            )
        }
    }

    fun nextChannel() {
        val currentList = filteredChannels.value
        if (currentList.isEmpty()) return
        val current = _currentPlayingChannel.value
        val currentIndex = currentList.indexOfFirst { it.id == current?.id }
        val nextIndex = if (currentIndex != -1 && currentIndex + 1 < currentList.size) {
            currentIndex + 1
        } else {
            0
        }
        playChannel(currentList[nextIndex], fullscreen = _isPlayerFullscreen.value)
    }

    fun prevChannel() {
        val currentList = filteredChannels.value
        if (currentList.isEmpty()) return
        val current = _currentPlayingChannel.value
        val currentIndex = currentList.indexOfFirst { it.id == current?.id }
        val prevIndex = if (currentIndex > 0) {
            currentIndex - 1
        } else {
            currentList.size - 1
        }
        playChannel(currentList[prevIndex], fullscreen = _isPlayerFullscreen.value)
    }

    fun togglePlayPause() {
        playerManager.togglePlayPause()
    }

    fun retryPlayback() {
        playerManager.retryCurrentChannel()
    }

    fun toggleOverlay() {
        _isOverlayVisible.value = !_isOverlayVisible.value
    }

    fun setOverlayVisible(visible: Boolean) {
        _isOverlayVisible.value = visible
    }

    fun exitPlayerToDashboard() {
        _isPlayerFullscreen.value = false
        playerManager.stop()
    }

    override fun onCleared() {
        super.onCleared()
        playerManager.release()
    }
}
