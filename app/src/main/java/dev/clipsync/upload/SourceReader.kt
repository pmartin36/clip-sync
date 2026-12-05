package dev.clipsync.upload

import java.io.InputStream

interface SourceReader {
    fun size(uri: String): Long
    fun isPending(uri: String): Boolean
    fun open(uri: String, offset: Long): InputStream
}
