package com.yezdiconnect.app.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** One HTTPS request. An error code is an answer too; only a missing connection throws an IOException. */
fun interface Web {
    class Answer(val code: Int, val body: String)

    suspend fun ask(url: String, headers: Map<String, String>, json: JSONObject?): Answer
}

val httpsWeb = Web { url, headers, json ->
    withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            headers.forEach(connection::setRequestProperty)
            if (json != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(json.toString().toByteArray()) }
            }
            val code = connection.responseCode
            val stream = if (code < 400) connection.inputStream else connection.errorStream
            Web.Answer(code, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally {
            connection.disconnect()
        }
    }
}
