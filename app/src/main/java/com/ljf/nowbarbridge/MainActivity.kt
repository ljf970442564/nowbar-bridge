package com.ljf.nowbarbridge

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val tv = TextView(this).apply {
            text = "NowBarBridge 0.1.0\n\n骨架版本，仅验证编译链路。"
            textSize = 16f
            setPadding(48, 96, 48, 48)
        }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv)
            }
        )
    }
}
