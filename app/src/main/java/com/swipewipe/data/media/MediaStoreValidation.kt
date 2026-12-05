package com.swipewipe.data.media

import java.util.Locale

/** Validation shared by all operations that create or rename MediaStore entries. */
internal object MediaStoreValidation {
    private const val MAX_DISPLAY_NAME_BYTES = 255
    private const val MAX_RELATIVE_PATH_BYTES = 1_024
    private val illegalCharacters = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')
    private val reservedDeviceNames = setOf("CON", "PRN", "AUX", "NUL")

    fun displayNameError(name: String): String? {
        if (name.isBlank()) return "A file name is required."
        if (name != name.trim()) return "The file name must not start or end with whitespace."
        if (name == "." || name == "..") return "The file name is not valid."
        if (name.endsWith('.')) return "The file name must not end with a period."
        if (name.toByteArray(Charsets.UTF_8).size > MAX_DISPLAY_NAME_BYTES) {
            return "The file name is too long."
        }
        if (name.any { it.code < 32 || it.code == 127 || it in illegalCharacters }) {
            return "The file name contains a character that is not supported."
        }
        val deviceName = name.substringBefore('.').uppercase(Locale.ROOT)
        if (deviceName in reservedDeviceNames ||
            deviceName.matches(Regex("COM[1-9]|LPT[1-9]"))
        ) {
            return "The file name is reserved by the destination file system."
        }
        return null
    }

    fun renameError(originalName: String, newName: String): String? {
        displayNameError(newName)?.let { return it }
        val originalExtension = extension(originalName)
        val newExtension = extension(newName)
        if (!originalExtension.equals(newExtension, ignoreCase = true)) {
            return if (originalExtension.isEmpty()) {
                "The renamed file must not gain an extension."
            } else {
                "The .$originalExtension file extension must be preserved."
            }
        }
        return null
    }

    /** Returns a MediaStore-compatible directory with one trailing slash, or null if unsafe. */
    fun normalizeDestinationPath(rawPath: String): String? {
        if (rawPath.isBlank() || rawPath != rawPath.trim()) return null
        if (rawPath.startsWith('/') || rawPath.contains('\\')) return null
        if (rawPath.any { it.code < 32 || it.code == 127 }) return null

        val withoutTrailingSlash = if (rawPath.endsWith('/')) rawPath.dropLast(1) else rawPath
        if (withoutTrailingSlash.isEmpty() || withoutTrailingSlash.endsWith('/')) return null
        val segments = withoutTrailingSlash.split('/')
        if (segments.any { segment ->
                segment.isEmpty() || segment == "." || segment == ".." ||
                    segment != segment.trim() || displayNameError(segment) != null
            }
        ) {
            return null
        }

        val normalized = "$withoutTrailingSlash/"
        if (normalized.toByteArray(Charsets.UTF_8).size > MAX_RELATIVE_PATH_BYTES) return null
        return normalized
    }

    private fun extension(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0 || dot == name.lastIndex) "" else name.substring(dot + 1)
    }
}
