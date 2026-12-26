package com.jarvis.assistant.wake

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

class VoskModelManager(
    private val context: Context,
    private val httpClient: OkHttpClient
) {
    private val modelsRoot: File
        get() = File(context.filesDir, "vosk-models")

    val modelDir: File
        get() = File(modelsRoot, MODEL_FOLDER_NAME)

    fun isModelReady(): Boolean {
        val dir = modelDir
        return dir.exists() && File(dir, "am/final.mdl").exists()
    }

    suspend fun downloadAndInstallModel(
        onProgress: (Float, String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (isModelReady()) {
                onProgress(1f, "Vosk offline model already installed.")
                return@runCatching modelDir
            }

            modelsRoot.mkdirs()
            val zipFile = File(context.cacheDir, "$MODEL_FOLDER_NAME.zip")
            onProgress(0.02f, "Connecting to Vosk model mirror...")

            val request = Request.Builder().url(MODEL_ZIP_URL).build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Model download failed (HTTP ${response.code}).")
                }
                val body = response.body ?: error("Empty download response.")
                val totalBytes = body.contentLength().coerceAtLeast(1L)
                body.byteStream().use { input ->
                    FileOutputStream(zipFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        var copied = 0L
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            output.write(buf, 0, read)
                            copied += read
                            val pct = (copied.toFloat() / totalBytes.toFloat()).coerceIn(0f, 0.85f)
                            onProgress(pct, "Downloading Vosk model (${copied / (1024 * 1024)} MB)...")
                        }
                    }
                }
            }

            onProgress(0.88f, "Extracting offline acoustic model...")
            val canonicalRoot = modelsRoot.canonicalPath
            ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zis ->
                val buffer = ByteArray(16 * 1024)
                var entry = zis.nextEntry
                while (entry != null) {
                    val outFile = File(modelsRoot, entry.name)
                    val canonicalOut = outFile.canonicalPath
                    if (!canonicalOut.startsWith(canonicalRoot + File.separator)) {
                        throw SecurityException("Invalid archive entry path")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                val len = zis.read(buffer)
                                if (len < 0) break
                                fos.write(buffer, 0, len)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            zipFile.delete()

            if (!isModelReady()) {
                error("Extracted model is incomplete. Please retry.")
            }
            onProgress(1f, "Vosk offline wake-word model ready.")
            modelDir
        }
    }

    fun deleteModel(): Boolean {
        return modelDir.deleteRecursively()
    }

    companion object {
        const val MODEL_FOLDER_NAME = "vosk-model-small-en-us-0.15"
        const val MODEL_ZIP_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
    }
}
