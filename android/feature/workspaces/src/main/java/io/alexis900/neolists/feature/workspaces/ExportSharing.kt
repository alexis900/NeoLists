package io.alexis900.neolists.feature.workspaces

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import io.alexis900.neolists.core.domain.ExportDocument
import java.io.File

/**
 * Writes the export to the cache and hands it to the share sheet, so the user
 * decides where it goes (files, mail, cloud) without extra permissions.
 */
internal fun shareExport(context: Context, document: ExportDocument) {
    val directory = File(context.cacheDir, EXPORT_DIRECTORY).apply { mkdirs() }
    // Drop previous exports; they hold a full copy of personal data.
    directory.listFiles()?.forEach { it.delete() }
    val file = File(directory, document.fileName)
    file.writeText(document.content)

    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val share = Intent(Intent.ACTION_SEND).apply {
        type = document.mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(
        Intent.createChooser(share, context.getString(R.string.settings_export_share))
    )
}

private const val EXPORT_DIRECTORY = "exports"
