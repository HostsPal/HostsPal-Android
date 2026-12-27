package net.hostspal.android.update

import org.json.JSONObject
import java.net.URI

/**
 * The latest.json on the website:
 * { "version": "1.0.0", "versionCode": 17, "url": "HostsPal.apk", "sha256": "…", "notes": "…" }
 * A relative "url" is resolved against its address.
 */
data class UpdateManifest(
    val version: String,
    val versionCode: Int,
    val apkUrl: String,
    val sha256: String,
    val notes: String,
) {
    companion object {
        const val FEED = "https://www.hostspal.net/download/android/latest.json"
        private val allowedHosts = setOf("www.hostspal.net", "hostspal.net")

        /** Throws IllegalArgumentException if anything is off. */
        fun parse(json: String, feedUrl: String = FEED): UpdateManifest {
            val o = JSONObject(json)
            val code = o.optInt("versionCode", -1)
            require(code > 0) { "versionCode missing" }
            val sha = o.optString("sha256").lowercase()
            require(sha.length == 64 && sha.all { it in '0'..'9' || it in 'a'..'f' }) { "sha256 missing or invalid" }
            val rawUrl = o.optString("url")
            require(rawUrl.isNotBlank()) { "url missing" }
            val resolved = URI(feedUrl).resolve(rawUrl)
            // Only from the HostsPal website, over HTTPS
            require(resolved.scheme == "https" && resolved.host?.lowercase() in allowedHosts) { "APK not on hostspal.net: $resolved" }
            return UpdateManifest(
                version = o.optString("version").ifBlank { code.toString() },
                versionCode = code,
                apkUrl = resolved.toString(),
                sha256 = sha,
                notes = o.optString("notes"),
            )
        }
    }
}
