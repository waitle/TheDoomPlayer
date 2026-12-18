package com.magicconch.survival.ui

import kotlinx.coroutines.flow.MutableStateFlow

/** An existing saved item to open on the next visible map. */
internal sealed interface MapFocus {
    data class Place(val id: String) : MapFocus
    data class Track(val fileName: String) : MapFocus
    data class Report(val roomId: String, val key: String) : MapFocus

    companion object {
        val pending = MutableStateFlow<MapFocus?>(null)
    }
}
