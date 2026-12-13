package com.myhome.app.car

import android.annotation.SuppressLint
import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator

/** Punto di ingresso per Android Auto (categoria IoT, vedi AndroidManifest.xml). */
class HomeCarAppService : CarAppService() {
    /**
     * Il servizio deve essere esportato, quindi qualsiasi app potrebbe collegarsi:
     * accettiamo solo gli host ufficiali (Android Auto / Automotive), altrimenti
     * un'app qualunque sul telefono potrebbe aprire il cancello.
     * Vale anche in debug: il Desktop Head Unit passa dall'app Android Auto.
     */
    @SuppressLint("PrivateResource") // lista mantenuta dalla libreria, usata anche negli esempi Google
    override fun createHostValidator(): HostValidator =
        HostValidator.Builder(applicationContext)
            .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
            .build()

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = HomeScreen(carContext)
    }
}
