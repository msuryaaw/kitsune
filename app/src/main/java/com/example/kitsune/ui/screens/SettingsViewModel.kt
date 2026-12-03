package com.example.kitsune.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.kitsune.core.RootFolderPreferences
import com.example.kitsune.core.RootFolderState
import com.example.kitsune.core.SafStorageHelper
import com.example.kitsune.data.LibraryRepository
import com.example.kitsune.data.SettingsRepository
import com.example.kitsune.data.entity.SettingsEntity
import com.example.kitsune.scanner.LibraryScanResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Persistent ViewModel for [SettingsScreen].
 * Retains persisted [SettingsEntity], cached [RootFolderState], and manual scan status
 * across navigation and configuration changes without resetting to null or re-probing SAF on every visit.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModel(
    private val appContext: Context,
    private val rootFolderPreferences: RootFolderPreferences,
    private val settingsRepository: SettingsRepository?,
    private val libraryRepository: LibraryRepository?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val _settings = MutableStateFlow<SettingsEntity?>(
        if (settingsRepository == null) SettingsEntity() else null
    )
    val settings: StateFlow<SettingsEntity?> = _settings.asStateFlow()

    private val _folderState = MutableStateFlow<RootFolderState?>(null)
    val folderState: StateFlow<RootFolderState?> = _folderState.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _lastValidComicsCount = MutableStateFlow<Int?>(null)
    val lastValidComicsCount: StateFlow<Int?> = _lastValidComicsCount.asStateFlow()

    private val _scanStatusMessage = MutableStateFlow<String?>(null)
    val scanStatusMessage: StateFlow<String?> = _scanStatusMessage.asStateFlow()

    private val _operationError = MutableStateFlow<String?>(null)
    val operationError: StateFlow<String?> = _operationError.asStateFlow()

    init {
        if (settingsRepository != null) {
            viewModelScope.launch {
                settingsRepository.observeSettings().collect { loaded ->
                    _settings.value = loaded
                }
            }
        }

        viewModelScope.launch {
            refreshStatus()
        }

        if (libraryRepository != null) {
            viewModelScope.launch {
                libraryRepository.observeLastScanResult().collect { result ->
                    when (result) {
                        is LibraryScanResult.Success -> {
                            val count = result.summary.comicsFoundCount
                            _lastValidComicsCount.value = count
                            _scanStatusMessage.value = if (count == 0) {
                                "No comics found"
                            } else {
                                "Ready · $count ${if (count == 1) "comic" else "comics"}"
                            }
                        }
                        is LibraryScanResult.EmptyComicsDirectory -> {
                            _lastValidComicsCount.value = 0
                            _scanStatusMessage.value = "No comics found"
                        }
                        else -> Unit
                    }
                }
            }

            viewModelScope.launch {
                _folderState
                    .flatMapLatest { state ->
                        val activeRootUri = (state as? RootFolderState.Ready)?.uriString
                        if (activeRootUri != null) {
                            libraryRepository.observeComicsByRoot(activeRootUri)
                        } else {
                            flowOf(emptyList())
                        }
                    }
                    .collect { indexedComics ->
                        if (_lastValidComicsCount.value == null && indexedComics.isNotEmpty()) {
                            _lastValidComicsCount.value = indexedComics.size
                        }
                    }
            }
        }
    }

    suspend fun refreshStatus() {
        val uriStr = withContext(ioDispatcher) {
            rootFolderPreferences.getRootUriString()
        }
        if (uriStr.isNullOrBlank()) {
            _folderState.value = RootFolderState.NotConfigured
            return
        }
        val uri = runCatching { Uri.parse(uriStr) }.getOrNull()
        if (uri == null) {
            _folderState.value = RootFolderState.Inaccessible(uriStr, "Invalid URI format.")
            return
        }
        val result = withContext(ioDispatcher) {
            SafStorageHelper.checkRootAccess(appContext, uri)
        }
        _folderState.value = result
    }

    fun handlePickedFolder(pickedUri: Uri, resultIntent: Intent?) {
        _operationError.value = null
        val takeResult = SafStorageHelper.takePersistablePermissions(
            resolver = appContext.contentResolver,
            uri = pickedUri,
            resultIntent = resultIntent
        )
        takeResult.onSuccess {
            viewModelScope.launch {
                val verifiedAccess = withContext(Dispatchers.IO) {
                    SafStorageHelper.checkRootAccess(appContext, pickedUri)
                }
                if (verifiedAccess is RootFolderState.Ready) {
                    rootFolderPreferences.setRootUriString(pickedUri.toString())
                    _folderState.value = verifiedAccess
                    _lastValidComicsCount.value = null
                    _scanStatusMessage.value = "Root folder ready · Tap Scan to index"
                    withContext(Dispatchers.IO) {
                        runCatching { libraryRepository?.ensureComicsDirectory() }
                    }
                } else {
                    _operationError.value = "Permission granted but folder remains inaccessible."
                    _folderState.value = verifiedAccess
                }
            }
        }.onFailure { err ->
            _operationError.value = "Failed to acquire folder read permission: ${err.localizedMessage ?: "Access denied"}. Active folder unchanged."
        }
    }

    fun setPickError(message: String) {
        _operationError.value = message
    }

    fun runManualScan() {
        _operationError.value = null
        _isScanning.value = true
        viewModelScope.launch {
            try {
                refreshStatus()
                val readyState = _folderState.value as? RootFolderState.Ready
                if (readyState != null && libraryRepository != null) {
                    when (val sr = libraryRepository.syncLibrary(readyState.uriString)) {
                        is LibraryScanResult.Success -> {
                            val count = sr.summary.comicsFoundCount
                            _lastValidComicsCount.value = count
                            val issueSuffix = if (sr.issues.isNotEmpty()) {
                                " · ${sr.issues.size} ${if (sr.issues.size == 1) "issue" else "issues"}"
                            } else {
                                ""
                            }
                            _scanStatusMessage.value = if (count == 0) {
                                "No comics found$issueSuffix"
                            } else {
                                "Scan complete · $count ${if (count == 1) "comic" else "comics"} found$issueSuffix"
                            }
                        }
                        is LibraryScanResult.EmptyComicsDirectory -> {
                            _lastValidComicsCount.value = 0
                            _scanStatusMessage.value = "No comics found"
                        }
                        is LibraryScanResult.ComicsDirectoryNotFound -> {
                            _operationError.value = "Comics folder not found in selected root."
                        }
                        is LibraryScanResult.RootNotConfigured -> {
                            _operationError.value = "Root folder not configured."
                        }
                        is LibraryScanResult.PermissionDenied -> {
                            _operationError.value = sr.message
                        }
                        is LibraryScanResult.Error -> {
                            _operationError.value = sr.exception.localizedMessage ?: "Scan failed."
                        }
                    }
                } else if (_folderState.value is RootFolderState.PermissionLost) {
                    _operationError.value = "Read permission lost. Please re-select folder."
                } else if (_folderState.value is RootFolderState.Inaccessible) {
                    _operationError.value = (_folderState.value as RootFolderState.Inaccessible).error
                }
            } catch (e: Exception) {
                _operationError.value = e.localizedMessage ?: "Scan failed."
            } finally {
                _isScanning.value = false
            }
        }
    }

    fun releaseRootFolder() {
        viewModelScope.launch {
            val currentStr = rootFolderPreferences.getRootUriString()
            var releaseFailed = false
            if (!currentStr.isNullOrEmpty()) {
                withContext(Dispatchers.IO) {
                    try {
                        val uri = Uri.parse(currentStr)
                        val releaseResult = SafStorageHelper.releasePersistablePermissions(
                            resolver = appContext.contentResolver,
                            uri = uri
                        )
                        releaseResult.onFailure { err ->
                            releaseFailed = true
                            _operationError.value = "Warning: Failed to release system permission: ${err.localizedMessage ?: "Unknown error"}"
                        }
                    } catch (_: Exception) {}
                }
            }
            if (!releaseFailed) {
                rootFolderPreferences.setRootUriString(null)
                _lastValidComicsCount.value = null
                _scanStatusMessage.value = null
                _operationError.value = null
                refreshStatus()
            }
        }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch { settingsRepository?.setTheme(mode) }
    }

    fun setGridColumns(columns: Int) {
        viewModelScope.launch { settingsRepository?.setGridColumns(columns) }
    }

    fun setDefaultReaderMode(mode: String) {
        viewModelScope.launch { settingsRepository?.setReaderMode(mode) }
    }

    fun setReadingDirection(direction: String) {
        viewModelScope.launch { settingsRepository?.setReadingDirection(direction) }
    }

    fun setScaleMode(mode: String) {
        viewModelScope.launch { settingsRepository?.setPageFit(mode) }
    }

    fun setKeepScreenAwake(enabled: Boolean) {
        viewModelScope.launch { settingsRepository?.setKeepScreenAwake(enabled) }
    }

    class Factory(
        private val appContext: Context,
        private val rootFolderPreferences: RootFolderPreferences,
        private val settingsRepository: SettingsRepository?,
        private val libraryRepository: LibraryRepository?
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
                return SettingsViewModel(
                    appContext = appContext,
                    rootFolderPreferences = rootFolderPreferences,
                    settingsRepository = settingsRepository,
                    libraryRepository = libraryRepository
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
