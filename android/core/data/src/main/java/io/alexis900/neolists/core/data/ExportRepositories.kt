package io.alexis900.neolists.core.data

import io.alexis900.neolists.core.auth.SessionStore
import io.alexis900.neolists.core.database.ExportDao
import io.alexis900.neolists.core.database.NeoListDatabase
import io.alexis900.neolists.core.domain.BackupRestore
import io.alexis900.neolists.core.domain.ExportDocument
import io.alexis900.neolists.core.domain.ExportFormat
import io.alexis900.neolists.core.domain.ExportFormatter
import io.alexis900.neolists.core.domain.ExportRepository
import io.alexis900.neolists.core.domain.ExportSnapshot
import io.alexis900.neolists.core.sync.SyncScheduler
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ExportRepositoryImpl @Inject constructor(
    private val exportDao: ExportDao,
    private val db: NeoListDatabase,
    private val sessionStore: SessionStore,
    private val syncScheduler: SyncScheduler
) : ExportRepository {
    override suspend fun restore(json: String): Result<BackupRestore> = runCatching {
        val userId = sessionStore.getStoredSession()?.userId ?: error("No session")
        val result = restoreBackup(db, userId, json)
        if (result.imported > 0) syncScheduler.enqueueImmediateSync()
        result
    }

    override suspend fun export(format: ExportFormat): ExportDocument {
        val snapshot = ExportSnapshot(
            generatedAtMillis = System.currentTimeMillis(),
            workspaces = exportDao.workspaces().map { it.toDomain() },
            members = exportDao.members().map { it.toDomain() },
            tasks = exportDao.tasks().map { it.toDomain() },
            lists = exportDao.lists().map { it.toDomain() },
            listItems = exportDao.listItems().map { it.toDomain() },
            labels = exportDao.labels().map { it.toDomain() },
            habits = exportDao.habits().map { it.toDomain() },
            habitCategories = exportDao.habitCategories().map { it.toDomain() },
            habitCompletions = exportDao.habitCompletions().map { it.toDomain() }
        )
        val stamp = FILE_STAMP.format(Instant.ofEpochMilli(snapshot.generatedAtMillis))
        return when (format) {
            ExportFormat.JSON -> ExportDocument(
                fileName = "neolist-$stamp.json",
                mimeType = "application/json",
                content = ExportFormatter.toJson(snapshot)
            )
            ExportFormat.MARKDOWN -> ExportDocument(
                fileName = "neolist-$stamp.md",
                mimeType = "text/markdown",
                content = ExportFormatter.toMarkdown(snapshot)
            )
        }
    }

    private companion object {
        val FILE_STAMP: DateTimeFormatter = DateTimeFormatter
            .ofPattern("yyyyMMdd-HHmm")
            .withZone(ZoneOffset.UTC)
    }
}
