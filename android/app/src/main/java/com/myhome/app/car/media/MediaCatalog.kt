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
    /** Id dell'azione in attesa del secondo tocco di conferma, se c'è. */
    val armedAction: String?,
)

object MediaCatalog {
    const val ROOT = "root"
    const val ACTION_PREFIX = "a:"
    private const val INFO_PREFIX = "i:"

    /**
     * In auto solo i comandi (oggi "Apri cancello"), direttamente nella schermata principale:
     * tensione e fotovoltaico restano su app e widget. Altri cancelli definiti sul server
     * compaiono qui come voci in più, senza modifiche all'app.
     */
    fun children(parentId: String, s: CatalogState): List<BrowseItem> {
        if (parentId != ROOT) return emptyList()
        if (!s.configured) return listOf(info("setup", "Apri Casa sul telefono", "Inserisci indirizzo e token", R.drawable.ic_home))
        if (s.authInvalid) return listOf(info("auth", "Token rifiutato", "Inseriscine uno nuovo nell'app sul telefono", R.drawable.ic_home))
        val cache = s.cache
            ?: return listOf(info("loading", s.error ?: "Caricamento…", "Tocca per riprovare", R.drawable.ic_refresh))
        val items = mutableListOf<BrowseItem>()
        // Stato non aggiornato per un errore di collegamento: lo si dice in cima
        s.error?.let { items += info("error", it, "Ultimo aggiornamento alle ${time(cache.fetchedAtMillis)}", R.drawable.ic_refresh) }
        cache.dashboard.actions.forEach { a ->
            val armed = s.armedAction == a.id
            items += BrowseItem(
                id = ACTION_PREFIX + a.id,
                title = if (armed) "Tocca di nuovo per confermare" else a.name,
                subtitle = if (armed) "${a.name} · entro ${GateConfirm.WINDOW_MS / 1000} s" else a.note,
                icon = iconRes(a.icon),
                folder = false,
                art = artRes(a.icon),
            )
        }
        if (cache.dashboard.actions.isEmpty()) {
            items += info("none", "Nessun comando disponibile", "Tocca per aggiornare", R.drawable.ic_refresh)
        }
        return items
    }

    /** Elenchi da notificare quando cambiano i dati. */
    @Suppress("UNUSED_PARAMETER")
    fun folderIds(s: CatalogState): List<String> = listOf(ROOT)

    /** Immagine per i comandi che ne hanno una (oggi la foto del cancello di casa). */
    @DrawableRes
    fun artRes(icon: String): Int? = if (iconRes(icon) == R.drawable.ic_gate) R.drawable.photo_gate else null

    private fun info(id: String, title: String, subtitle: String?, @DrawableRes icon: Int) =
        BrowseItem(INFO_PREFIX + id, title, subtitle, icon, folder = false)

    private fun time(millis: Long) = SimpleDateFormat("HH:mm", Locale.ITALY).format(Date(millis))
}

/**
 * Conferma a doppio tocco: il primo tocco "arma" il comando, solo un secondo tocco sulla
 * stessa voce entro [WINDOW_MS] lo invia. Un tocco accidentale non apre mai il cancello.
 */
class GateConfirm(private val clock: () -> Long = System::currentTimeMillis) {
    private var armed: String? = null
    private var armedAt = 0L

    /** Azione in attesa di conferma, se ancora valida. */
    val pending: String?
        get() = armed?.takeIf { clock() - armedAt < WINDOW_MS }

    /** true = inviare ora il comando; false = primo tocco, comando armato. */
    fun tap(actionId: String): Boolean {
        if (pending == actionId) {
            armed = null
            return true
        }
        armed = actionId
        armedAt = clock()
        return false
    }

    fun reset() {
        armed = null
    }

    companion object {
        const val WINDOW_MS = 10_000L
    }
}
