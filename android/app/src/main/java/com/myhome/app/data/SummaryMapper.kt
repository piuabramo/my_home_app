package com.myhome.app.data

import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Converte GET /api/summary di my_home_server nei valori mostrati da app, widget e auto,
 * applicando le regole di my_home_server/API.md.
 */
object SummaryMapper {
    const val V_LOW = 207.0
    const val V_HIGH = 253.0
    /** Oltre questo ritardo lo Shelly (1 lettura/s) non sta rispondendo. */
    const val SHELLY_STALE_S = 15
    /** Oltre questo ritardo l'inverter (5 s di giorno, 30 s di notte) non sta rispondendo. */
    const val INVERTER_STALE_S = 120
    const val STATUS_NIGHT = -1
    const val GATE_ACTION = "gate"

    private const val GRID = "Rete elettrica"
    private const val PV = "Fotovoltaico"

    fun toDashboard(s: Summary, zone: ZoneId = ZoneId.systemDefault()): Dashboard =
        Dashboard(server_time = s.ts.toDouble(), sensors = voltage(s) + ftv(s), actions = gate(s, zone))

    /** Il pulsante compare solo se il server ha la sezione cancello. Serve sempre una conferma. */
    private fun gate(s: Summary, zone: ZoneId): List<Action> {
        val g = s.gate ?: return emptyList()
        val parts = mutableListOf<String>()
        when {
            g.error != null -> parts += "Cancello: ${g.error}"
            g.simulated != false -> parts += "SIMULAZIONE: relè non collegato"
        }
        g.last?.ts?.let { ts ->
            val who = g.last.client ?: g.last.user
            parts += "Ultima apertura ${whenText(ts, s.ts, zone)}" + (who?.let { " ($it)" } ?: "")
        }
        return listOf(
            Action(
                id = GATE_ACTION, name = "Apri cancello", group = "Accessi", icon = "gate", confirm = true,
                note = parts.joinToString(" · ").ifEmpty { null },
                warning = g.error != null || g.simulated != false,
            )
        )
    }

    private fun whenText(ts: Long, now: Long, zone: ZoneId): String {
        val t = Instant.ofEpochSecond(ts).atZone(zone)
        val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
        val time = t.format(DateTimeFormatter.ofPattern("HH:mm"))
        return when (t.toLocalDate()) {
            today -> "alle $time"
            today.minusDays(1) -> "ieri alle $time"
            else -> "il " + t.format(DateTimeFormatter.ofPattern("dd/MM")) + " alle $time"
        }
    }

    private fun voltage(s: Summary): List<Sensor> {
        val v = s.voltage
        val sectionError = when {
            v == null -> "Nessun dato dallo Shelly"
            v.error != null -> v.error
            v.ts != null && s.ts - v.ts > SHELLY_STALE_S -> "Lo Shelly non risponde"
            else -> null
        }
        val ts = v?.ts?.toDouble()
        val volt = v?.voltage
        val voltError = sectionError ?: volt?.takeIf { it < V_LOW || it > V_HIGH }
            ?.let { "Fuori norma (${V_LOW.toInt()}–${V_HIGH.toInt()} V)" }
        return listOf(
            Sensor("voltage", "Tensione di rete", GRID, "bolt", "V", num(volt, 1), ts, voltError),
            Sensor("freq", "Frequenza", GRID, "bolt", "Hz", num(v?.freq, 2), ts, sectionError),
            Sensor("apower", "Potenza linea Shelly", GRID, "bolt", "W", num(v?.apower, 0), ts, sectionError),
        )
    }

    private fun ftv(s: Summary): List<Sensor> {
        val f = s.ftv
        val last = f?.last
        val night = last?.status == STATUS_NIGHT
        val sectionError = when {
            f == null -> "Nessun dato dall'inverter"
            f.error != null -> f.error
            last == null -> "Nessuna lettura dall'inverter"
            !night && last.ts != null && s.ts - last.ts > INVERTER_STALE_S -> "L'inverter non risponde"
            else -> null
        }
        val ts = last?.ts?.toDouble()
        // Di notte l'inverter è spento: nessuna potenza, ma è normale
        val pacKw = (last?.pac ?: if (night) 0.0 else null)?.div(1000)
        val statusError = sectionError
            ?: last?.err?.takeIf { it != 0 }?.let { "Errore inverter, codice $it" }
        return listOf(
            Sensor("pv_power", "Produzione attuale", PV, "sun", "kW", num(pacKw, 2), ts, sectionError),
            Sensor("pv_status", "Stato inverter", PV, "sun", "",
                   last?.status_txt?.let(::JsonPrimitive), ts, statusError),
            Sensor("pv_today", "Prodotta oggi", PV, "sun", "kWh",
                   num(f?.today_wh?.div(1000), 1), s.ts.toDouble(), f?.error),
        )
    }

    /** Arrotonda: il server manda float a precisione piena (es. 253.00000000000003). */
    private fun num(x: Double?, decimals: Int): JsonPrimitive? {
        if (x == null || x.isNaN()) return null
        val p = 10.0.pow(decimals)
        return JsonPrimitive((x * p).roundToLong() / p)
    }
}
