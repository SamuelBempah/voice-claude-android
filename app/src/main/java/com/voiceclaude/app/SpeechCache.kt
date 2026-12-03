package com.voiceclaude.app

import java.io.File
import java.security.MessageDigest

/**
 * Disk cache of synthesised speech, keyed by model, voice and text, so a repeated sentence (or a
 * replayed text) is never paid for twice. Oldest files are deleted once [maxBytes] is exceeded.
 */
class SpeechCache(private val dir: File, private val maxBytes: Long = 60L * 1024 * 1024) {

    init {
        dir.mkdirs()
    }

    fun key(model: String, voice: String, text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$model\u0000$voice\u0000$text".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun get(key: String): File? {
        val file = File(dir, "$key.mp3")
        if (!file.isFile || file.length() == 0L) return null
        file.setLastModified(System.currentTimeMillis())
        return file
    }

    fun put(key: String, bytes: ByteArray): File {
        val temp = File(dir, "$key.part")
        temp.writeBytes(bytes)
        val target = File(dir, "$key.mp3")
        if (!temp.renameTo(target)) {
            target.writeBytes(bytes)
            temp.delete()
        }
        prune()
        return target
    }

    fun delete(file: File) {
        file.delete()
    }

    private fun prune() {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".mp3") }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (file in files) {
            if (total <= maxBytes) break
            total -= file.length()
            file.delete()
        }
    }
}
