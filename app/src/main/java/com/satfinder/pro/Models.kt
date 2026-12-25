package com.satfinder.pro

/** Live tuner values returned by request 403. */
data class SignalState(
    val q: Int = 0,
    val s: Int = 0,
    val locked: Boolean = false
)

/** One transponder discovered during a scan. */
data class SearchItem(
    val freq: Int,
    val sr: Int,
    val pol: String,
    val q: Int,
    val s: Int,
    val locked: Boolean = false
)

/** Local/receiver transponder entry used by the selector. */
data class TransponderRow(
    val freq: Int,
    val sr: Int,
    val pol: String,
    val fec: Int = 0
)
