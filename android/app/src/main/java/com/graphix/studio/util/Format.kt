package com.graphix.studio.util

import android.content.Context
import androidx.core.os.ConfigurationCompat
import java.text.NumberFormat
import java.util.Locale

/** Number formatting that follows the UI language (Persian digits ۰–۹ in Persian). */
object Fmt {
    @Volatile var persianDigits: Boolean = true

    fun locale(context: Context): Locale = ConfigurationCompat.getLocales(context.resources.configuration)[0] ?: Locale.getDefault()

    fun isPersian(context: Context) = locale(context).language == "fa"

    fun int(context: Context, v: Long): String {
        val l = locale(context)
        val s = NumberFormat.getIntegerInstance(l).format(v)
        return if (l.language == "fa" && persianDigits) toPersianDigits(s) else toLatinDigits(s)
    }

    fun int(context: Context, v: Int) = int(context, v.toLong())

    fun dec(context: Context, v: Double, digits: Int = 1): String {
        val l = locale(context)
        val nf = NumberFormat.getNumberInstance(l).apply { maximumFractionDigits = digits; minimumFractionDigits = 0 }
        val s = nf.format(v)
        return if (l.language == "fa" && persianDigits) toPersianDigits(s) else toLatinDigits(s)
    }

    fun percent(context: Context, fraction: Double) = int(context, Math.round(fraction * 100)) + (if (isPersian(context)) "٪" else "%")

    fun toPersianDigits(s: String): String = buildString(s.length) {
        for (c in s) append(
            when (c) {
                in '0'..'9' -> '۰' + (c - '0')
                in '٠'..'٩' -> '۰' + (c - '٠')
                ',' -> '٬'
                '.' -> '٫'
                else -> c
            },
        )
    }

    fun toLatinDigits(s: String): String = buildString(s.length) {
        for (c in s) append(
            when (c) {
                in '۰'..'۹' -> '0' + (c - '۰')
                in '٠'..'٩' -> '0' + (c - '٠')
                '٬' -> ','
                '٫' -> '.'
                else -> c
            },
        )
    }

    /** Parse user input in either digit set. */
    fun parseInt(s: String): Int? = toLatinDigits(s).filter { it.isDigit() || it == '-' }.toIntOrNull()
    fun parseDouble(s: String): Double? = toLatinDigits(s).replace(',', '.').filter { it.isDigit() || it == '-' || it == '.' }.toDoubleOrNull()

    /** Wrap left-to-right runs (file names, numbers with units) so they display correctly in RTL text. */
    fun ltr(s: String) = "\u2066$s\u2069"

    fun bytes(context: Context, b: Long): String = when {
        b >= 1L shl 30 -> dec(context, b / 1073741824.0, 1) + " GB"
        b >= 1L shl 20 -> dec(context, b / 1048576.0, 1) + " MB"
        else -> dec(context, b / 1024.0, 0) + " KB"
    }
}
