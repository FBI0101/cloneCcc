package com.verticaldl.app

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Configurações reutilizáveis do editor; o recorte livre guarda coordenadas normalizadas. */
data class EditorTemplate(
    val id: String = "",
    val name: String,
    val outputFormat: String,
    val cropPresetIndex: Int,
    val cropLeft: Float,
    val cropTop: Float,
    val cropRight: Float,
    val cropBottom: Float,
    val preset: String,
    val sharpness: Float,
    val brightnessSlider: Float,
    val saturationSlider: Float,
    val contrastSlider: Float,
    val resolution: String,
    val backgroundMode: String,
    val backgroundColor: Int,
    val photoFileName: String? = null,
    val titleText: String,
    val titleSize: Float,
    val textColor: Int,
    val titlePosX: Float,
    val titlePosY: Float,
    val titleFont: String = TitleFont.PADRAO.name,
)

/** Persistência offline dos templates e das imagens escolhidas como fundo. */
object EditorTemplateStore {
    private const val PREFS = "saved_editor_templates_v1"
    private const val KEY_TEMPLATES = "templates"
    private const val MAX_TEMPLATES = 100

    fun list(context: Context): List<EditorTemplate> = runCatching {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TEMPLATES, "[]") ?: "[]"
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            runCatching { fromJson(array.getJSONObject(index)) }.getOrNull()
        }.sortedBy { it.name.lowercase() }
    }.getOrDefault(emptyList())

    /** Copia a foto para o armazenamento privado antes de persistir os metadados. */
    fun save(
        context: Context,
        template: EditorTemplate,
        photoUri: Uri?,
        existingPhotoFile: File?,
    ): EditorTemplate {
        val current = list(context)
        check(current.size < MAX_TEMPLATES) { "Limite de $MAX_TEMPLATES templates atingido." }
        val id = UUID.randomUUID().toString()
        val photoName = if (template.backgroundMode == Fundo.IMAGEM.name) "$id.background" else null
        val saved = template.copy(id = id, photoFileName = photoName)
        val directory = directory(context)
        directory.mkdirs()

        try {
            if (photoName != null) {
                val destination = File(directory, photoName)
                val input = when {
                    photoUri != null -> context.contentResolver.openInputStream(photoUri)
                        ?: error("Não consegui ler a foto de fundo.")
                    existingPhotoFile?.isFile == true -> existingPhotoFile.inputStream()
                    else -> error("Escolha uma foto de fundo antes de salvar o template.")
                }
                input.use { source ->
                    destination.outputStream().use { target -> source.copyTo(target) }
                }
            }
            val array = JSONArray().apply {
                (current + saved).forEach { put(toJson(it)) }
            }
            val committed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_TEMPLATES, array.toString()).commit()
            check(committed) { "Não consegui gravar os templates." }
            return saved
        } catch (error: Exception) {
            photoName?.let { File(directory, it).delete() }
            throw error
        }
    }

    fun photoFile(context: Context, template: EditorTemplate): File? {
        val name = template.photoFileName ?: return null
        if (File(name).name != name) return null
        return File(directory(context), name).takeIf { it.isFile }
    }

    fun delete(context: Context, template: EditorTemplate) {
        val remaining = list(context).filterNot { it.id == template.id }
        val array = JSONArray().apply { remaining.forEach { put(toJson(it)) } }
        val committed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_TEMPLATES, array.toString()).commit()
        check(committed) { "Não consegui atualizar a lista de templates." }
        photoFile(context, template)?.delete()
    }

    private fun directory(context: Context) = File(context.filesDir, "VerticalDL/templates")

    private fun toJson(template: EditorTemplate) = JSONObject().apply {
        put("id", template.id)
        put("name", template.name)
        put("outputFormat", template.outputFormat)
        put("cropPresetIndex", template.cropPresetIndex)
        put("cropLeft", template.cropLeft.toDouble())
        put("cropTop", template.cropTop.toDouble())
        put("cropRight", template.cropRight.toDouble())
        put("cropBottom", template.cropBottom.toDouble())
        put("preset", template.preset)
        put("sharpness", template.sharpness.toDouble())
        put("brightnessSlider", template.brightnessSlider.toDouble())
        put("saturationSlider", template.saturationSlider.toDouble())
        put("contrastSlider", template.contrastSlider.toDouble())
        put("resolution", template.resolution)
        put("backgroundMode", template.backgroundMode)
        put("backgroundColor", template.backgroundColor)
        put("photoFileName", template.photoFileName)
        put("titleText", template.titleText)
        put("titleSize", template.titleSize.toDouble())
        put("textColor", template.textColor)
        put("titlePosX", template.titlePosX.toDouble())
        put("titlePosY", template.titlePosY.toDouble())
        put("titleFont", template.titleFont)
    }

    private fun fromJson(json: JSONObject) = EditorTemplate(
        id = json.optString("id"),
        name = json.optString("name").trim().take(40).ifBlank { "Meu template" },
        outputFormat = json.optString("outputFormat", OutputFormat.VERTICAL_9_16.name),
        cropPresetIndex = json.optInt("cropPresetIndex", 0),
        cropLeft = json.number("cropLeft", 0f),
        cropTop = json.number("cropTop", 0f),
        cropRight = json.number("cropRight", 1f),
        cropBottom = json.number("cropBottom", 1f),
        preset = json.optString("preset", Preset.ORIGINAL.name),
        sharpness = json.number("sharpness", 0f),
        brightnessSlider = json.number("brightnessSlider", 0f),
        saturationSlider = json.number("saturationSlider", 100f),
        contrastSlider = json.number("contrastSlider", 100f),
        resolution = json.optString("resolution", OutputResolution.RAPIDA_720.name),
        backgroundMode = json.optString("backgroundMode", Fundo.COR.name),
        backgroundColor = json.optInt("backgroundColor", android.graphics.Color.BLACK),
        photoFileName = json.optString("photoFileName").takeIf { it.isNotBlank() && it != "null" },
        titleText = json.optString("titleText"),
        titleSize = json.number("titleSize", 64f),
        textColor = json.optInt("textColor", android.graphics.Color.WHITE),
        titlePosX = json.number("titlePosX", 0.5f).coerceIn(0f, 1f),
        titlePosY = json.number("titlePosY", 0.06f).coerceIn(0f, 1f),
        titleFont = TitleFont.fromName(json.optString("titleFont")).name,
    )

    private fun JSONObject.number(key: String, fallback: Float): Float =
        if (has(key) && !isNull(key)) optDouble(key, fallback.toDouble()).toFloat() else fallback
}
