package org.opentick.android.linkedin

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream

/** A Connections.csv file ready to upload to /api/v2/contacts/import/linkedin-csv. */
data class ConnectionsCsv(
    val displayName: String,
    val csv: String,
    val approxRows: Int,
)

/**
 * Reads a LinkedIn Connections.csv directly or from a LinkedIn data-export ZIP
 * without extracting anything to disk. Enforces a size cap so oversized ZIPs
 * cannot exhaust memory or exceed the server's 48 MiB body limit.
 */
object ConnectionsFile {
    const val DEFAULT_MAX_BYTES = 40L * 1024 * 1024

    fun read(input: InputStream, fileName: String, maxBytes: Long = DEFAULT_MAX_BYTES): ConnectionsCsv {
        val isZip = fileName.lowercase().endsWith(".zip")
        val bytes = if (isZip) readConnectionsFromZip(input, maxBytes) else readBounded(input, maxBytes)
        val text = bytes.toString(StandardCharsets.UTF_8).removePrefix("\uFEFF")
        if (text.isBlank()) throw IllegalArgumentException("The selected file is empty.")
        return ConnectionsCsv(
            displayName = fileName.ifBlank { "Connections.csv" },
            csv = text,
            approxRows = approximateRowCount(text),
        )
    }

    private fun readConnectionsFromZip(input: InputStream, maxBytes: Long): ByteArray {
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) {
                    val base = entry.name.substringAfterLast('/').substringAfterLast('\\')
                    if (base.equals("Connections.csv", ignoreCase = true)) {
                        return readBounded(zip, maxBytes)
                    }
                }
            }
        }
        throw IllegalArgumentException("No Connections.csv found inside this ZIP archive.")
    }

    private fun readBounded(input: InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) {
                throw IllegalArgumentException("Connections.csv is larger than ${maxBytes / (1024 * 1024)} MB.")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Counts non-empty rows after the CSV header (skipping LinkedIn's Notes preamble if present). */
    fun approximateRowCount(csv: String): Int {
        val lines = csv.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.isEmpty()) return 0
        val headerIdx = lines.indexOfFirst { l ->
            val lower = l.lowercase()
            lower.contains("first name") && lower.contains("last name")
        }
        val start = if (headerIdx >= 0) headerIdx + 1 else 1
        return (lines.size - start).coerceAtLeast(0)
    }
}
