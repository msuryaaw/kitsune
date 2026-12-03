package com.example.kitsune.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.kitsune.data.entity.CategoryEntity
import com.example.kitsune.data.entity.ComicCategoryCrossRef
import com.example.kitsune.data.entity.ComicEntity
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for [CategoryEntity] and [ComicCategoryCrossRef].
 * Manages user-created Library categories and comic memberships.
 */
@Dao
interface CategoryDao {

    @Query("SELECT * FROM categories ORDER BY displayOrder ASC, id ASC")
    fun observeAllCategories(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY displayOrder ASC, id ASC")
    suspend fun getAllCategories(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun getCategoryById(id: Long): CategoryEntity?

    @Query("SELECT * FROM categories WHERE LOWER(TRIM(name)) = LOWER(TRIM(:name)) LIMIT 1")
    suspend fun getCategoryByNameIgnoreCase(name: String): CategoryEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCategory(category: CategoryEntity): Long

    @Update
    suspend fun updateCategory(category: CategoryEntity)

    @Query("UPDATE categories SET displayOrder = :displayOrder, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateCategoryOrder(id: Long, displayOrder: Int, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun deleteCategoryById(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addComicToCategory(crossRef: ComicCategoryCrossRef)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addComicsToCategory(crossRefs: List<ComicCategoryCrossRef>)

    @Query("DELETE FROM comic_category_cross_ref WHERE categoryId = :categoryId AND comicId = :comicId")
    suspend fun removeComicFromCategory(categoryId: Long, comicId: Long)

    @Query("DELETE FROM comic_category_cross_ref WHERE categoryId = :categoryId AND comicId IN (:comicIds)")
    suspend fun removeComicsFromCategory(categoryId: Long, comicIds: List<Long>)

    @Query("""
        SELECT c.* FROM comics c
        INNER JOIN comic_category_cross_ref ref ON c.id = ref.comicId
        WHERE ref.categoryId = :categoryId AND c.rootUriString = :rootUri
        ORDER BY c.title COLLATE NOCASE ASC
    """)
    fun observeComicsInCategory(categoryId: Long, rootUri: String): Flow<List<ComicEntity>>

    @Query("""
        SELECT cat.* FROM categories cat
        INNER JOIN comic_category_cross_ref ref ON cat.id = ref.categoryId
        WHERE ref.comicId = :comicId
        ORDER BY cat.displayOrder ASC, cat.id ASC
    """)
    fun observeCategoriesForComic(comicId: Long): Flow<List<CategoryEntity>>

    @Query("""
        SELECT cat.* FROM categories cat
        INNER JOIN comic_category_cross_ref ref ON cat.id = ref.categoryId
        WHERE ref.comicId = :comicId
        ORDER BY cat.displayOrder ASC, cat.id ASC
    """)
    suspend fun getCategoriesForComic(comicId: Long): List<CategoryEntity>
}
