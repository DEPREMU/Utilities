package com.package.name.nativefunctions

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.package.name.common.Logger as Log
import java.io.File
import java.net.URI
import java.util.Locale

data class ResolvedFileMetadata(
    val scheme: String,
    val fileName: String?,
    val mimeType: String?,
)

class FileOperationsHelper {
    fun getFileMetadata(context: Context, uriString: String): ResolvedFileMetadata {
        val uri = Uri.parse(uriString)
        val scheme = uri.scheme
        if (scheme != "content" && scheme != "file") {
            throw IllegalArgumentException("Unsupported URI scheme: $scheme")
        }

        var fileName: String? = null
        var mimeType: String? = null

        if (scheme == "content") {
            mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            try {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0 && !cursor.isNull(index)) {
                            fileName = cursor.getString(index)
                                ?.substringAfterLast('/')
                                ?.takeIf { it.isNotBlank() }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not query content metadata", e)
            }
        } else {
            fileName = uri.path
                ?.let { File(it).name }
                ?.takeIf { it.isNotBlank() }
            mimeType = mimeTypeFromFileName(fileName)
        }

        if (mimeType.isNullOrBlank()) {
            mimeType = mimeTypeFromFileName(fileName)
        }

        return ResolvedFileMetadata(
            scheme = scheme,
            fileName = fileName,
            mimeType = mimeType,
        )
    }

    fun installPackage(
        context: Context,
        filePath: String,
        startActivity: (Intent) -> Boolean,
    ): Boolean {
        val file = File(cleanFilePath(filePath))
        if (!file.exists() || !file.isFile) {
            throw IllegalArgumentException("Package file not found at path: $filePath")
        }

        val authority = "${context.packageName}.provider"
        val contentUri = FileProvider.getUriForFile(context, authority, file)

        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return startActivity(installIntent)
    }

    fun moveToDownloadsAndGetUri(context: Context, sourcePath: String): Pair<File, Uri> {
        val sourceFile = File(cleanFilePath(sourcePath))
        if (!sourceFile.exists() || !sourceFile.isFile) {
            throw IllegalArgumentException("Source file not found at path: $sourcePath")
        }

        @Suppress("DEPRECATION")
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!downloadsDir.exists()) {
            downloadsDir.mkdirs()
        }

        val targetFile = resolveUniqueTargetFile(downloadsDir, sourceFile.name)
        val moved = sourceFile.renameTo(targetFile)
        val finalFile = if (moved) {
            targetFile
        } else {
            sourceFile.copyTo(targetFile, overwrite = true)
            deleteFileQuietly(sourceFile)
            targetFile
        }

        val authority = "${context.packageName}.provider"
        val contentUri = FileProvider.getUriForFile(context, authority, finalFile)
        return finalFile to contentUri
    }

    fun buildViewDownloadIntents(context: Context, contentUri: Uri): List<Intent> {
        @Suppress("DEPRECATION")
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val authority = "${context.packageName}.provider"

        val downloadIntent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val downloadChooser = Intent.createChooser(downloadIntent, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val downloadsDocUri = Uri.parse(DOWNLOADS_DOCUMENT_URI)
        val docIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(downloadsDocUri, "vnd.android.document/root")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val docChooser = Intent.createChooser(docIntent, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val dirUri = FileProvider.getUriForFile(context, authority, downloadsDir)
        val dirIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(dirUri, "vnd.android.document/directory")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val dirChooser = Intent.createChooser(dirIntent, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val fileIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "*/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val fileChooser = Intent.createChooser(fileIntent, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return listOf(
            downloadChooser,
            downloadIntent,
            docChooser,
            docIntent,
            dirChooser,
            dirIntent,
            fileChooser,
            fileIntent,
        )
    }

    fun deleteFileQuietly(file: File) {
        try {
            if (file.exists()) {
                file.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not delete file: ${file.absolutePath}", e)
        }
    }

    private fun mimeTypeFromFileName(fileName: String?): String? {
        val extension = fileName
            ?.substringAfterLast('.', "")
            ?.takeIf { it.isNotBlank() }
            ?: return null

        return MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(extension.lowercase(Locale.ROOT))
    }

    companion object {
        private const val TAG = "FileOperationsHelper"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val DOWNLOADS_DOCUMENT_URI =
            "content://com.android.externalstorage.documents/document/primary%3ADownload"

        fun cleanFilePath(path: String): String {
            if (!path.startsWith("file://")) {
                return path
            }
            return runCatching { URI(path).path }.getOrNull() ?: path.removePrefix("file://")
        }

        fun resolveUniqueTargetFile(directory: File, fileName: String): File {
            var candidate = File(directory, fileName)
            if (!candidate.exists()) {
                return candidate
            }

            val dotIndex = fileName.lastIndexOf('.')
            val hasExtension = dotIndex > 0 && dotIndex < fileName.length - 1
            val baseName = if (hasExtension) fileName.substring(0, dotIndex) else fileName
            val suffix = if (hasExtension) fileName.substring(dotIndex) else ""

            var counter = 1
            while (candidate.exists()) {
                candidate = File(directory, "$baseName ($counter)$suffix")
                counter++
            }
            return candidate
        }
    }
}
