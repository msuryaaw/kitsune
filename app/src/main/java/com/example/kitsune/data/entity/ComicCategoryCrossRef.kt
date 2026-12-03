package com.example.kitsune.data.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/**
 * Junction entity representing the many-to-many relationship between a comic [ComicEntity]
 * and a user-created Library category [CategoryEntity].
 */
@Entity(
    tableName = "comic_category_cross_ref",
    primaryKeys = ["categoryId", "comicId"],
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["categoryId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ComicEntity::class,
            parentColumns = ["id"],
            childColumns = ["comicId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["categoryId"]),
        Index(value = ["comicId"])
    ]
)
data class ComicCategoryCrossRef(
    val categoryId: Long,
    val comicId: Long
)
