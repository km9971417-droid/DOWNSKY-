package com.example.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class LocalImageStorage(context: Context) {
    private val imageDir: File = File(context.applicationContext.filesDir, "generated_images").apply {
        if (!exists()) mkdirs()
    }

    suspend fun saveBitmap(bitmap: Bitmap): String = withContext(Dispatchers.IO) {
        val fileName = "lumina_${UUID.randomUUID()}.png"
        val outFile = File(imageDir, fileName)
        FileOutputStream(outFile).use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        }
        fileName
    }

    suspend fun loadBitmap(fileName: String): Bitmap? = withContext(Dispatchers.IO) {
        if (fileName.isBlank()) return@withContext null
        val file = File(imageDir, fileName)
        if (!file.exists()) return@withContext null
        BitmapFactory.decodeFile(file.absolutePath)
    }

    suspend fun deleteImages(fileNames: List<String>) = withContext(Dispatchers.IO) {
        fileNames.forEach { name ->
            if (name.isNotBlank()) {
                val file = File(imageDir, name)
                if (file.exists()) file.delete()
            }
        }
    }
}
