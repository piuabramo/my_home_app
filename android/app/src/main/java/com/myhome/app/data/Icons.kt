package com.myhome.app.data

import androidx.annotation.DrawableRes
import com.myhome.app.R

/** Converte il nome icona inviato dal server (campo `icon` in config.yaml) in una risorsa. */
@DrawableRes
fun iconRes(name: String): Int = when (name) {
    "gate", "door", "lock" -> R.drawable.ic_gate
    "bolt", "power", "voltage" -> R.drawable.ic_bolt
    "sun", "solar", "pv" -> R.drawable.ic_sun
    "home" -> R.drawable.ic_home
    "sensor" -> R.drawable.ic_sensor
    else -> R.drawable.ic_play
}
