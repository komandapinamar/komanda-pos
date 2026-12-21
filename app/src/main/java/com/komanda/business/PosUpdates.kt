package com.komanda.business

import androidx.activity.ComponentActivity

/** Solo la edición para Raspberry implementa este contrato. */
internal interface PosUpdates {
    val status: String
    fun start(activity: ComponentActivity, ready: () -> Boolean)
}
