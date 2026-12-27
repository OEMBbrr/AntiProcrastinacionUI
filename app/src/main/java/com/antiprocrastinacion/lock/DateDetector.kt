package com.antiprocrastinacion.lock

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * NOTAS → PLANIFICADOR: detección de fechas estilo iPhone (paridad con la
 * extensión de Chrome). Reconoce: hoy / mañana / pasado mañana, días de
 * semana, fechas escritas ("15 de agosto", "agosto 15"), numéricas
 * (15/8, 15-8-26) y horas ("a las 3", "3pm", "15:30", "de la tarde/noche").
 */
data class DetectedDate(
    val iso: String,
    val time: String,
    val phrase: String
)

/** Fecha detectada con posición en el texto original (para links clicables). */
data class DetectedDateSpan(
    val iso: String,
    val time: String,
    val phrase: String,
    val start: Int,
    val end: Int
)

object DateDetector {

    private val MESES = mapOf(
        "enero" to 0, "febrero" to 1, "marzo" to 2, "abril" to 3, "mayo" to 4,
        "junio" to 5, "julio" to 6, "agosto" to 7, "septiembre" to 8,
        "setiembre" to 8, "octubre" to 9, "noviembre" to 10, "diciembre" to 11
    )

    private val DIAS = mapOf(
        "domingo" to 0, "lunes" to 1, "martes" to 2, "miércoles" to 3,
        "miercoles" to 3, "jueves" to 4, "viernes" to 5, "sábado" to 6, "sabado" to 6
    )

    private val RE_ESCRITA_NUM = Regex("""(\d{1,2})\s+de\s+([a-záéíóúñ]+)(?:\s+(?:de\s+)?(\d{4}))?""")
    private val RE_ESCRITA_MES = Regex("""([a-záéíóúñ]+)\s+(\d{1,2})""")
    private val RE_NUMERICA = Regex("""\b(\d{1,2})[/-](\d{1,2})(?:[/-](\d{2,4}))?\b""")
    private val RE_DIA = Regex("""\b(lunes|martes|mi[eé]rcoles|jueves|viernes|s[aá]bado|domingo)\b""")
    private val RE_PASADO_MANANA = Regex("""pasado\s+mañana|pasado\s+manana""")
    private val RE_MANANA = Regex("""\bmañana\b|\bmanana\b""")
    private val RE_HOY = Regex("""\bhoy\b""")
    private val RE_HORA_A_LAS = Regex(
        """a\s*las?\s+(\d{1,2})(?::(\d{2}))?(?:\s*(am|pm|hrs?))?(?:\s*de\s+la\s+(mañana|manana|tarde|noche))?""",
        RegexOption.IGNORE_CASE
    )
    private val RE_HORA_COLON = Regex("""\b(\d{1,2}):(\d{2})\b""")
    private val RE_HORA_AMPM = Regex("""\b(\d{1,2})\s*(am|pm)\b""", RegexOption.IGNORE_CASE)
    private val RE_HORA_TARDE = Regex("""de\s+la\s+(mañana|manana|tarde|noche)""", RegexOption.IGNORE_CASE)

    fun detect(rawText: String?): DetectedDate? {
        return detectAll(rawText).firstOrNull()?.let { DetectedDate(it.iso, it.time, it.phrase) }
    }

