package com.claude.remote.features.chat

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.claude.remote.core.hub.HubClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FileUploadManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val hub: HubClient
) {
    /** Stream [uri] to the Mac running [session]; returns the file's path there. */
    suspend fun upload(uri: Uri, session: String): String {
        val name = withContext(Dispatchers.IO) { fileName(uri) }
        val type = context.contentResolver.getType(uri)?.toMediaTypeOrNull()
        return hub.upload(session, name, object : RequestBody() {
            override fun contentType(): MediaType? = type
            override fun writeTo(sink: BufferedSink) {
                val stream = context.contentResolver.openInputStream(uri)
                    ?: throw IOException("Cannot open the file")
                stream.source().use { sink.writeAll(it) }
            }
        })
    }

    private fun fileName(uri: Uri): String =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "attachment"
}
