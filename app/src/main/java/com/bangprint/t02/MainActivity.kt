package com.bangprint.t02

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.bangprint.t02.ui.BangPrintApp
import com.bangprint.t02.ui.BangPrintTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BangPrintTheme {
                BangPrintApp()
            }
        }
    }
}
