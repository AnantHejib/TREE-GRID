package com.treesurvey.app.network

import com.treesurvey.app.data.db.MeasurementEntity
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

object CloudApiClient {
    data class Account(val token: String, val displayName: String, val email: String)

    private val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS).writeTimeout(45, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    fun account(base: String, mode: String, name: String, email: String, password: String): Account {
        val body = JSONObject().put("display_name", name.ifBlank { "Surveyor" }).put("email", email.trim())
            .put("password", password).toString().toRequestBody(JSON)
        val path = if (mode == "Sign up") "auth/signup" else "auth/login"
        val payload = execute(Request.Builder().url(url(base, path)).post(body).build(), null)
        return Account(payload.getString("access_token"), payload.getString("display_name"), payload.getString("email"))
    }

    fun uploadTree(base: String, token: String, dbh: MeasurementEntity, related: List<MeasurementEntity>) {
        val metadata = SurveyApiClient.point(dbh, related).toString().toRequestBody("application/json".toMediaType())
        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("metadata", null, metadata)
        val photo = File(dbh.jpegPath)
        if (photo.isFile && photo.length() in 4..12L * 1024 * 1024) {
            multipart.addFormDataPart("photo", photo.name, photo.asRequestBody("image/jpeg".toMediaType()))
        }
        execute(Request.Builder().url(url(base, "cloud/trees")).post(multipart.build()).build(), token)
    }

    fun fetchTrees(base: String, token: String): List<JSONObject> {
        val result = mutableListOf<JSONObject>()
        var after = ""
        do {
            val endpoint = url(base, "cloud/trees").newBuilder().addQueryParameter("after", after).build()
            val payload = execute(Request.Builder().url(endpoint).get().build(), token)
            val features = payload.getJSONArray("features")
            for (index in 0 until features.length()) result += features.getJSONObject(index)
            val next = payload.optString("next_after")
            check(next.isBlank() || next != after) { "Invalid cloud pagination" }
            after = next
            check(result.size <= 50000) { "Cloud survey contains too many records for one phone" }
        } while (after.isNotBlank())
        return result
    }

    fun downloadPhoto(base: String, token: String, measurementId: String, destination: File) {
        val request = Request.Builder().url(url(base, "cloud/trees/$measurementId/photo"))
            .header("Authorization", "Bearer $token").get().build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { errorMessage(response.code) }
            val body = requireNotNull(response.body)
            check(body.contentLength() <= 12L * 1024 * 1024) { "Cloud photo is too large" }
            val temporary = File(destination.parentFile, "${destination.name}.tmp")
            body.byteStream().use { input -> temporary.outputStream().use { output -> input.copyTo(output) } }
            check(temporary.length() in 4..12L * 1024 * 1024) { "Cloud photo is invalid" }
            temporary.renameTo(destination).also { check(it) { "Could not save cloud photo" } }
        }
    }

    private fun execute(request: Request, token: String?): JSONObject {
        val authenticated = if (token.isNullOrBlank()) request else request.newBuilder()
            .header("Authorization", "Bearer $token").build()
        client.newCall(authenticated).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = runCatching { JSONObject(text).optString("detail") }.getOrNull()
                error(detail?.takeIf { it.isNotBlank() } ?: errorMessage(response.code))
            }
            return JSONObject(text)
        }
    }

    private fun url(base: String, path: String): HttpUrl {
        val root = base.trim().trimEnd('/').toHttpUrlOrNull()
        require(root != null && root.isHttps && root.username.isEmpty() && root.password.isEmpty() && root.query == null && root.fragment == null) {
            "Enter the HTTPS address of your TreeGrid cloud server"
        }
        val builder = root.newBuilder()
        path.split('/').filter { it.isNotBlank() }.forEach(builder::addPathSegment)
        return builder.build()
    }

    private fun errorMessage(code: Int) = when (code) {
        401 -> "Sign in again to continue"
        409 -> "An account already exists for this email"
        413 -> "The tree photo is too large to sync"
        else -> "TreeGrid cloud returned HTTP $code"
    }

    private val JSON = "application/json; charset=utf-8".toMediaType()
}
