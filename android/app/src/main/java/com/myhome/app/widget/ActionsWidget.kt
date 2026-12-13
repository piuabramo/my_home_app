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
import androidx.glance.LocalContext
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.myhome.app.data.Action
import com.myhome.app.data.HomeRepository
import com.myhome.app.data.iconRes
import com.myhome.app.ui.ConfirmActionActivity

/** Widget con i pulsanti dei comandi (es. apri cancello). */
class ActionsWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repo = HomeRepository.get(context)
        provideContent {
            val settings by repo.settings.collectAsState()
            val cache by repo.cache.collectAsState()
            val authInvalid by repo.authInvalid.collectAsState()
            GlanceTheme {
                WidgetFrame("Comandi", null) {
                    val actions = cache?.dashboard?.actions
                    when {
                        settings == null -> WidgetMessage("Tocca per configurare l'app")
                        authInvalid -> WidgetMessage("Token rifiutato: tocca per inserirne uno nuovo", isError = true)
                        actions == null -> WidgetMessage("Apri l'app per caricare i comandi")
                        actions.isEmpty() -> WidgetMessage("Nessun comando configurato")
                        else -> LazyColumn {
                            items(actions, itemId = { it.id.hashCode().toLong() }) { ActionButton(it) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionButton(action: Action) {
    val context = LocalContext.current
    Column(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(
            GlanceModifier
                .fillMaxWidth()
                .height(48.dp)
                .background(GlanceTheme.colors.primaryContainer)
                .cornerRadius(12.dp)
                .padding(horizontal = 12.dp)
                .clickable(actionStartActivity(ConfirmActionActivity.intent(context, action.id))),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                ImageProvider(iconRes(action.icon)),
                contentDescription = null,
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimaryContainer),
                modifier = GlanceModifier.size(20.dp),
            )
            Spacer(GlanceModifier.width(10.dp))
            Text(
                action.name,
                maxLines = 1,
                style = TextStyle(
                    color = GlanceTheme.colors.onPrimaryContainer,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                ),
            )
        }
        action.note?.let {
            Text(
                it,
                maxLines = 2,
                style = TextStyle(
                    color = if (action.warning) GlanceTheme.colors.error else GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 11.sp,
                ),
                modifier = GlanceModifier.padding(top = 2.dp, start = 4.dp),
            )
        }
    }
}

class ActionsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ActionsWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        Widgets.schedule(context)
    }
}
