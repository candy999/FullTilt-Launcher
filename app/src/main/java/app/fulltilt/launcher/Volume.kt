package app.fulltilt.launcher

import android.content.Context
import android.media.AudioManager

object Volume {
    /**
     * Sets media volume to its maximum. When the system's hearing-safety limit is active the
     * request is held back and SystemUI shows its warning; [SafeVolumeService] confirms that
     * dialog and calls this again.
     */
    fun maxOut(ctx: Context) {
        if (!Prefs.of(ctx).getBoolean(Prefs.MAX_VOLUME, true)) return
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        try {
            if (am.getStreamVolume(AudioManager.STREAM_MUSIC) < max) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, max, 0)
            }
            if (am.getStreamVolume(AudioManager.STREAM_MUSIC) < max) {
                // Blocked by the safety limit: ask again with UI so the warning is surely shown.
                am.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI)
            }
            if (am.isStreamMute(AudioManager.STREAM_MUSIC)) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            }
        } catch (_: SecurityException) {
            // Do Not Disturb can forbid volume changes; nothing useful to do about it here.
        }
    }
}
