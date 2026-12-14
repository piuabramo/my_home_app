package com.myhome.app.car.media

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat.MediaItem
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.car.app.HostInfo
import androidx.car.app.validation.HostValidator
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.media.MediaBrowserServiceCompat
import androidx.media.utils.MediaConstants
import com.myhome.app.data.ApiException
import com.myhome.app.data.HomeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Android Auto come app "multimediale": le app IoT della Car App Library installate fuori dal
 * Play Store vengono scartate da Android Auto, mentre per le app multimediali vale l'opzione
 * "Origini sconosciute". Valori e cancello sono mostrati come cartelle e voci di un elenco.
 *
 * Sicurezza: in un'app multimediale arrivano comandi "play" automatici (ripresa al collegamento,
 * tasti al volante, Assistente). NESSUNO di questi apre il cancello: il comando parte solo da
 * playFromMediaId sulla voce del cancello, toccata due volte entro 10 s, e solo se chi lo invia
 * è Android Auto (pacchetto e firma verificati). Tutti gli altri comandi vengono ignorati.
 */
class HomeMediaService : MediaBrowserServiceCompat() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var session: MediaSessionCompat
    private lateinit var repo: HomeRepository
    private val confirm = GateConfirm()
    private var disarmJob: Job? = null
    private var running = false
    private val icons = mutableMapOf<Int, Bitmap>()

    /** Stessi host ammessi dal servizio IoT: solo Android Auto / Automotive ufficiali. */
    @get:SuppressLint("PrivateResource")
    private val hosts by lazy {
        HostValidator.Builder(applicationContext)
            .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        repo = HomeRepository.get(this)
        session = MediaSessionCompat(this, "Casa").apply {
            setCallback(callback)
            setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setActions(PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID)
                    .setState(PlaybackStateCompat.STATE_NONE, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 0f)
                    .build(),
            )
            isActive = true
        }
        sessionToken = session.sessionToken

        // Ogni cambio di dati, errore o token aggiorna le cartelle aperte in auto
        scope.launch {
            combine(repo.settings, repo.cache, repo.lastError, repo.authInvalid) { _, _, _, _ -> }
                .collect { refreshCarLists() }
        }
        scope.launch { poll() }
    }

    override fun onDestroy() {
        scope.cancel()
        session.release()
        super.onDestroy()
    }

    // ---------- Navigazione ----------

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot? {
        if (clientPackageName != packageName && !hosts.isValidHost(HostInfo(clientPackageName, clientUid))) {
            Log.w(TAG, "Collegamento rifiutato da $clientPackageName")
            return null
        }
        // Niente ripresa automatica della "riproduzione" (Android la chiede con EXTRA_RECENT)
        if (rootHints?.getBoolean(BrowserRoot.EXTRA_RECENT) == true) return null
        val extras = Bundle().apply {
            putInt(MediaConstants.DESCRIPTION_EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.DESCRIPTION_EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            // Griglia: ogni comando è un riquadro grande con la sua illustrazione
            putInt(MediaConstants.DESCRIPTION_EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.DESCRIPTION_EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
            putBoolean(MediaConstants.BROWSER_SERVICE_EXTRAS_KEY_SEARCH_SUPPORTED, false)
        }
        return BrowserRoot(MediaCatalog.ROOT, extras)
    }

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaItem>>) {
        result.sendResult(MediaCatalog.children(parentId, catalogState()).map(::toMediaItem).toMutableList())
    }

    private fun catalogState() = CatalogState(
        configured = repo.settings.value != null,
        authInvalid = repo.authInvalid.value,
        cache = repo.cache.value,
        error = repo.lastError.value,
    )

    private fun refreshCarLists() {
        notifyChildrenChanged(MediaCatalog.ROOT)
    }

    private fun toMediaItem(i: BrowseItem): MediaItem {
        val desc = MediaDescriptionCompat.Builder()
            .setMediaId(i.id)
            .setTitle(i.title)
            .setSubtitle(i.subtitle)
            // Android Auto carica le immagini delle voci solo da un URI (le bitmap le ignora):
            // per la foto si usa android.resource://, l'icona vettoriale resta come bitmap di riserva
            .apply { i.art?.let { setIconUri(resourceUri(it)) } ?: setIconBitmap(bitmap(i.icon, ICON_PX)) }
            .build()
        return MediaItem(desc, if (i.folder) MediaItem.FLAG_BROWSABLE else MediaItem.FLAG_PLAYABLE)
    }

    /** URI di una risorsa dell'app, leggibile da Android Auto: android.resource://pacchetto/tipo/nome */
    private fun resourceUri(res: Int): Uri = Uri.Builder()
        .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
        .authority(resources.getResourcePackageName(res))
        .appendPath(resources.getResourceTypeName(res))
        .appendPath(resources.getResourceEntryName(res))
        .build()

    /**
     * Le immagini passano ad Android Auto come bitmap: dimensioni contenute, perché il
     * trasferimento tra app ha un limite di circa 1 MB (320 px = 400 KB).
     */
    private fun bitmap(res: Int, px: Int): Bitmap? = icons.getOrPut(res) {
        ContextCompat.getDrawable(this, res)?.toBitmap(px, px) ?: return null
    }

    // ---------- Aggiornamento dati ----------

    /** Finché Android Auto è collegato: ogni 10 s, con attese crescenti in caso di errore. */
    private suspend fun poll() {
        var failures = 0
        while (scope.isActive) {
            if (repo.settings.value == null || repo.authInvalid.value) {
                delay(POLL_MS)
                continue
            }
            failures = try {
                repo.refresh(maxAgeMillis = 5_000)
                0
            } catch (e: Exception) {
                failures + 1
            }
            delay(HomeRepository.backoffMillis(POLL_MS, failures))
        }
    }

    // ---------- Comandi ----------

    /*
     * Android Auto, dopo il tocco su una voce, aspetta che la "riproduzione" parta o fallisca
     * (altrimenti: "Impossibile caricare la selezione"). Ogni tocco porta quindi a uno stato
     * esplicito: PLAYING (richiesta di conferma, scheda "in riproduzione" con il pulsante
     * Conferma), BUFFERING (comando in corso), PAUSED (esito) o ERROR (errore). Non c'è audio
     * e non sono dichiarati PLAY/PAUSE: niente da riprendere, i tasti multimediali non fanno nulla.
     */
    private val callback = object : MediaSessionCompat.Callback() {
        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            mediaId ?: return
            if (!fromCarHost("tocco su $mediaId")) return
            if (mediaId.startsWith(MediaCatalog.ACTION_PREFIX)) {
                onActionTapped(mediaId.removePrefix(MediaCatalog.ACTION_PREFIX))
            } else {
                // Tocco su un avviso ("Tocca per riprovare"): aggiorna i dati
                show("Aggiornamento…", null, PlaybackStateCompat.STATE_BUFFERING)
                scope.launch {
                    try {
                        repo.refresh(maxAgeMillis = 0)
                        show("Dati aggiornati", null, PlaybackStateCompat.STATE_PAUSED)
                    } catch (e: ApiException) {
                        showError(e.message ?: "Errore")
                    }
                }
            }
        }

        override fun onCustomAction(action: String?, extras: Bundle?) {
            action ?: return
            if (!fromCarHost("conferma $action")) return
            if (action.startsWith(CONFIRM_ACTION)) onConfirm(action.removePrefix(CONFIRM_ACTION))
        }

        // Ricerca vocale ("Ok Google, riproduci…"): ignorata di proposito, la voce non deve
        // poter arrivare al cancello. Per questo manca anche MEDIA_PLAY_FROM_SEARCH nel manifest.
        override fun onPlayFromSearch(query: String?, extras: Bundle?) = Unit

        // Tasti multimediali (volante, cuffie): consumati e ignorati.
        override fun onMediaButtonEvent(mediaButtonEvent: Intent?): Boolean = true
        // onPlay, onPrepare, onPlayFromSearch, onSkipToNext, ... non sono ridefiniti: non fanno nulla.
    }

    /** Solo Android Auto / Automotive ufficiali (pacchetto e firma) possono comandare. */
    private fun fromCarHost(what: String): Boolean {
        val caller = session.currentControllerInfo
        if (caller.packageName == packageName || hosts.isValidHost(HostInfo(caller.packageName, caller.uid))) return true
        Log.w(TAG, "Rifiutato ($what): inviato da ${caller.packageName}")
        showError("Comando rifiutato: origine non riconosciuta")
        return false
    }

    /** Primo passo: mostra la richiesta di conferma con il pulsante "Conferma". */
    private fun onActionTapped(actionId: String) {
        if (running) {
            show("Comando già in corso…", null, PlaybackStateCompat.STATE_BUFFERING)
            return
        }
        val action = repo.cache.value?.dashboard?.actions?.firstOrNull { it.id == actionId }
        if (action == null) {
            showError("Comando non disponibile: aggiorna i dati")
            return
        }
        if (!action.confirm) {
            execute(actionId)
            return
        }
        confirm.arm(actionId)
        show(
            "${action.name}?",
            listOfNotNull("Premi Conferma entro ${GateConfirm.WINDOW_MS / 1000} s", action.note).joinToString(" · "),
            PlaybackStateCompat.STATE_PLAYING,
            confirmFor = action.id,
        )
        disarmJob?.cancel()
        disarmJob = scope.launch {
            delay(GateConfirm.WINDOW_MS)
            if (confirm.pending == null && !running) {
                show("Conferma scaduta", "Tocca di nuovo «${action.name}» per riprovare", PlaybackStateCompat.STATE_PAUSED)
            }
        }
    }

    /** Secondo passo: pulsante "Conferma" della scheda in riproduzione. */
    private fun onConfirm(actionId: String) {
        if (running) return
        disarmJob?.cancel()
        if (!confirm.confirm(actionId)) {
            show("Conferma scaduta", "Tocca di nuovo il comando per riprovare", PlaybackStateCompat.STATE_PAUSED)
            return
        }
        execute(actionId)
    }

    private fun execute(actionId: String) {
        running = true
        show("Invio del comando…", null, PlaybackStateCompat.STATE_BUFFERING)
        scope.launch {
            try {
                val text = repo.runAction(actionId).message
                show(text, "Casa", PlaybackStateCompat.STATE_PAUSED)
            } catch (e: ApiException) {
                showError(e.message ?: "Errore")
            } finally {
                running = false
            }
            runCatching { repo.refresh(maxAgeMillis = 0) } // aggiorna "Ultima apertura"
        }
    }

    /** Scheda "in riproduzione": foto del cancello, testo e, se richiesto, il pulsante Conferma. */
    private fun show(title: String, subtitle: String?, state: Int, confirmFor: String? = null) {
        session.setMetadata(metadata(title, subtitle ?: "Casa"))
        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID)
                .setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 0f)
                .apply {
                    if (confirmFor != null) addCustomAction(
                        PlaybackStateCompat.CustomAction.Builder(
                            CONFIRM_ACTION + confirmFor, "Conferma", com.myhome.app.R.drawable.ic_check,
                        ).build(),
                    )
                }
                .build(),
        )
    }

    private fun showError(text: String) {
        session.setMetadata(metadata(text, "Casa"))
        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID)
                .setState(PlaybackStateCompat.STATE_ERROR, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 0f)
                .setErrorMessage(PlaybackStateCompat.ERROR_CODE_APP_ERROR, text)
                .build(),
        )
    }

    private fun metadata(title: String, subtitle: String): MediaMetadataCompat {
        val art = bitmap(com.myhome.app.R.drawable.photo_gate, ART_PX)
        val artUri = resourceUri(com.myhome.app.R.drawable.photo_gate).toString()
        return MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, subtitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, subtitle)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON_URI, artUri)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI, artUri)
            .putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, art)
            .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, art)
            .build()
    }

    private companion object {
        const val TAG = "HomeMediaService"
        const val CONFIRM_ACTION = "confirm:"
        const val POLL_MS = 10_000L
        const val ART_PX = 320
        const val ICON_PX = 96
    }
}
