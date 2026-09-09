package com.treesurvey.app.network

import com.treesurvey.app.data.db.MeasurementEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object SurveyApiClient {
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()

    fun point(m: MeasurementEntity, related: List<MeasurementEntity> = emptyList()): JSONObject = JSONObject().apply {
        val height = related.firstOrNull { it.mode.name == "HEIGHT" && it.accepted }
        val crown = related.firstOrNull { it.mode.name == "CROWN" && it.accepted }
        put("type", "Feature")
        put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray().put(m.longitude).put(m.latitude)))
        put("properties", JSONObject().put("id", m.measurementId).put("timestamp_ms", m.timestampMs)
            .put("tree_id", m.sessionId)
            .put("dbh_cm", m.derivedValueCm).put("confidence_percent", m.confidencePercent)
            .put("height_m", height?.derivedValueCm?.div(100f) ?: JSONObject.NULL)
            .put("crown_width_m", crown?.derivedValueCm?.div(100f) ?: JSONObject.NULL)
            .put("quality_flags", m.qualityFlags).put("accuracy_m", m.locationAccuracyM ?: JSONObject.NULL)
            .put("location_timestamp_ms", m.locationTimestampMs ?: JSONObject.NULL)
            .put("location_source", m.locationSource ?: "manual")
            .put("owner_name", if (m.modelVersion == "CLOUD") m.deviceSerial else JSONObject.NULL)
            .put("origin", if (m.modelVersion == "CLOUD") "server" else "local"))
    }

    private fun request(base: String, token: String): Request.Builder {
        val url = base.trim().trimEnd('/').toHttpUrlOrNull()
        require(url != null && url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null) {
            "Enter an HTTPS server URL without credentials or query parameters."
        }
        require(token.isNotBlank()) { "Enter a survey access token." }
        return Request.Builder().url(url.newBuilder().addPathSegment("surveys").build())
            .header("Authorization", "Bearer ${token.trim()}").header("User-Agent", "TreeGrid/1.0")
    }

    private fun execute(request: Request): JSONObject {
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { when (response.code) {
                401,403 -> "Access denied. Check your survey token and its permissions."
                else -> "Survey server returned HTTP ${response.code}. Retry when the server is available."
            } }
            return JSONObject(requireNotNull(response.body).string())
        }
    }

    suspend fun upload(base: String, token: String, records: List<MeasurementEntity>) = withContext(Dispatchers.IO) {
        records.chunked(100).forEach { batch ->
            val features = JSONArray(); batch.forEach { features.put(point(it)) }
            val body = JSONObject().put("type", "FeatureCollection").put("features", features).toString()
            execute(request(base, token).post(body.toRequestBody("application/json".toMediaType())).build())
        }
    }

    suspend fun fetch(base: String, token: String): List<JSONObject> = withContext(Dispatchers.IO) {
        val result = mutableListOf<JSONObject>()
        var after = ""
        do {
            val builder = request(base, token)
            val url = builder.build().url.newBuilder().addQueryParameter("after", after).build()
            val payload = execute(builder.url(url).get().build())
            val features = payload.getJSONArray("features")
            for (i in 0 until features.length()) {
                val feature = features.getJSONObject(i)
                feature.getJSONObject("properties").put("origin", "server")
                result.add(feature)
            }
            val next = payload.optString("next_after", "")
            check(next.isEmpty() || next != after) { "Invalid server pagination." }
            after = next
            check(result.size <= 50000) { "Survey is too large for this map. Ask the administrator to split it into projects." }
        } while (after.isNotEmpty())
        result
    }
}
