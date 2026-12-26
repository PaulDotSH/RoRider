// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import cmmh.rorider.ui.AppUi

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppUi() }
    }

    /** The service shares this process; numbers must follow the language on screen. */
    override fun onStart() { super.onStart(); Format.locale = resources.configuration.locales[0]; Insights.refresh() }
}
