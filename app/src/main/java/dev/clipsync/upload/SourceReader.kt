package dev.clipsync.upload

import java.io.InputStream

/** Name and duration of a finished MediaStore row; null fields are unknown. */
data class SourceDetails(val displayName: String?, val durationMs: Long?)

interface SourceReader {
    fun size(uri: String): Long
    fun isPending(uri: String): Boolean
    fun details(uri: String): SourceDetails
    fun open(uri: String, offset: Long): InputStream
}
