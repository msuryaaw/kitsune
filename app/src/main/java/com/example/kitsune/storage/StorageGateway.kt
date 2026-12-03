package com.example.kitsune.storage

import android.os.ParcelFileDescriptor
import java.io.InputStream

/**
 * Metadata representation of a file or directory within the storage gateway.
 */
data class StorageEntry(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long? = null,
    val lastModifiedMillis: Long? = null,
    val mimeType: String? = null
)

/**
 * Result wrapper for storage operations distinguishing success, missing permission, and I/O failures.
 */
sealed class StorageResult<out T> {
    data class Success<out T>(val data: T) : StorageResult<T>()
    object RootNotConfigured : StorageResult<Nothing>()
    data class PermissionDenied(val message: String) : StorageResult<Nothing>()
    data class NotFound(val relativePath: String) : StorageResult<Nothing>()
    data class Error(val exception: Throwable) : StorageResult<Nothing>()
}

/**
 * Result of idempotent marker file creation (`.nomedia`, `.noxml`) inside a comic directory.
 */
sealed class MarkerEnsureResult {
    object AlreadyExists : MarkerEnsureResult()
    object Created : MarkerEnsureResult()
    data class Failed(val reason: String, val isPermissionDenied: Boolean = false) : MarkerEnsureResult()
}

/**
 * Central storage access abstraction.
 * Encapsulates SAF/ContentResolver access so domain, scanner, and reader layers
 * never deal with DocumentFile, raw URIs, or assume local filesystem absolute paths.
 */
interface StorageGateway {

    /**
     * Checks whether root is configured and accessible.
     */
    fun getRootState(): StorageResult<String>

    /**
     * Lists child entries located under [parentRelativePath].
     * Passing empty string or null lists children of the root directory.
     * Normalized relative paths are used (forward slashes, no leading/trailing slashes).
     */
    fun listChildren(parentRelativePath: String = ""): StorageResult<List<StorageEntry>>

    /**
     * Finds metadata for a specific entry at [relativePath].
     */
    fun findEntry(relativePath: String): StorageResult<StorageEntry>

    /**
     * Opens an [InputStream] for reading a file at [relativePath].
     * Caller is responsible for closing the returned stream.
     */
    fun openInputStream(relativePath: String): StorageResult<InputStream>

    /**
     * Opens an [OutputStream] for writing a file at [relativePath].
     * Caller is responsible for closing the returned stream.
     */
    fun openOutputStream(relativePath: String): StorageResult<java.io.OutputStream>

    /**
     * Opens a [ParcelFileDescriptor] for seekable reading of a file at [relativePath].
     * Mode must be "r". Caller is responsible for closing the descriptor.
     */
    fun openFileDescriptor(relativePath: String, mode: String = "r"): StorageResult<ParcelFileDescriptor>

    /**
     * Creates a directory named [directoryName] inside [parentRelativePath].
     * If [parentRelativePath] is empty or null, creates the directory directly under the root.
     */
    fun createDirectory(parentRelativePath: String = "", directoryName: String): StorageResult<StorageEntry>

    /**
     * Creates a new file named [fileName] inside [parentRelativePath].
     * Returns the created [StorageEntry].
     */
    fun createFile(parentRelativePath: String = "", fileName: String, mimeType: String = "application/json"): StorageResult<StorageEntry>

    /**
     * Idempotently ensures an empty marker file named [fileName] exists inside [parentRelativePath].
     * Does not overwrite existing files and verifies the resulting file name matches [fileName].
     */
    fun ensureMarkerFile(parentRelativePath: String, fileName: String): MarkerEnsureResult {
        val fullRelativePath = StoragePathUtils.combineRelativePath(parentRelativePath, fileName)
        when (val existing = findEntry(fullRelativePath)) {
            is StorageResult.Success -> {
                return if (!existing.data.isDirectory && existing.data.name == fileName) {
                    MarkerEnsureResult.AlreadyExists
                } else {
                    MarkerEnsureResult.Failed("Existing entry at '$fullRelativePath' is not a matching file")
                }
            }
            is StorageResult.PermissionDenied -> {
                return MarkerEnsureResult.Failed(existing.message, isPermissionDenied = true)
            }
            is StorageResult.RootNotConfigured -> {
                return MarkerEnsureResult.Failed("Root folder not configured")
            }
            is StorageResult.Error -> {
                return MarkerEnsureResult.Failed(existing.exception.localizedMessage ?: "Failed checking marker '$fileName'")
            }
            is StorageResult.NotFound -> { /* Proceed to create */ }
        }

        return when (val created = createFile(parentRelativePath, fileName, "application/octet-stream")) {
            is StorageResult.Success -> {
                if (created.data.name == fileName) {
                    MarkerEnsureResult.Created
                } else {
                    MarkerEnsureResult.Failed("Provider renamed '$fileName' to '${created.data.name}'")
                }
            }
            is StorageResult.PermissionDenied -> MarkerEnsureResult.Failed(created.message, isPermissionDenied = true)
            is StorageResult.NotFound -> MarkerEnsureResult.Failed("Comic folder '$parentRelativePath' not found")
            is StorageResult.RootNotConfigured -> MarkerEnsureResult.Failed("Root folder not configured")
            is StorageResult.Error -> MarkerEnsureResult.Failed(created.exception.localizedMessage ?: "Failed creating marker '$fileName'")
        }
    }
}

