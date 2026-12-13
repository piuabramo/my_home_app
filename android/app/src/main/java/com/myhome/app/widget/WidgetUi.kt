package com.myhome.app.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.myhome.app.MainActivity
import com.myhome.app.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Contenitore comune dei widget: titolo (apre l'app), ora dell'ultimo dato, pulsante aggiorna. */
@Composable
internal fun WidgetFrame(
    title: String,
    fetchedAtMillis: Long?,
    content: @Composable () -> Unit,
) {
    Column(
        GlanceModifier
            .fillMaxSize()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(16.dp)
            .padding(12.dp),
    ) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold),
                modifier = GlanceModifier.defaultWeight().clickable(actionStartActivity<MainActivity>()),
            )
            fetchedAtMillis?.let {
                Text(
                    SimpleDateFormat("HH:mm", Locale.ITALY).format(Date(it)),
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                )
            }
            Image(
                ImageProvider(R.drawable.ic_refresh),
                contentDescription = "Aggiorna",
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant),
                modifier = GlanceModifier.size(36.dp).padding(8.dp).clickable(actionRunCallback<RefreshCallback>()),
            )
        }
        content()
    }
}

@Composable
internal fun WidgetMessage(text: String, isError: Boolean = false) {
    Text(
        text,
        maxLines = 2,
        style = TextStyle(
            color = if (isError) GlanceTheme.colors.error else GlanceTheme.colors.onSurfaceVariant,
            fontSize = 12.sp,
        ),
        modifier = GlanceModifier.padding(top = 4.dp).clickable(actionStartActivity<MainActivity>()),
    )
}
