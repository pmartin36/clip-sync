package dev.clipsync.camera

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.MediaStore

object CameraLaunch {
    fun videoIntent(): Intent = Intent(MediaStore.INTENT_ACTION_VIDEO_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun open(context: Context): Boolean = try {
        context.startActivity(videoIntent())
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}
