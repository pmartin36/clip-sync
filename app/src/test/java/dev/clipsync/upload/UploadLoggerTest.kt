package dev.clipsync.upload

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
class UploadLoggerTest {
    @Test fun startFormat() = assertEquals("UPLOAD_START 7 1000 offset=200", UploadLogFormat.start(7, 1000, 200))
    @Test fun doneFormat() = assertEquals("UPLOAD_DONE 7 1000 1234", UploadLogFormat.done(7, 1000, 1234))
    @Test fun tag() = assertEquals("ClipSyncUpload", UploadLogFormat.TAG)

    @Test fun logcatLoggerWritesBothLinesToTag() {
        ShadowLog.clear()
        val l = LogcatUploadLogger()
        l.start(7, 1000, 200)
        l.done(7, 1000, 1234)
        assertEquals(
            listOf("UPLOAD_START 7 1000 offset=200", "UPLOAD_DONE 7 1000 1234"),
            ShadowLog.getLogsForTag("ClipSyncUpload").map { it.msg },
        )
    }
}
