package app.careta.core

import java.io.InputStream

/**
 * The kinds of picture Careta opens. Android can open more, such as the RAW photos of cameras, and it looks at the content, not at
 * the name. In 2024 and 2025 spyware got into Samsungs that way, with a RAW photo called .jpg:
 * https://unit42.paloaltonetworks.com/landfall-is-new-commercial-grade-android-spyware/
 * Careta opens new photos by itself, so whatever isn't on this list never reaches Android's readers.
 */
enum class Format {
    JPEG, PNG, GIF, WEBP, BMP, HEIF;

    companion object {
        /** Enough to tell them all apart. */
        private const val HEAD = 256

        /** Null for anything else. */
        fun of(b: ByteArray): Format? {
            fun starts(with: String, at: Int = 0) = b.size >= at + with.length && String(b, at, with.length, Charsets.ISO_8859_1) == with
            return when {
                starts("\u00FF\u00D8\u00FF") -> JPEG
                starts("\u0089PNG\r\n\u001A\n") -> PNG
                starts("GIF87a") || starts("GIF89a") -> GIF
                starts("RIFF") && starts("WEBP", 8) -> WEBP
                starts("BM") -> BMP
                Hidden.boxed(b) -> HEIF
                else -> null
            }
        }

        /** Reads only the start. */
        fun of(from: InputStream): Format? {
            val head = ByteArray(HEAD); var n = 0
            while (n < HEAD) { val more = from.read(head, n, HEAD - n); if (more < 0) break; n += more }
            return of(head.copyOf(n))
        }
    }
}
