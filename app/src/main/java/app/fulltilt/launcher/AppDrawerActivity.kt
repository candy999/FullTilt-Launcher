package app.fulltilt.launcher

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Grid of installed apps. Closes itself when left untouched, in case it was opened by accident. */
class AppDrawerActivity : Activity() {

    private class App(val label: String, val icon: Drawable, val component: ComponentName)

    private val handler = Handler(Looper.getMainLooper())
    private val idleClose = Runnable { finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = Prefs.orientation(Prefs.of(this))
        val dp = resources.displayMetrics.density
        val pad = (16 * dp).toInt()

        val apps = packageManager
            .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            // Keep our own settings entry, drop the kiosk screen itself.
            .filter { it.activityInfo.name != MainActivity::class.java.name }
            .map {
                App(
                    it.loadLabel(packageManager).toString(),
                    it.loadIcon(packageManager),
                    ComponentName(it.activityInfo.packageName, it.activityInfo.name),
                )
            }
            .sortedBy { it.label.lowercase() }

        val grid = GridView(this).apply {
            numColumns = GridView.AUTO_FIT
            columnWidth = (104 * dp).toInt()
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            verticalSpacing = pad
            setPadding(pad, pad, pad, pad)
            clipToPadding = false
            adapter = object : BaseAdapter() {
                override fun getCount() = apps.size
                override fun getItem(position: Int) = apps[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val cell = (convertView as? LinearLayout) ?: LinearLayout(this@AppDrawerActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        addView(ImageView(context), (56 * dp).toInt(), (56 * dp).toInt())
                        addView(TextView(context).apply {
                            setTextColor(Color.WHITE)
                            textSize = 14f
                            gravity = Gravity.CENTER
                            setLines(2) // same height for every cell, so rows of icons line up
                            setPadding(0, (6 * dp).toInt(), 0, 0)
                        }, MATCH_PARENT, WRAP_CONTENT)
                    }
                    (cell.getChildAt(0) as ImageView).setImageDrawable(apps[position].icon)
                    (cell.getChildAt(1) as TextView).text = apps[position].label
                    return cell
                }
            }
            onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
                try {
                    startActivity(
                        Intent(Intent.ACTION_MAIN)
                            .addCategory(Intent.CATEGORY_LAUNCHER)
                            .setComponent(apps[position].component)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                    )
                } catch (_: Exception) {
                    Toast.makeText(this@AppDrawerActivity, "無法開啟這個應用程式", Toast.LENGTH_SHORT).show()
                }
                finish()
            }
        }

        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(TextView(context).apply {
                text = "應用程式（按 Home 鍵回到主畫面）"
                setTextColor(Color.WHITE)
                textSize = 18f
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(Button(context).apply {
                text = "關閉"
                setOnClickListener { finish() }
            })
        }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xF2101418.toInt())
            addView(bar, MATCH_PARENT, WRAP_CONTENT)
            addView(grid, MATCH_PARENT, MATCH_PARENT)
        })
    }

    override fun onResume() {
        super.onResume()
        handler.postDelayed(idleClose, IDLE_MS)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(idleClose)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        handler.removeCallbacks(idleClose)
        handler.postDelayed(idleClose, IDLE_MS)
        return super.dispatchTouchEvent(ev)
    }

    private companion object {
        const val IDLE_MS = 15_000L
    }
}
