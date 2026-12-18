package com.zenith.study

import java.io.InputStream

private const val MAX_ZENITH_BACKUP_CHARS = 4 * 1024 * 1024

/** Reads and validates a user-selected backup without loading unbounded input into memory. */
internal fun decodeZenithBackup(input: InputStream): ZenithData {
    val text = buildString {
        input.bufferedReader(Charsets.UTF_8).use { reader ->
            val buffer = CharArray(8192)
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                require(length + count <= MAX_ZENITH_BACKUP_CHARS) {
                    "Backup file is larger than the 4 MB safety limit."
                }
                append(buffer, 0, count)
            }
        }
    }
    return decodeZenithData(text)
}
