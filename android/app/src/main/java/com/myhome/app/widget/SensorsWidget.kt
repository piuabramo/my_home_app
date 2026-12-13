package com.myhome.app.widget

import android.content.Context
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
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.myhome.app.data.HomeRepository
import com.myhome.app.data.Sensor
import com.myhome.app.data.iconRes

/** Widget con i valori dei sensori (tensione, fotovoltaico, ...). */
class SensorsWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repo = HomeRepository.get(context)
        provideContent {
            val settings by repo.settings.collectAsState()
            val cache by repo.cache.collectAsState()
            val error by repo.lastError.collectAsState()
            val authInvalid by repo.authInvalid.collectAsState()
            GlanceTheme {
                WidgetFrame("Casa", cache?.fetchedAtMillis) {
                    val sensors = cache?.dashboard?.sensors
                    when {
                        settings == null -> WidgetMessage("Tocca per configurare l'app")
                        authInvalid -> WidgetMessage("Token rifiutato: tocca per inserirne uno nuovo", isError = true)
                        sensors == null -> WidgetMessage(error ?: "Caricamento…", isError = error != null)
                        else -> {
                            error?.let { WidgetMessage(it, isError = true) }
                            LazyColumn {
                                items(sensors, itemId = { it.id.hashCode().toLong() }) { SensorLine(it) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SensorLine(s: Sensor) {
    Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(
            ImageProvider(iconRes(s.icon)),
            contentDescription = null,
            colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
            modifier = GlanceModifier.size(16.dp),
        )
        Spacer(GlanceModifier.width(8.dp))
        Text(
            s.name,
            maxLines = 1,
            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp),
            modifier = GlanceModifier.defaultWeight(),
        )
        Text(
            s.display,
            maxLines = 1,
            style = TextStyle(
                color = if (s.error != null) GlanceTheme.colors.error else GlanceTheme.colors.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            ),
        )
    }
}

class SensorsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SensorsWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        Widgets.schedule(context)
    }
}
