package app.careta.core

/** What a file is, so nobody has to say it before choosing one. */
enum class Kind {
    PHOTO, VIDEO, VOICE, DOCUMENT;

    companion object {
        /** How much of the start of a file [of] needs. */
        const val HEAD = 1024

        /** By its [type] or, when that is too vague, as it is for files that came through some apps, by how it starts. Null for anything else. */
        fun of(type: String?, head: () -> ByteArray): Kind? = when {
            type == null -> of(head())
            type.startsWith("image/") -> PHOTO
            type.startsWith("video/") -> VIDEO
            type.startsWith("audio/") || type == "application/ogg" -> VOICE
            type == "application/pdf" || type.startsWith("application/vnd.openxmlformats-officedocument.") || type == "application/msword" || type.startsWith("application/vnd.ms-") -> DOCUMENT
            else -> of(head())
        }

        private fun of(b: ByteArray): Kind? {
            fun has(text: String, at: Int = 0) = b.size >= at + text.length && String(b, at, text.length, Charsets.ISO_8859_1) == text
            return when {
                Format.of(b) != null -> PHOTO
                has("ftypM4A", 4) || has("OggS") || has("ID3") || has("#!AMR") || has("fLaC") || has("RIFF") && has("WAVE", 8) -> VOICE
                has("ftyp", 4) -> VIDEO
                // Word, Excel and PowerPoint are ZIP files. The third is how the old ones start, and their screen says why they can't be copied.
                has("PK\u0003\u0004") || has("\u00D0\u00CF\u0011\u00E0") || String(b, Charsets.ISO_8859_1).contains("%PDF-") -> DOCUMENT
                else -> null
            }
        }
    }
}
