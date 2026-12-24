package app.snailpace.fixture

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2

class FixtureActivity : Activity() {
    private class Pages(val pageHeight: Int) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = 500
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = object : RecyclerView.ViewHolder(TextView(p.context).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, pageHeight)
            gravity = Gravity.CENTER; textSize = 40f; setTextColor(Color.WHITE)
        }) {}
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
            (h.itemView as TextView).text = "Item $i"
            h.itemView.setBackgroundColor(Color.HSVToColor(floatArrayOf(i * 47f % 360, .5f, .45f)))
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContentView(when (intent.getStringExtra("mode")) {
            "feed" -> RecyclerView(this).apply {
                layoutManager = LinearLayoutManager(context)
                adapter = Pages((resources.displayMetrics.heightPixels * .7).toInt())
            }
            "stories" -> ViewPager2(this).apply { adapter = Pages(ViewGroup.LayoutParams.MATCH_PARENT) }
            else -> ViewPager2(this).apply {
                orientation = ViewPager2.ORIENTATION_VERTICAL
                adapter = Pages(ViewGroup.LayoutParams.MATCH_PARENT)
                // "blind" behaves like an app that does not report which page is showing
                if (intent.getStringExtra("mode") == "blind") getChildAt(0).accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityEvent(host: View, e: AccessibilityEvent) {
                        super.onInitializeAccessibilityEvent(host, e)
                        e.fromIndex = -1; e.toIndex = -1; e.itemCount = -1
                    }
                }
            }
        })
    }
}
