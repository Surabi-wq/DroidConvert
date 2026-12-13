package com.droidconvert

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }
        root.addView(TextView(this).apply { text = "DroidConvert"; textSize = 28f })
        root.addView(TextView(this).apply {
            text = "APK inspection and safe export"
            textSize = 16f
        })
        root.addView(TextView(this).apply {
            text = "Core services are available in this build. Android package visibility rules apply."
            textSize = 14f
        })
        setContentView(root)
    }
}
