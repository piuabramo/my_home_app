package com.myhome.app.car

import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.myhome.app.data.ApiException
import com.myhome.app.data.HomeRepository
import com.myhome.app.car.media.MediaCatalog
import com.myhome.app.data.iconRes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.myhome.app.data.Action as HomeAction

/** Aggiornamento dei dati mentre la schermata è visibile in auto. */
private const val REFRESH_MS = 10_000L

/** Griglia con i comandi (cancelli): in auto non si mostrano i valori dei sensori. */
class HomeScreen(carContext: CarContext) : Screen(carContext) {
    private val repo = HomeRepository.get(carContext)

    init {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { repo.cache.collect { invalidate() } }
                launch { repo.lastError.collect { invalidate() } }
                launch { repo.authInvalid.collect { invalidate() } }
                var failures = 0
                while (!repo.authInvalid.value) {
                    failures = try {
                        repo.refresh(maxAgeMillis = 3_000)
                        0
                    } catch (_: ApiException) {
                        failures + 1 // l'errore è mostrato tramite lastError
                    }
                    delay(HomeRepository.backoffMillis(REFRESH_MS, failures))
                }
            }
        }
    }

    override fun onGetTemplate(): Template {
        if (repo.settings.value == null) {
            return MessageTemplate.Builder("Configura il collegamento a casa dall'app sul telefono.")
                .setTitle("Casa")
                .setHeaderAction(Action.APP_ICON)
                .build()
        }
        if (repo.authInvalid.value) {
            return MessageTemplate.Builder("Il server ha rifiutato il token. Inseriscine uno nuovo dall'app sul telefono (a veicolo fermo).")
                .setTitle("Casa")
                .setHeaderAction(Action.APP_ICON)
                .build()
        }
        val dash = repo.cache.value?.dashboard
        val error = repo.lastError.value
        if (dash == null) {
            if (error == null) {
                return GridTemplate.Builder().setTitle("Casa").setHeaderAction(Action.APP_ICON).setLoading(true).build()
            }
            return MessageTemplate.Builder(error)
                .setTitle("Casa")
                .setHeaderAction(Action.APP_ICON)
                .addAction(Action.Builder().setTitle("Riprova").setOnClickListener { retry() }.build())
                .build()
        }

        // In auto solo i comandi (cancelli): i valori di tensione e FV restano su app e widget
        if (dash.actions.isEmpty()) {
            return MessageTemplate.Builder(error ?: "Nessun comando disponibile sul server.")
                .setTitle("Casa")
                .setHeaderAction(Action.APP_ICON)
                .addAction(Action.Builder().setTitle("Aggiorna").setOnClickListener { retry() }.build())
                .build()
        }
        val items = ItemList.Builder()
        val gridItems = dash.actions.map(::actionItem)
        gridItems.take(maxItems()).forEach(items::addItem)

        return GridTemplate.Builder()
            .setTitle(if (error != null) "Casa · non aggiornato" else "Casa")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(items.build())
            .setActionStrip(
                ActionStrip.Builder()
                    .addAction(Action.Builder().setTitle("Aggiorna").setOnClickListener { retry() }.build())
                    .build()
            )
            .build()
    }

    private fun actionItem(a: HomeAction): GridItem =
        GridItem.Builder()
            .setTitle(a.name)
            .setText(if (a.warning) "Simulazione" else if (a.confirm) "Tocca e conferma" else "Tocca per eseguire")
            .apply {
                // Foto del cancello a riquadro grande; per gli altri comandi l'icona
                val art = MediaCatalog.artRes(a.icon)
                if (art != null) setImage(photo(carContext, art), GridItem.IMAGE_TYPE_LARGE)
                else setImage(icon(iconRes(a.icon), tint = true))
            }
            .setOnClickListener {
                if (a.confirm) {
                    screenManager.push(ConfirmScreen(carContext, a))
                } else {
                    runAction(carContext, this, a)
                }
            }
            .build()

    private fun retry() {
        lifecycleScope.launch {
            try {
                repo.refresh(maxAgeMillis = 0)
            } catch (e: ApiException) {
                CarToast.makeText(carContext, e.message ?: "Errore", CarToast.LENGTH_LONG).show()
            }
        }
    }

    private fun icon(res: Int, tint: Boolean): CarIcon {
        val b = CarIcon.Builder(IconCompat.createWithResource(carContext, res))
        if (tint) b.setTint(CarColor.PRIMARY)
        return b.build()
    }

    /** Il numero massimo di elementi dipende dall'auto: lo chiediamo all'host. */
    private fun maxItems(): Int =
        if (carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_2) {
            carContext.getCarService(ConstraintManager::class.java)
                .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_GRID)
        } else {
            6
        }
}

/** Schermata di conferma prima di un comando come l'apertura del cancello. */
class ConfirmScreen(carContext: CarContext, private val action: HomeAction) : Screen(carContext) {
    private var running = false

    override fun onGetTemplate(): Template {
        val text = when {
            running -> "Invio del comando…"
            action.warning && action.note != null -> "${action.note}. Confermi: ${action.name}?"
            else -> "Confermi: ${action.name}?"
        }
        val builder = MessageTemplate.Builder(text)
            .setTitle(action.name)
            .setHeaderAction(Action.BACK)
            .apply { MediaCatalog.artRes(action.icon)?.let { setIcon(photo(carContext, it)) } }
        if (!running) {
            builder
                .addAction(
                    Action.Builder()
                        .setTitle("Conferma")
                        .setBackgroundColor(CarColor.PRIMARY)
                        .setOnClickListener {
                            running = true
                            invalidate()
                            runAction(carContext, this, action) { screenManager.pop() }
                        }
                        .build()
                )
                .addAction(Action.Builder().setTitle("Annulla").setOnClickListener { screenManager.pop() }.build())
        }
        return builder.build()
    }
}

/** Immagine a colori (senza tinta), es. la foto del cancello. */
private fun photo(carContext: CarContext, res: Int): CarIcon =
    CarIcon.Builder(IconCompat.createWithResource(carContext, res)).build()

private fun runAction(carContext: CarContext, screen: Screen, action: HomeAction, onDone: () -> Unit = {}) {
    val repo = HomeRepository.get(carContext)
    screen.lifecycleScope.launch {
        val msg = try {
            repo.runAction(action.id).message
        } catch (e: ApiException) {
            e.message ?: "Errore"
        }
        CarToast.makeText(carContext, msg, CarToast.LENGTH_LONG).show()
        onDone()
    }
}
