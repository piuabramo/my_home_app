package com.myhome.app.widget

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.myhome.app.MainActivity
import com.myhome.app.R
import com.myhome.app.data.CachedDashboard
import com.myhome.app.data.HomeRepository
import com.myhome.app.data.Sensor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Cosa mostra un widget a valore singolo, ricavato dai dati in cache. */
internal data class BigValue(
    val value: String,
    /** Riga sotto il valore (es. "Oggi 3,9 kWh · In produzione"). */
    val detail: String?,
    /** Problema da evidenziare in rosso (fuori norma, dispositivo che non risponde...). */
    val problem: String?,
)

/** Widget piccolo con un solo valore grande: base comune di Tensione e Fotovoltaico. */
internal abstract class BigValueWidget(
    private val title: String,
    @param:DrawableRes private val icon: Int,
) : GlanceAppWidget() {
    abstract fun extract(sensors: Map<String, Sensor>): BigValue?

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repo = HomeRepository.get(context)
        provideContent {
            val settings by repo.settings.collectAsState()
            val cache by repo.cache.collectAsState()
            val error by repo.lastError.collectAsState()
            val authInvalid by repo.authInvalid.collectAsState()
            GlanceTheme {
                val data = cache?.dashboard?.sensors?.associateBy { it.id }?.let(::extract)
                Content(
                    title, icon, cache,
                    message = when {
                        settings == null -> "Tocca per configurare"
                        authInvalid -> "Token rifiutato"
                        data == null -> error ?: "Caricamento…"
                        else -> null
                    },
                    data = data,
                    // Errore di collegamento con dati vecchi: si mostra il valore ma con l'avviso
                    connectionError = error?.takeIf { data != null },
                )
            }
        }
    }
}

@Composable
private fun Content(
    title: String,
    @DrawableRes icon: Int,
    cache: CachedDashboard?,
    message: String?,
    data: BigValue?,
    connectionError: String?,
) {
    Column(
        GlanceModifier
            .fillMaxSize()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(16.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Image(
                ImageProvider(icon), contentDescription = null,
                colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
                modifier = GlanceModifier.size(16.dp),
            )
            Spacer(GlanceModifier.width(6.dp))
            Text(
                title, maxLines = 1,
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp),
                modifier = GlanceModifier.defaultWeight(),
            )
            cache?.let {
                Text(
                    SimpleDateFormat("HH:mm", Locale.ITALY).format(Date(it.fetchedAtMillis)),
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
                )
            }
            Image(
                ImageProvider(R.drawable.ic_refresh), contentDescription = "Aggiorna",
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant),
                modifier = GlanceModifier.size(30.dp).padding(6.dp).clickable(actionRunCallback<RefreshCallback>()),
            )
        }
        if (message != null || data == null) {
            Text(
                message ?: "—", maxLines = 2,
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp),
            )
            return@Column
        }
        Text(
            data.value, maxLines = 1,
            style = TextStyle(
                color = if (data.problem != null) GlanceTheme.colors.error else GlanceTheme.colors.onSurface,
                fontSize = 28.sp, fontWeight = FontWeight.Bold,
            ),
        )
        val line = data.problem ?: connectionError ?: data.detail
        line?.let {
            Text(
                it, maxLines = 1,
                style = TextStyle(
                    color = if (it == data.detail) GlanceTheme.colors.onSurfaceVariant else GlanceTheme.colors.error,
                    fontSize = 12.sp,
                ),
            )
        }
    }
}

/** Tensione di rete attuale. */
internal class VoltageWidget : BigValueWidget("Tensione", R.drawable.ic_bolt) {
    override fun extract(sensors: Map<String, Sensor>): BigValue? {
        val v = sensors["voltage"] ?: return null
        val f = sensors["freq"]
        return BigValue(v.display, f?.takeIf { it.value != null }?.display, v.error)
    }
}

/** Produzione fotovoltaica attuale e totale di oggi. */
internal class SolarWidget : BigValueWidget("Fotovoltaico", R.drawable.ic_sun) {
    override fun extract(sensors: Map<String, Sensor>): BigValue? {
        val p = sensors["pv_power"] ?: return null
        val today = sensors["pv_today"]?.takeIf { it.value != null }?.let { "Oggi ${it.display}" }
        val status = sensors["pv_status"]
        val detail = listOfNotNull(today, status?.takeIf { it.value != null }?.display).joinToString(" · ")
        return BigValue(p.display, detail.ifEmpty { null }, p.error ?: status?.error)
    }
}

class VoltageWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = VoltageWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        Widgets.schedule(context)
    }
}

class SolarWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SolarWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        Widgets.schedule(context)
    }
}

