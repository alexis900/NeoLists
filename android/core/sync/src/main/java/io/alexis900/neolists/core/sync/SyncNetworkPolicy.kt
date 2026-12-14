package io.alexis900.neolists.core.sync

/** Decides whether a sync may run with the current network. */
object SyncNetworkPolicy {
    fun allowed(wifiOnly: Boolean, online: Boolean, unmetered: Boolean): Boolean =
        online && (!wifiOnly || unmetered)
}
