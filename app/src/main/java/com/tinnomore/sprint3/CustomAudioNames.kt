package com.tinnomore.sprint3

/** Display names from document providers are not trusted filesystem paths. */
object CustomAudioNames {
    fun output(original: String, frequency: Int, token: String): String {
        val stem = original.substringBeforeLast('.', original)
            .map { if (it.isISOControl() || it in "/\\:*?\"<>|") '_' else it }.joinToString("")
            .trim().trim('.').ifBlank { "Audio" }
        // Reserve space for the suffix under the filesystem's UTF-8 filename limit.
        var prefix = stem.take(100)
        while (prefix.toByteArray(Charsets.UTF_8).size > 160) prefix = prefix.dropLast(1)
        if(prefix.lastOrNull()?.isHighSurrogate() == true) prefix=prefix.dropLast(1)
        return "$prefix-Notch-${frequency}Hz-${token.take(8)}.wav"
    }
    fun frequency(name: String): Int? = Regex("(?:.*-)?Notch-(\\d+)Hz-[^.]+\\.wav", RegexOption.IGNORE_CASE)
        .matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 125..16000 }
}
