package app.syncdeck.ui

import android.app.Activity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import app.syncdeck.core.Updater

/** "New version" block: Update button, then a progress bar for the download and the installation. */
object UpdateView {
    fun fill(act: Activity, kit: Kit, box: LinearLayout, i: Updater.Info) {
        box.removeAllViews()
        box.addView(kit.text("New version ready", 16f, bold = true))
        if (i.notes.isNotEmpty()) box.addView(kit.text(i.notes, 12f, Theme.MUTED), kit.lp(top = 6))
        val status = kit.text("", 13f, Theme.TEXT, true).apply { visibility = View.GONE }
        val tint = android.content.res.ColorStateList.valueOf(Theme.ACCENT)
        val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = tint
            indeterminateTintList = tint
        }
        val b = kit.button("Update now", true) {}
        b.setOnClickListener {
            b.visibility = View.GONE
            status.visibility = View.VISIBLE
            bar.visibility = View.VISIBLE
            Updater.run(act, i, { p ->
                bar.isIndeterminate = p < 0
                if (p >= 0) bar.progress = p
            }) { text, again ->
                status.text = text
                if (again) {
                    bar.visibility = View.GONE
                    b.visibility = View.VISIBLE
                }
            }
        }
        box.addView(status, kit.lp(top = 10))
        box.addView(bar, kit.lp(top = 6))
        box.addView(b, kit.lp(top = 10))
    }
}
