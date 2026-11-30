package com.localmusic.player

import androidx.compose.runtime.*
import com.localmusic.core.AppResample
import com.localmusic.core.OutputDeviceKind
import com.localmusic.core.OutputFacts
import com.localmusic.core.OutputRoute
import com.localmusic.core.PcmTargetEncoding
import org.json.JSONArray
import org.json.JSONObject

/** A YouTube preview playing in place of the user's song (personal build only). */
@Immutable
data class PreviewShown(val videoId: String, val title: String, val label: String)

/** The browse/navigation part of the service's session-extras "state" JSON. Position and sleep-remaining live in the fast clock. */
@Immutable
data class PlaybackSnapshot(
    val ready: Boolean = false,
    val duration: Long = 0,
    val playing: Boolean = false,
    val playWhenReady: Boolean = false,
    val error: String = "",
    val currentId: String = "",
    val collectionLabel: String = "Library",
    val collectionNumber: Int = 0,
    val collectionTotal: Int = 0,
    val clipping: Boolean = false,
    val manual: List<String> = emptyList(),
    val manualIds: List<String> = emptyList(),
    val manualCount: Int = 0,
    val sequence: List<String> = emptyList(),
    val sequenceIds: List<String> = emptyList(),
    val sequenceCount: Int = 0,
    val sleepMode: String = "OFF",
    val direct: Boolean = false,
    val output: OutputFacts? = null,
    val preview: PreviewShown? = null,
) {
    companion object {
        private fun JSONObject.strings(key: String): List<String> =
            optJSONArray(key)?.let { a: JSONArray -> List(a.length()) { a.getString(it) } }.orEmpty()
        fun from(json: JSONObject) = PlaybackSnapshot(
            ready = json.optBoolean("ready"), duration = json.optLong("duration"),
            playing = json.optBoolean("playing"), playWhenReady = json.optBoolean("playWhenReady"),
            error = json.optString("error"), currentId = json.optString("currentId"),
            collectionLabel = json.optString("collectionLabel", "Library"),
            collectionNumber = json.optInt("collectionNumber"), collectionTotal = json.optInt("collectionTotal"),
            clipping = json.optBoolean("clipping"),
            manual = json.strings("manual"), manualIds = json.strings("manualIds"), manualCount = json.optInt("manualCount"),
            sequence = json.strings("sequence"), sequenceIds = json.strings("sequenceIds"), sequenceCount = json.optInt("sequenceCount"),
            sleepMode = json.optString("sleepMode", "OFF"),
            direct = json.optString("outputMode") == "Direct USB",
            output = OutputRoute.entries.firstOrNull { it.name == json.optString("outputRoute") }?.let { route ->
                OutputFacts(route, json.optInt("outputRateHz"),
                    PcmTargetEncoding.entries.firstOrNull { it.name == json.optString("outputEncoding") },
                    OutputDeviceKind.entries.firstOrNull { it.name == json.optString("outputDevice") },
                    json.optInt("outputResampledToHz").takeIf { it > 0 }?.let { AppResample(json.optInt("outputResampledFromHz"), it) })
            },
            preview = json.optJSONObject("preview")?.let { PreviewShown(it.optString("videoId"), it.optString("title"), it.optString("label")) },
        )
    }
}

/** Keeps the fast playback clock separate from the browse/navigation snapshot. */
@Stable
class PlaybackUiState {
    var snapshot by mutableStateOf(PlaybackSnapshot());private set
    val position=mutableLongStateOf(0)
    val sleepRemaining=mutableLongStateOf(0)
    fun accept(value:JSONObject) {
        position.longValue=value.optLong("position")
        sleepRemaining.longValue=value.optLong("sleepRemaining")
        // mutableStateOf's structural policy ignores an equal snapshot, so an unchanged tick recomposes nothing.
        snapshot=PlaybackSnapshot.from(value)
    }
}
