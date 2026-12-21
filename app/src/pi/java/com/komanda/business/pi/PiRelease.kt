package com.komanda.business.pi

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Properties
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody

internal data class PiRelease(val code: Long, val commit: String, val sha256: String) {
    fun matches(packageName: String, versionCode: Long, version: String?, sameSigner: Boolean) =
        packageName == "com.komanda.pos" && versionCode == code &&
            version?.endsWith("-pi.${commit.take(8)}") == true && sameSigner

    fun copyVerified(input: InputStream, target: File) {
        val digest = MessageDigest.getInstance("SHA-256")
        target.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_APK_BYTES)
                digest.update(buffer, 0, count)
                output.write(buffer, 0, count)
            }
            require(total > 0)
        }
        require(digest.digest().joinToString("") { "%02x".format(it) } == sha256)
    }

    companion object {
        const val MAX_APK_BYTES = 128L * 1024 * 1024

        fun parse(bytes: ByteArray, installedCode: Long): PiRelease? {
            require(bytes.size <= 2048)
            val metadata = Properties().apply { load(bytes.inputStream()) }
            val code = requireNotNull(metadata.getProperty("versionCode")?.toLongOrNull())
            require(code in 1_000_001..1_001_000_000)
            val commit = metadata.getProperty("commit").orEmpty()
            val hash = metadata.getProperty("sha256").orEmpty()
            require(commit.matches(Regex("[0-9a-f]{40}")) && hash.matches(Regex("[0-9a-f]{64}")))
            return if (code > installedCode) PiRelease(code, commit, hash) else null
        }
    }
}

/** Este cliente no comparte cookies, credenciales ni interceptores con el servidor del POS. */
internal object PiChannel {
    private const val BASE = "https://github.com/komandapinamar/komanda-pos/releases/download/raspberry-pi/"
    private val client = OkHttpClient.Builder()
        .followSslRedirects(false)
        .callTimeout(5, TimeUnit.MINUTES)
        .build()

    private fun <T> fetch(name: String, block: (ResponseBody) -> T): T {
        val request = Request.Builder().url(BASE + name).build()
        return client.newCall(request).execute().use { response ->
            check(response.isSuccessful)
            block(requireNotNull(response.body))
        }
    }

    fun latest(current: Long) = fetch("update.properties") {
        require(it.contentLength() <= 2048 && !it.source().request(2049))
        PiRelease.parse(it.bytes(), current)
    }

    fun download(release: PiRelease, file: File) = fetch("KomandaPOS-Pi.apk") {
        require(it.contentLength() <= PiRelease.MAX_APK_BYTES)
        release.copyVerified(it.byteStream(), file)
    }
}
