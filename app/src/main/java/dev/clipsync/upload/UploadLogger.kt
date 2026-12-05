package dev.clipsync.upload

import android.util.Log

interface UploadLogger {
    fun start(id: Long, bytes: Long, offset: Long)
    fun done(id: Long, bytes: Long, ms: Long)
}

object UploadLogFormat {
    const val TAG = "ClipSyncUpload"
    fun start(id: Long, bytes: Long, offset: Long): String = "UPLOAD_START $id $bytes offset=$offset"
    fun done(id: Long, bytes: Long, ms: Long): String = "UPLOAD_DONE $id $bytes $ms"
}

class LogcatUploadLogger : UploadLogger {
    override fun start(id: Long, bytes: Long, offset: Long) { Log.i(UploadLogFormat.TAG, UploadLogFormat.start(id, bytes, offset)) }
    override fun done(id: Long, bytes: Long, ms: Long) { Log.i(UploadLogFormat.TAG, UploadLogFormat.done(id, bytes, ms)) }
}
