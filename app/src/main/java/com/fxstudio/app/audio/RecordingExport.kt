package com.fxstudio.app.audio

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/** Android side of the DJ recordings: folder, share sheet and copy to the phone's Music folder. */
object RecordingExport {
    /** App-specific music folder (no permission; removed with the app), or internal storage as fallback. */
    fun dir(context: Context): File =
        context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)?.let { File(it, "DJ") } ?: File(context.filesDir, "dj_recordings")

    fun shareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).setType("audio/wav").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, "Compartilhar mixagem").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Copies the file to Music/FX Studio (MediaStore, Android 10+: no permission needed). */
    fun saveToMusic(context: Context, file: File): Result<Uri> = runCatching {
        check(Build.VERSION.SDK_INT >= 29) { "Android 10 ou superior necessário" }
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/FX Studio")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: error("MediaStore recusou o arquivo")
        try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out, 1 shl 16) } } ?: error("sem acesso")
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
        uri
    }
}
