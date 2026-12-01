package com.samluiz.gyst.presentation

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.repository.CategoryRepository
import com.samluiz.gyst.domain.usecase.id
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class StoreCategoryActions(
    private val categoryRepository: CategoryRepository,
    private val refresh: suspend (Boolean) -> Unit,
    private val callbackDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    suspend fun add(
        name: String,
        onCreated: ((String) -> Unit)?,
    ) {
        val normalized = name.trim()
        if (normalized.isBlank()) return
        val existing = categoryRepository.list().firstOrNull { it.name.equals(normalized, ignoreCase = true) }
        if (existing != null) {
            onCreated?.let { callback -> withContext(callbackDispatcher) { callback(existing.id) } }
            refresh(false)
            return
        }
        val categoryId = id("cat")
        categoryRepository.upsert(
            Category(
                id = categoryId,
                name = normalized,
                type = CategoryType.VARIABLE,
            ),
        )
        onCreated?.let { callback -> withContext(callbackDispatcher) { callback(categoryId) } }
        refresh(false)
    }

    suspend fun rename(
        categoryId: String,
        name: String,
        onDone: ((Boolean) -> Unit)?,
    ) {
        val normalized = name.trim()
        if (normalized.isBlank()) {
            onDone?.let { callback -> withContext(callbackDispatcher) { callback(false) } }
            return
        }
        val categories = categoryRepository.list()
        val current = categories.firstOrNull { it.id == categoryId }
        if (current == null || categories.any { it.id != categoryId && it.name.equals(normalized, ignoreCase = true) }) {
            onDone?.let { callback -> withContext(callbackDispatcher) { callback(false) } }
            return
        }
        categoryRepository.upsert(current.copy(name = normalized))
        onDone?.let { callback -> withContext(callbackDispatcher) { callback(true) } }
        refresh(false)
    }

    suspend fun delete(
        categoryId: String,
        onDone: ((Boolean, Long) -> Unit)?,
    ) {
        val usageCount = categoryRepository.usageCount(categoryId)
        if (usageCount > 0L) {
            onDone?.let { callback -> withContext(callbackDispatcher) { callback(false, usageCount) } }
            return
        }
        categoryRepository.delete(categoryId)
        onDone?.let { callback -> withContext(callbackDispatcher) { callback(true, 0L) } }
        refresh(false)
    }
}
