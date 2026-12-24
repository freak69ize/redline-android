package com.redline.player.update

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object UpgradeClient {
    const val REPO = "freak69ize/redline-android"

    data class RemoteRelease(
        val versionName: String,
        val notes: String,
        val apkUrl: String,
    )

    fun fetchLatest(): RemoteRelease? {
        val conn = open("https://api.github.com/repos/$REPO/releases/latest")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        return try {
            if (conn.responseCode == 404) return null
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("GitHub returned ${conn.responseCode}")
            }
            val json = JSONObject(conn.inputStream.bufferedReader().readText())
            val tag = json.optString("tag_name").trim().removePrefix("v").removePrefix("V")
            val name = json.optString("name").trim()
            val version = tag.ifBlank { name }
            if (version.isBlank()) return null
            val assets = json.optJSONArray("assets")
            var apkUrl = ""
            if (assets != null) {
                for (index in 0 until assets.length()) {
                    val asset = assets.getJSONObject(index)
                    val assetName = asset.optString("name")
                    if (assetName.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url")
                        break
                    }
                }
            }
            if (apkUrl.isBlank()) return null
            RemoteRelease(
                versionName = version,
                notes = json.optString("body").trim(),
                apkUrl = apkUrl,
            )
        } finally {
            conn.disconnect()
        }
    }

    fun isNewer(remote: String, local: String): Boolean {
        val left = versionParts(remote)
        val right = versionParts(local)
        val count = maxOf(left.size, right.size)
        for (index in 0 until count) {
            val delta = left.getOrElse(index) { 0 } - right.getOrElse(index) { 0 }
            if (delta != 0) return delta > 0
        }
        return false
    }

    fun download(url: String, dest: File, onPercent: (Int) -> Unit) {
        val conn = open(url)
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Download failed (${conn.responseCode})")
            }
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                dest.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var readTotal = 0L
                    var lastPercent = -1
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        readTotal += count
                        val percent = if (total > 0) {
                            ((readTotal * 100) / total).toInt().coerceIn(0, 100)
                        } else {
                            0
                        }
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onPercent(percent)
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        onPercent(100)
    }

    private fun versionParts(value: String): List<Int> {
        return value.trim().removePrefix("v").removePrefix("V")
            .split('.', '-', '_')
            .map { token -> token.filter { it.isDigit() }.toIntOrNull() ?: 0 }
    }

    private fun open(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("User-Agent", "Redline")
        return conn
    }
}
