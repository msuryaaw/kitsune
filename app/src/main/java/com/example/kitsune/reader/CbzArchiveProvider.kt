package com.example.kitsune.reader

import com.example.kitsune.data.dao.ChapterDao
import com.example.kitsune.storage.StorageGateway
import com.example.kitsune.storage.StorageResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Contract for opening and spooling CBZ archives from SAF storage into private application cache.
 */
interface CbzArchiveProvider {
    /**
     * Opens or spools the CBZ archive for [chapterId].
     */
    suspend fun openArchive(chapterId: Long): CbzArchiveResult
}

/**
 * Abstraction for querying available usable disk space so spool budget tests are deterministic.
 */
fun interface SpoolStorageSpaceProvider {
    fun usableSpaceBytes(dir: File): Long
}

/**
 * Default implementation of [CbzArchiveProvider] with streaming spooling,
 * dynamic disk-space-aware budget, LRU eviction, cancellation safety, and active handle tracking.
 */
class DefaultCbzArchiveProvider(
    private val spoolDir: File,
    private val storageGateway: StorageGateway,
    private val chapterDao: ChapterDao,
    private val maxSpoolSizeBytes: Long? = null,
    private val maxAggregateSpoolBudgetBytes: Long? = null,
    private val sessionStartTimeMs: Long = System.currentTimeMillis(),
    private val storageSpaceProvider: SpoolStorageSpaceProvider = SpoolStorageSpaceProvider { it.usableSpace }
) : CbzArchiveProvider {

    /** Active handle reference counter tracking spooled files in active use. */
    private val activeSpoolRefs = ConcurrentHashMap<String, AtomicInteger>()

    /** Tracked total bytes currently spooled or in-flight in reader_spool. */
    private val currentSpooledBytes = AtomicLong(0L)

    /** Coordinated capacity reserved across concurrent in-flight spool operations. */
    private val inFlightReservedBytes = AtomicLong(0L)

    /** Lock coordinating LRU eviction and concurrent capacity reservations. */
    private val spoolLock = Any()

    init {
        if (!spoolDir.exists()) {
            spoolDir.mkdirs()
        } else {
            cleanupOrphanedSpoolFilesOnStartup()
        }
    }

    companion object {
        /**
         * Minimum free space (128 MiB) always reserved for OS, SQLite WAL, and app operations.
         */
        const val MIN_SYSTEM_RESERVE_BYTES = 128L * 1024L * 1024L

        /**
         * Conservative fraction (15%) of usable space kept in reserve on larger devices.
         */
        const val RESERVE_FRACTION = 0.15

        /**
         * Maximum fraction (50%) of total usable+cached space that inactive LRU spool files may retain.
         */
        const val DYNAMIC_CACHE_FRACTION = 0.50
    }

    internal fun computeEffectiveReserveBytes(usableBytes: Long): Long {
        if (usableBytes <= 0L) return MIN_SYSTEM_RESERVE_BYTES
        return maxOf(MIN_SYSTEM_RESERVE_BYTES, (usableBytes * RESERVE_FRACTION).toLong())
    }

    internal fun computeDynamicAggregateBudgetBytes(): Long {
        maxAggregateSpoolBudgetBytes?.let { return it }
        val usable = storageSpaceProvider.usableSpaceBytes(spoolDir).coerceAtLeast(0L)
        val reserve = computeEffectiveReserveBytes(usable)
        return (usable - reserve).coerceAtLeast(0L)
    }

    /** Test-only flag to simulate initial atomic publish returning false */
    internal var forceRenameFailure = false

    /** Test-only flag to simulate staging fallback copy/verification failure */
    internal var forceStagingFailure = false

    /** Test-only flag to simulate staging publish to final file returning false */
    internal var forceStagingPublishFailure = false

    override suspend fun openArchive(chapterId: Long): CbzArchiveResult = withContext(Dispatchers.IO) {
        val chapter = chapterDao.getById(chapterId)
            ?: return@withContext CbzArchiveResult.ChapterMissing

        if (!chapter.isValid) {
            return@withContext CbzArchiveResult.ChapterMissing
        }

        // Compute deterministic persistent cache key from chapter + source identity metadata
        val expectedSize = chapter.fileSize ?: 0L
        val hasTrustworthyIdentity = chapter.fileSize != null && chapter.fileSize > 0L && chapter.lastModifiedAt != null
        val cacheKey = buildCacheKey(chapter.id, chapter.comicId, chapter.relativePath, chapter.fileSize, chapter.lastModifiedAt)
        val cachedSpoolFile = File(spoolDir, "spool_cache_${chapterId}_$cacheKey.cbz")

        // 1. Check persistent LRU spool cache hit with source identity & ZIP structure validation
        if (hasTrustworthyIdentity && isValidCachedArchive(cachedSpoolFile, expectedSize)) {
            val fitsCap = maxSpoolSizeBytes == null || cachedSpoolFile.length() <= maxSpoolSizeBytes
            if (fitsCap) {
                cachedSpoolFile.setLastModified(System.currentTimeMillis())
                retainSpoolFile(cachedSpoolFile)
                val handle = CbzArchiveHandle(
                    chapterId = chapterId,
                    file = cachedSpoolFile,
                    onClose = { file -> releaseSpoolFile(file) }
                )
                return@withContext CbzArchiveResult.Success(handle)
            }
        }

        // Validate metadata size before streaming if available
        maxSpoolSizeBytes?.let { explicitCap ->
            if (expectedSize > explicitCap) {
                return@withContext CbzArchiveResult.ArchiveTooLarge(explicitCap, expectedSize)
            }
        }

        // 2. Reserve capacity atomically across concurrent spools & evict inactive LRU entries if needed
        var reservedBytes = expectedSize.coerceAtLeast(0L)
        val admitted = synchronized(spoolLock) {
            val ok = calculateAndEvictUnreferencedFilesLocked(reservedBytes)
            if (ok && reservedBytes > 0L) {
                inFlightReservedBytes.addAndGet(reservedBytes)
            }
            ok
        }
        if (!admitted) {
            val availableBudget = computeDynamicAggregateBudgetBytes()
            return@withContext CbzArchiveResult.SpoolBudgetExceeded(
                availableBudget,
                expectedSize
            )
        }

        val relativePath = chapter.relativePath
        val streamResult = try {
            storageGateway.openInputStream(relativePath)
        } catch (ce: CancellationException) {
            releaseReservation(reservedBytes)
            throw ce
        } catch (e: Exception) {
            releaseReservation(reservedBytes)
            return@withContext CbzArchiveResult.StorageError(e)
        }
        val inputStream: InputStream = when (streamResult) {
            is StorageResult.Success -> streamResult.data
            is StorageResult.NotFound -> {
                releaseReservation(reservedBytes)
                return@withContext CbzArchiveResult.ChapterMissing
            }
            is StorageResult.PermissionDenied -> {
                releaseReservation(reservedBytes)
                return@withContext CbzArchiveResult.PermissionDenied(streamResult.message)
            }
            is StorageResult.RootNotConfigured -> {
                releaseReservation(reservedBytes)
                return@withContext CbzArchiveResult.ChapterMissing
            }
            is StorageResult.Error -> {
                releaseReservation(reservedBytes)
                return@withContext CbzArchiveResult.StorageError(streamResult.exception)
            }
        }

        val uuid = UUID.randomUUID().toString().replace("-", "").take(8)
        val nano = System.nanoTime()
        val partFile = File(spoolDir, "temp_spool_${chapterId}_${uuid}_$nano.part")
        val finalFile = if (hasTrustworthyIdentity) {
            cachedSpoolFile
        } else {
            File(spoolDir, "spool_${chapterId}_${uuid}_$nano.cbz")
        }

        var totalWritten = 0L
        try {
            inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val bytesRead = input.read(buffer)
                        if (bytesRead < 0) break

                        totalWritten += bytesRead
                        maxSpoolSizeBytes?.let { explicitCap ->
                            if (totalWritten > explicitCap) {
                                output.flush()
                                if (partFile.exists()) partFile.delete()
                                releaseReservation(reservedBytes)
                                return@withContext CbzArchiveResult.ArchiveTooLarge(explicitCap, totalWritten)
                            }
                        }

                        // Coordinate concurrent incremental reservation when stream exceeds pre-reserved size
                        if (totalWritten > reservedBytes) {
                            val delta = totalWritten - reservedBytes
                            val granted = synchronized(spoolLock) {
                                val currentUsable = storageSpaceProvider.usableSpaceBytes(spoolDir).coerceAtLeast(0L)
                                val currentReserve = computeEffectiveReserveBytes(currentUsable)
                                val availableSpace = (currentUsable - currentReserve).coerceAtLeast(0L)
                                val otherInFlight = (inFlightReservedBytes.get() - reservedBytes).coerceAtLeast(0L)
                                val explicitAggregateCap = maxAggregateSpoolBudgetBytes
                                val existingSpooled = currentSpooledBytes.get()
                                val fitsDynamic = (otherInFlight + totalWritten) <= availableSpace
                                val fitsExplicit = explicitAggregateCap == null || (existingSpooled + otherInFlight + totalWritten) <= explicitAggregateCap
                                if (!fitsDynamic || !fitsExplicit) {
                                    calculateAndEvictUnreferencedFilesLocked(totalWritten)
                                    val recheckUsable = storageSpaceProvider.usableSpaceBytes(spoolDir).coerceAtLeast(0L)
                                    val recheckAvail = (recheckUsable - computeEffectiveReserveBytes(recheckUsable)).coerceAtLeast(0L)
                                    val recheckSpooled = currentSpooledBytes.get()
                                    val recheckDynamic = (otherInFlight + totalWritten) <= recheckAvail
                                    val recheckExplicit = explicitAggregateCap == null || (recheckSpooled + otherInFlight + totalWritten) <= explicitAggregateCap
                                    if (recheckDynamic && recheckExplicit) {
                                        inFlightReservedBytes.addAndGet(delta)
                                        reservedBytes += delta
                                        true
                                    } else {
                                        false
                                    }
                                } else {
                                    inFlightReservedBytes.addAndGet(delta)
                                    reservedBytes += delta
                                    true
                                }
                            }
                            if (!granted) {
                                output.flush()
                                if (partFile.exists()) partFile.delete()
                                releaseReservation(reservedBytes)
                                val reportedBudget = maxAggregateSpoolBudgetBytes ?: computeDynamicAggregateBudgetBytes()
                                return@withContext CbzArchiveResult.SpoolBudgetExceeded(
                                    reportedBudget,
                                    totalWritten
                                )
                            }
                        }

                        output.write(buffer, 0, bytesRead)
                    }
                    output.flush()

                    if (totalWritten == 0L) {
                        if (partFile.exists()) partFile.delete()
                        releaseReservation(reservedBytes)
                        return@withContext CbzArchiveResult.StorageError(
                            IllegalStateException("CBZ source file is empty (0 bytes)")
                        )
                    }
                }
            }

            // Validate completed ZIP structure before atomic cache registration
            if (!isValidZipStructure(partFile)) {
                if (partFile.exists()) partFile.delete()
                releaseReservation(reservedBytes)
                return@withContext CbzArchiveResult.StorageError(
                    IOException("Spooled CBZ archive failed ZIP structure validation")
                )
            }

            // Commit atomically with staging fallback
            var committed = if (!forceRenameFailure) atomicPublish(partFile, finalFile) else false
            if (!committed) {
                val stagingFile = File(spoolDir, "staging_spool_${chapterId}_${uuid}_$nano.tmp")
                try {
                    if (!forceStagingFailure) {
                        partFile.copyTo(stagingFile, overwrite = true)
                        if (stagingFile.length() == partFile.length() && contentEqualsStreaming(stagingFile, partFile)) {
                            partFile.delete()
                            committed = if (!forceStagingPublishFailure) atomicPublish(stagingFile, finalFile) else false
                            if (!committed && stagingFile.exists()) {
                                stagingFile.delete()
                            }
                        } else {
                            if (stagingFile.exists()) stagingFile.delete()
                        }
                    } else {
                        if (stagingFile.exists()) stagingFile.delete()
                    }
                } catch (_: Exception) {
                    if (stagingFile.exists()) stagingFile.delete()
                }
            }

            if (!committed) {
                if (partFile.exists()) partFile.delete()
                releaseReservation(reservedBytes)
                return@withContext CbzArchiveResult.StorageError(IOException("Failed atomic commit to $finalFile"))
            }

            finalFile.setLastModified(System.currentTimeMillis())
            currentSpooledBytes.addAndGet(totalWritten)
            releaseReservation(reservedBytes)

            // Register active handle reference
            retainSpoolFile(finalFile)

            val handle = CbzArchiveHandle(
                chapterId = chapterId,
                file = finalFile,
                onClose = { fileToRelease ->
                    releaseSpoolFile(fileToRelease)
                }
            )

            CbzArchiveResult.Success(handle)
        } catch (ce: CancellationException) {
            releaseReservation(reservedBytes)
            if (partFile.exists()) partFile.delete()
            throw ce
        } catch (e: Exception) {
            releaseReservation(reservedBytes)
            if (partFile.exists()) partFile.delete()
            CbzArchiveResult.StorageError(e)
        }
    }

    private fun releaseReservation(bytes: Long) {
        if (bytes > 0L) {
            inFlightReservedBytes.updateAndGet { cur -> (cur - bytes).coerceAtLeast(0L) }
        }
    }

    private fun buildCacheKey(
        chapterId: Long,
        comicId: Long,
        relativePath: String,
        fileSize: Long?,
        lastModifiedAt: Long?
    ): String {
        val raw = "${chapterId}_${comicId}_${relativePath}_${fileSize ?: -1L}_${lastModifiedAt ?: -1L}"
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    private fun isValidCachedArchive(file: File, expectedSize: Long): Boolean {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return false
        if (expectedSize > 0L && file.length() != expectedSize) return false
        return isValidZipStructure(file)
    }

    private fun isValidZipStructure(file: File): Boolean {
        return try {
            java.util.zip.ZipFile(file).use { zip ->
                zip.entries().hasMoreElements()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun retainSpoolFile(file: File) {
        activeSpoolRefs.computeIfAbsent(file.name) { AtomicInteger(0) }.incrementAndGet()
    }

    private fun releaseSpoolFile(file: File) {
        val ref = activeSpoolRefs[file.name]
        val remaining = ref?.decrementAndGet() ?: 0
        if (remaining <= 0) {
            activeSpoolRefs.remove(file.name)
            if (file.name.startsWith("spool_cache_")) {
                // Keep persistent cache file for instant reopen; update mtime for LRU ordering
                runCatching { file.setLastModified(System.currentTimeMillis()) }
            } else {
                // Non-persistent fallback spool (missing source identity) is removed on close
                try {
                    if (file.exists() && file.isFile) {
                        val size = file.length()
                        if (file.delete()) {
                            currentSpooledBytes.updateAndGet { cur -> (cur - size).coerceAtLeast(0L) }
                        }
                    }
                } catch (_: Exception) {}
            }
        }
    }

    fun isSpoolFileActive(file: File): Boolean {
        return (activeSpoolRefs[file.name]?.get() ?: 0) > 0
    }

    /**
     * Calculates current aggregate spooled byte usage and performs LRU eviction of unreferenced files.
     * Must be called with [spoolLock] held.
     */
    private fun calculateAndEvictUnreferencedFilesLocked(requiredNewBytes: Long): Boolean {
        val files = spoolDir.listFiles() ?: return true
        var activeAndTempBytes = 0L
        val unreferencedFiles = mutableListOf<File>()

        for (file in files) {
            if (!file.isFile) continue
            if (file.name.startsWith("temp_spool_") || file.name.startsWith("staging_spool_") || isSpoolFileActive(file)) {
                activeAndTempBytes += file.length()
            } else if (file.name.startsWith("spool_cache_") || file.name.startsWith("spool_")) {
                unreferencedFiles.add(file)
            }
        }

        unreferencedFiles.sortBy { it.lastModified() }

        var unreferencedTotal = unreferencedFiles.sumOf { it.length() }
        val usableNow = storageSpaceProvider.usableSpaceBytes(spoolDir).coerceAtLeast(0L)
        val explicitCap = maxAggregateSpoolBudgetBytes
        val maxInactiveRetention = ((usableNow + unreferencedTotal) * DYNAMIC_CACHE_FRACTION).toLong()
        val otherInFlight = inFlightReservedBytes.get().coerceAtLeast(0L)

        for (file in unreferencedFiles) {
            val currentUsable = storageSpaceProvider.usableSpaceBytes(spoolDir).coerceAtLeast(0L)
            val currentReserve = computeEffectiveReserveBytes(currentUsable)
            val availableForNew = (currentUsable - currentReserve).coerceAtLeast(0L)
            val withinExplicitCap = explicitCap == null || (activeAndTempBytes + unreferencedTotal + otherInFlight + requiredNewBytes <= explicitCap)
            val withinDynamicSpace = availableForNew >= (otherInFlight + requiredNewBytes) && unreferencedTotal <= maxInactiveRetention
            if (withinExplicitCap && withinDynamicSpace) {
                break
            }
            val size = file.length()
            if (file.delete()) {
                unreferencedTotal -= size
            }
        }

        val totalAfterEviction = activeAndTempBytes + unreferencedTotal
        currentSpooledBytes.set(totalAfterEviction)

        val finalUsable = storageSpaceProvider.usableSpaceBytes(spoolDir).coerceAtLeast(0L)
        val finalReserve = computeEffectiveReserveBytes(finalUsable)
        val availableForNew = (finalUsable - finalReserve).coerceAtLeast(0L)
        val fitsExplicitCap = explicitCap == null || (totalAfterEviction + otherInFlight + requiredNewBytes <= explicitCap)
        return fitsExplicitCap && (availableForNew >= (otherInFlight + requiredNewBytes))
    }

    /**
     * Cleans up orphaned `.part`, `.tmp` staging, and legacy unreferenced `spool_*` files from prior sessions,
     * while preserving valid persistent `spool_cache_*` entries.
     */
    private fun cleanupOrphanedSpoolFilesOnStartup() {
        synchronized(spoolLock) {
            val files = spoolDir.listFiles() ?: return
            for (file in files) {
                val isTemp = file.name.startsWith("temp_spool_") || file.name.startsWith("staging_spool_")
                val isLegacySpool = file.name.startsWith("spool_") && !file.name.startsWith("spool_cache_")
                val isPriorSession = file.lastModified() < sessionStartTimeMs
                if (isTemp || (isLegacySpool && isPriorSession && !isSpoolFileActive(file))) {
                    try {
                        file.delete()
                    } catch (_: Exception) {}
                }
            }
        }
    }

    /**
     * Executes atomic move via java.nio.file.Files.move(ATOMIC_MOVE) on Android minSdk 26+ (ext4/f2fs).
     * Falls back to File.renameTo if POSIX atomic move is unsupported.
     */
    private fun atomicPublish(sourceFile: File, targetFile: File): Boolean {
        return try {
            java.nio.file.Files.move(
                sourceFile.toPath(),
                targetFile.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING
            )
            true
        } catch (_: Exception) {
            sourceFile.renameTo(targetFile)
        }
    }

    /**
     * Stream-based memory-safe comparison of two files in 8KB chunks without loading full content to RAM.
     */
    private fun contentEqualsStreaming(file1: File, file2: File): Boolean {
        if (file1.length() != file2.length()) return false
        return try {
            file1.inputStream().buffered().use { in1 ->
                file2.inputStream().buffered().use { in2 ->
                    val buf1 = ByteArray(8192)
                    val buf2 = ByteArray(8192)
                    var equal = true
                    while (equal) {
                        val read1 = in1.read(buf1)
                        val read2 = in2.read(buf2)
                        if (read1 != read2) {
                            equal = false
                            break
                        }
                        if (read1 < 0) break
                        for (i in 0 until read1) {
                            if (buf1[i] != buf2[i]) {
                                equal = false
                                break
                            }
                        }
                    }
                    equal
                }
            }
        } catch (_: Exception) {
            false
        }
    }
}
