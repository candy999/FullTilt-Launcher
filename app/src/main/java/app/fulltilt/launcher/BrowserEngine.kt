package app.fulltilt.launcher

import android.view.View

/** What the kiosk screen needs from a web engine, so engines can be swapped in settings. */
interface BrowserEngine {
    val view: View
    fun load(url: String)
    fun reload()
    /** @return true when the engine handled it by going back one page. */
    fun goBack(): Boolean
    fun onResume() {}
    fun onPause() {}
    fun clearData(done: () -> Unit)
    fun destroy()

    interface Callback {
        /** A top-level page started loading. */
        fun onPageStart()
        /** The top-level page failed to load. */
        fun onLoadError(message: String)
        /** The content process died; the engine has already recovered itself if it can. */
        fun onCrashed()
    }
}
