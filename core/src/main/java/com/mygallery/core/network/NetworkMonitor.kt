package com.mygallery.core.network

import kotlinx.coroutines.flow.Flow

/** Observes connectivity without making the UI depend on Android framework classes. */
interface NetworkMonitor {
    val isOnline: Flow<Boolean>
}
