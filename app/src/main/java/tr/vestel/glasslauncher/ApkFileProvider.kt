package tr.vestel.glasslauncher

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Zero-dependency ContentProvider that securely serves the downloaded in-app update APK
 * to Android TV's system PackageInstaller via content:// URI.
 */
class ApkFileProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "tr.vestel.glasslauncher.apkprovider"
        const val UPDATE_FILENAME = "camtv_update.apk"

        fun getUpdateUri(): Uri = Uri.parse("content://$AUTHORITY/$UPDATE_FILENAME")
    }

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"

    private fun resolveApkFile(ctx: android.content.Context): File {
        val f = File(ctx.filesDir, UPDATE_FILENAME)
        if (f.exists() && f.canRead()) return f
        return File(ctx.cacheDir, UPDATE_FILENAME)
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context ?: throw FileNotFoundException("Context unavailable")
        val file = resolveApkFile(ctx)
        if (!file.exists() || !file.canRead()) {
            throw FileNotFoundException("Update APK not found")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val file = context?.let { resolveApkFile(it) }
        val row = Array<Any?>(cols.size) { i ->
            when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> UPDATE_FILENAME
                OpenableColumns.SIZE -> file?.length() ?: 0L
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
