package dev.antiskydive.android.test

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import java.util.concurrent.atomic.AtomicInteger

/** A full-screen button that counts the clicks it receives. */
class TapActivity : Activity() {
    val clicks = AtomicInteger()
    lateinit var button: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        button = Button(this).apply {
            text = "tap"
            setOnClickListener { clicks.incrementAndGet() }
        }
        val root = FrameLayout(this)
        root.addView(button, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
    }
}
