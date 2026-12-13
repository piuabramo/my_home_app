package com.myhome.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.myhome.app.data.ApiException
import com.myhome.app.data.HomeRepository
import kotlinx.coroutines.launch

/**
 * Aperta dai widget: chiede conferma (se l'azione la richiede) ed esegue il comando,
 * senza aprire l'app. Mostra solo il dialogo sopra la schermata home.
 */
class ConfirmActionActivity : ComponentActivity() {
    private var running by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val actionId = intent.data?.lastPathSegment
        val repo = HomeRepository.get(this)
        val action = repo.cache.value?.dashboard?.actions?.firstOrNull { it.id == actionId }
        if (actionId == null || repo.settings.value == null) {
            finish()
            return
        }
        val name = action?.name ?: actionId
        // Azione sconosciuta (cache vuota): per prudenza chiediamo sempre conferma
        if (action != null && !action.confirm) {
            execute(repo, actionId)
        }

        setContent {
            HomeTheme {
                AlertDialog(
                    onDismissRequest = { if (!running) finish() },
                    title = { Text(name) },
                    text = {
                        if (running) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(12.dp))
                                Text("Invio del comando…")
                            }
                        } else {
                            Text(action?.let(::confirmText) ?: "Confermi il comando?")
                        }
                    },
                    confirmButton = {
                        Button(enabled = !running, onClick = { execute(repo, actionId) }) { Text("Conferma") }
                    },
                    dismissButton = {
                        TextButton(enabled = !running, onClick = { finish() }) { Text("Annulla") }
                    },
                )
            }
        }
    }

    private fun execute(repo: HomeRepository, id: String) {
        if (running) return
        running = true
        lifecycleScope.launch {
            val msg = try {
                repo.runAction(id).message
            } catch (e: ApiException) {
                e.message ?: "Errore"
            }
            Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    companion object {
        /** L'id è nell'URI così ogni pulsante del widget ha un intent distinto. */
        fun intent(context: Context, actionId: String): Intent =
            Intent(context, ConfirmActionActivity::class.java)
                .setData(Uri.parse("myhome://action/${Uri.encode(actionId)}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }
}
