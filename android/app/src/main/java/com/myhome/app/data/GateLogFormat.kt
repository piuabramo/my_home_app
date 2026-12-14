package com.myhome.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Testi della cronologia del cancello (GET /api/gate/log), separati dalla UI per poterli testare. */
object GateLogFormat {
    private val italian: Locale = Locale.ITALIAN
    private val dayFmt = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", italian)
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss", italian)

    enum class Kind { OK, WARNING, ERROR, REFUSED }

    fun kind(e: GateLast): Kind = when (e.result) {
        "ok" -> if (e.detail.isNullOrBlank()) Kind.OK else Kind.WARNING
        "busy", "cooldown" -> Kind.REFUSED
        else -> Kind.ERROR
    }

    fun outcome(e: GateLast): String {
        val base = when (e.result) {
            "ok" -> "Aperto"
            "busy" -> "Rifiutato: impulso già in corso"
            "cooldown" -> "Rifiutato: troppo presto dopo l'apertura precedente"
            "error" -> "Errore"
            null -> "Esito sconosciuto"
            else -> e.result
        }
        return if (e.simulated == 1) "$base (simulato)" else base
    }

    fun user(e: GateLast): String = e.user?.takeIf { it.isNotBlank() } ?: "utente sconosciuto"

    /** Da dove è partito il comando: nome del token (telefono…) o browser. */
    fun source(e: GateLast): String? = when (e.via) {
        "session" -> "browser"
        else -> e.client?.takeIf { it.isNotBlank() }
    }

    fun date(ts: Long, zone: ZoneId): LocalDate = Instant.ofEpochSecond(ts).atZone(zone).toLocalDate()

    fun time(ts: Long, zone: ZoneId): String = Instant.ofEpochSecond(ts).atZone(zone).format(timeFmt)

    fun dayHeader(day: LocalDate, today: LocalDate): String = when (day) {
        today -> "Oggi"
        today.minusDays(1) -> "Ieri"
        else -> day.format(dayFmt).replaceFirstChar { it.titlecase(italian) }
    }
}
