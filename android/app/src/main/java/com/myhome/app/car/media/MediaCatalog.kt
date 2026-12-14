package com.myhome.app.car.media

import androidx.annotation.DrawableRes
import com.myhome.app.R
import com.myhome.app.data.CachedDashboard
import com.myhome.app.data.iconRes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Contenuto mostrato da Android Auto come app "multimediale": cartelle (una per gruppo)
 * e voci. Logica pura, senza API Android, così è verificabile con i test JVM.
 */
data class BrowseItem(
    val id: String,
    val title: String,
    val subtitle: String?,
    @param:DrawableRes val icon: Int,
    /** true = cartella; false = voce che si può "toccare" (playFromMediaId). */
    val folder: Boolean,
    /** Illustrazione grande per il riquadro della griglia (al posto dell'icona). */
    @param:DrawableRes val art: Int? = null,
)

/** Stato da cui si costruisce l'elenco. */
data class CatalogState(
    val configured: Boolean,
    val authInvalid: Boolean,
    val cache: CachedDashboard?,
    val error: String?,
)

object MediaCatalog {
    const val ROOT = "root"
    const val ACTION_PREFIX = "a:"
    private const val INFO_PREFIX = "i:"

    /**
     * In auto solo i comandi (oggi "Apri cancello"), direttamente nella schermata principale:
     * tensione e fotovoltaico restano su app e widget. Altri cancelli definiti sul server
     * compaiono qui come voci in più, senza modifiche all'app.
     *
     * Toccare un comando non lo invia: apre la scheda "in riproduzione" con la richiesta di
     * conferma e il pulsante "Conferma" (vedi HomeMediaService).
     */
    fun children(parentId: String, s: CatalogState): List<BrowseItem> {
        if (parentId != ROOT) return emptyList()
        statusItems(s)?.let { return it }
        val cache = s.cache!!
        val actions = cache.dashboard.actions
        val items = mutableListOf<BrowseItem>()
        // Stato non aggiornato per un errore di collegamento: lo si dice in cima
        s.error?.let { items += info("error", it, "Ultimo aggiornamento alle ${time(cache.fetchedAtMillis)}", R.drawable.ic_refresh) }
        actions.forEach { a ->
            items += BrowseItem(
                id = ACTION_PREFIX + a.id,
                title = a.name,
                subtitle = a.note,
                icon = iconRes(a.icon),
                folder = false,
                art = artRes(a.icon),
            )
        }
        if (actions.isEmpty()) {
            items += info("none", "Nessun comando disponibile", "Tocca per aggiornare", R.drawable.ic_refresh)
        }
        return items
    }

    /** App non configurata, token rifiutato o dati mai caricati: un solo avviso al posto dei comandi. */
    private fun statusItems(s: CatalogState): List<BrowseItem>? = when {
        !s.configured -> listOf(info("setup", "Apri Casa sul telefono", "Inserisci indirizzo e token", R.drawable.ic_home))
        s.authInvalid -> listOf(info("auth", "Token rifiutato", "Inseriscine uno nuovo nell'app sul telefono", R.drawable.ic_home))
        s.cache == null -> listOf(info("loading", s.error ?: "Caricamento…", "Tocca per riprovare", R.drawable.ic_refresh))
        else -> null
    }


    /** Immagine per i comandi che ne hanno una (oggi la foto del cancello di casa). */
    @DrawableRes
    fun artRes(icon: String): Int? = if (iconRes(icon) == R.drawable.ic_gate) R.drawable.photo_gate else null

    private fun info(id: String, title: String, subtitle: String?, @DrawableRes icon: Int) =
        BrowseItem(INFO_PREFIX + id, title, subtitle, icon, folder = false)

    private fun time(millis: Long) = SimpleDateFormat("HH:mm", Locale.ITALY).format(Date(millis))
}

/**
 * Conferma in due passi: il tocco sul comando lo "arma" e mostra la richiesta; solo il pulsante
 * "Conferma" della scheda in riproduzione, entro [WINDOW_MS], lo invia. Un tocco accidentale,
 * un "play" automatico o un comando vocale non aprono mai il cancello.
 */
class GateConfirm(private val clock: () -> Long = System::currentTimeMillis) {
    private var armed: String? = null
    private var armedAt = 0L

    /** Azione in attesa di conferma, se ancora valida. */
    val pending: String?
        get() = armed?.takeIf { clock() - armedAt < WINDOW_MS }

    fun arm(actionId: String) {
        armed = actionId
        armedAt = clock()
    }

    /** true = l'azione era armata e ancora valida: inviarla ora (una volta sola). */
    fun confirm(actionId: String): Boolean {
        val ok = pending == actionId
        armed = null
        return ok
    }

    fun reset() {
        armed = null
    }

    companion object {
        const val WINDOW_MS = 30_000L
    }
}
