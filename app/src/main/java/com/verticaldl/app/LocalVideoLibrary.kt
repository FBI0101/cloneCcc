package com.verticaldl.app

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Categorias locais da tela Meus vídeos. */
enum class VideoCategory(val label: String) {
    DOWNLOADED("Baixados"),
    EXPORTED("Exportados"),
    CLIPS("Clipes"),
}

data class LocalVideo(val file: File, val title: String, val savedAt: Long, val detail: String)

object LocalVideoLibrary {
    private val supportedExtensions = setOf("mp4", "m4v", "mov", "webm", "mkv")

    fun list(ctx: Context, category: VideoCategory): List<LocalVideo> = when (category) {
        VideoCategory.DOWNLOADED -> {
            val roots = listOf(
                File(ctx.filesDir, "VerticalDL/downloads"),
                File(ctx.cacheDir, "dl"), // Compatibilidade com downloads feitos por versões antigas.
            )
            roots.flatMap { root -> root.walkTopDown().filter(::isVideo).map { file ->
                val sidecar = File(file.parentFile, "video.info.json")
                val title = runCatching { JSONObject(sidecar.readText()).optString("title") }
                    .getOrNull().orEmpty().ifBlank {
                        file.nameWithoutExtension.takeUnless { it.equals("video", true) }
                            ?: file.parentFile?.name.orEmpty()
                    }
                LocalVideo(file, title, file.lastModified(), "Download · ${sizeText(file)}")
            }.toList() }.distinctBy { it.file.absolutePath }.sortedByDescending { it.savedAt }
        }
        VideoCategory.EXPORTED -> File(ctx.filesDir, "VerticalDL/exports").walkTopDown()
            .filter(::isVideo)
            .map { file ->
                val sidecar = File(file.parentFile, "video.title")
                val title = runCatching { sidecar.readText().trim() }.getOrNull().orEmpty()
                    .ifBlank { file.nameWithoutExtension.removePrefix("VerticalDL_") }
                LocalVideo(file, title, file.lastModified(), "Exportado · ${sizeText(file)}")
            }.toList().sortedByDescending { it.savedAt }
        VideoCategory.CLIPS -> ClipLibrary.list(ctx).map { clip ->
            LocalVideo(clip.file, "${clip.title} · clipe ${clip.part}", clip.savedAt, "Clipe · ${sizeText(clip.file)}")
        }
    }

    private fun isVideo(file: File): Boolean = file.isFile && file.length() > 0L &&
        file.extension.lowercase() in supportedExtensions &&
        !file.name.endsWith(".part", ignoreCase = true) && !file.name.startsWith(".")

    private fun sizeText(file: File): String = if (file.length() < 1024L * 1024L) {
        "${(file.length() / 1024).coerceAtLeast(1)} KB"
    } else "${file.length() / 1024 / 1024} MB"
}