    /**
     * Detecta TODAS las fechas del texto (no solapadas, por orden de aparición).
     * Paridad con detectAllDatesInText de la extensión.
     */
    fun detectAll(rawText: String?): List<DetectedDateSpan> {
        if (rawText.isNullOrBlank()) return emptyList()
        val texto = rawText.lowercase()
        val now = Calendar.getInstance()
        data class Cand(val start: Int, val end: Int, val mk: () -> Calendar)
        val candidates = mutableListOf<Cand>()

        // 1a) "15 de agosto [2026]"
        RE_ESCRITA_NUM.findAll(texto).forEach { r ->
            val dia = r.groupValues[1].toIntOrNull()
            val mes = MESES[r.groupValues[2]]
            if (dia != null && mes != null && dia in 1..31) {
                val yearStr = r.groupValues[3]
                candidates.add(Cand(r.range.first, r.range.last + 1) {
                    Calendar.getInstance().apply {
                        clear()
                        set(if (yearStr.isNotEmpty()) yearStr.toInt() else now.get(Calendar.YEAR), mes, dia, 12, 0, 0)
                    }
                })
            }
        }
        // 1b) "agosto 15"
        RE_ESCRITA_MES.findAll(texto).forEach { r ->
            val mes = MESES[r.groupValues[1]]
            val dia = r.groupValues[2].toIntOrNull()
            if (mes != null && dia != null && dia in 1..31) {
                candidates.add(Cand(r.range.first, r.range.last + 1) {
                    Calendar.getInstance().apply {
                        clear(); set(now.get(Calendar.YEAR), mes, dia, 12, 0, 0)
                    }
                })
            }
        }
        // 2) Numérica 15/8 o 15-8[-2026]
        RE_NUMERICA.findAll(texto).forEach { r ->
            val dia = r.groupValues[1].toIntOrNull()
            val mes = r.groupValues[2].toIntOrNull()?.minus(1)
            if (dia != null && mes != null && dia in 1..31 && mes in 0..11) {
                var year = now.get(Calendar.YEAR)
                val yearStr = r.groupValues[3]
                if (yearStr.isNotEmpty()) {
                    year = yearStr.toInt()
                    if (year < 100) year += 2000
                }
                candidates.add(Cand(r.range.first, r.range.last + 1) {
                    Calendar.getInstance().apply { clear(); set(year, mes, dia, 12, 0, 0) }
                })
            }
        }
        // 3) Día de semana
        RE_DIA.findAll(texto).forEach { r ->
            val target = DIAS[r.groupValues[1]] ?: -1
            if (target >= 0) {
                candidates.add(Cand(r.range.first, r.range.last + 1) {
                    Calendar.getInstance().apply {
                        clear()
                        timeInMillis = System.currentTimeMillis()
                        set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                        val jsHoy = get(Calendar.DAY_OF_WEEK) - 1
                        add(Calendar.DAY_OF_YEAR, (target - jsHoy + 7) % 7)
                    }
                })
            }
        }
        // 4) Relativos ("pasado mañana" antes que "mañana")
        (RE_PASADO_MANANA.findAll(texto).map { it to 2 } +
            RE_MANANA.findAll(texto).map { it to 1 } +
            RE_HOY.findAll(texto).map { it to 0 }).forEach { (r, offset) ->
            candidates.add(Cand(r.range.first, r.range.last + 1) {
                Calendar.getInstance().apply {
                    clear()
                    timeInMillis = System.currentTimeMillis()
                    set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                    add(Calendar.DAY_OF_YEAR, offset)
                }
            })
        }

        // Ordenar por posición; en empate gana el más largo; descartar solapamientos
        val picked = mutableListOf<Cand>()
        var lastEnd = -1
        candidates.sortedWith(compareBy({ it.start }, { -(it.end - it.start) })).forEach { c ->
            if (c.start < lastEnd) return@forEach
            picked.add(c)
            lastEnd = c.end
        }

        return picked.mapNotNull { c ->
            val fecha = c.mk()
            val iso = "%04d-%02d-%02d".format(
                Locale.US,
                fecha.get(Calendar.YEAR), fecha.get(Calendar.MONTH) + 1, fecha.get(Calendar.DAY_OF_MONTH)
            )
            // Hora SOLO si aparece justo después de esta fecha (±60 chars)
            val ventana = texto.substring(c.end.coerceAtMost(texto.length), (c.end + 60).coerceAtMost(texto.length))
            val hora = parseHoraEn(ventana)
            DetectedDateSpan(iso, hora, extraerFrase(rawText, c.start, c.end - c.start), c.start, c.end)
        }
    }

    /** Hora dentro de una ventana de texto (no escanea todo el texto). */
    private fun parseHoraEn(texto: String): String {
        val m = RE_HORA_A_LAS.find(texto)
            ?: RE_HORA_COLON.find(texto)
            ?: RE_HORA_AMPM.find(texto)
            ?: return ""
        val h0 = m.groupValues[1].toIntOrNull() ?: return ""
        val minStr = m.groupValues[2]
        val min = if (minStr.length == 2 && minStr.all { it.isDigit() }) minStr.toInt() else 0
        if (h0 !in 0..23 || min !in 0..59) return ""
        var h = h0
        val suf = ((m.groupValues[3] + " " + m.groupValues[4]).lowercase() + " " +
            (RE_HORA_TARDE.find(texto)?.groupValues?.get(1) ?: ""))
        if ((suf.contains("pm") || suf.contains("tarde") || suf.contains("noche")) && h < 12) h += 12
        if ((suf.contains("mañana") || suf.contains("manana")) && h == 12) h = 0
        return "%02d:%02d".format(Locale.US, h, min)
    }

    private fun parseHora(texto: String): String {
        val m = RE_HORA_A_LAS.find(texto)
            ?: RE_HORA_COLON.find(texto)
            ?: RE_HORA_AMPM.find(texto)
            ?: return ""
        val h0 = m.groupValues[1].toIntOrNull() ?: return ""
        val minStr = m.groupValues[2]
        val min = if (minStr.length == 2 && minStr.all { it.isDigit() }) minStr.toInt() else 0
        if (h0 !in 0..23 || min !in 0..59) return ""
        var h = h0
        val suf = (m.groupValues[3] + " " + m.groupValues[4] + " " +
            (RE_HORA_TARDE.find(texto)?.groupValues?.get(1) ?: "")).lowercase()
        if ((suf.contains("pm") || suf.contains("tarde") || suf.contains("noche")) && h < 12) h += 12
        if ((suf.contains("mañana") || suf.contains("manana")) && h == 12) h = 0
        return "%02d:%02d".format(Locale.US, h, min)
    }

    private fun extraerFrase(origen: String, idx: Int, len: Int): String {
        val antes = origen.lastIndexOf('\n', idx).coerceAtLeast(-1)
        var fin = origen.indexOf('\n', idx + len)
        if (fin == -1) fin = minOf(origen.length, idx + len + 160)
        return origen.substring(antes + 1, fin).trim().take(220)
    }

    fun formatPretty(iso: String): String {
        return try {
            val parts = iso.split("-")
            val cal = Calendar.getInstance().apply { clear(); set(parts[0].toInt(), parts[1].toInt() - 1, parts[2].toInt(), 12, 0, 0) }
            val s = SimpleDateFormat("EEE d MMM", Locale.forLanguageTag("es")).format(Date(cal.timeInMillis))
            s.replaceFirstChar { it.uppercase(Locale.forLanguageTag("es")) }
        } catch (e: Exception) {
            iso
        }
    }
}
