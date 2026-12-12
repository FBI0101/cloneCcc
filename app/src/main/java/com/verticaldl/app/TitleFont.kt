package com.verticaldl.app

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat

/** Opções de tipografia disponíveis para o título do vídeo. */
enum class TitleFont(val label: String) {
    PADRAO("Padrão"),
    CONDENSADA("Condensada"),
    SERIFADA("Serifada"),
    MONOESPACADA("Monoespaçada"),
    BEBAS_NEUE("Bebas Neue");

    fun resolve(context: Context): Typeface = when (this) {
        PADRAO -> Typeface.create("sans-serif", Typeface.BOLD)
        CONDENSADA -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
        SERIFADA -> Typeface.create("serif", Typeface.BOLD)
        MONOESPACADA -> Typeface.create("monospace", Typeface.BOLD)
        BEBAS_NEUE -> ResourcesCompat.getFont(context, R.font.bebas_neue_regular)
            ?: Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }

    companion object {
        fun fromName(value: String?): TitleFont = entries.firstOrNull { it.name == value } ?: PADRAO
    }
}
