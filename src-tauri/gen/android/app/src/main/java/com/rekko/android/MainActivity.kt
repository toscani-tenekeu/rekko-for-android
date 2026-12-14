package com.rekko.android

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : TauriActivity() {
  companion object {
    const val EXTRA_ACTION = "com.rekko.android.ACTION"
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    // Dark bars with light icons, drawn by the app's own background.
    enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
    super.onCreate(savedInstanceState)
    RecorderState.attach(this)
    takeAction(intent)
    // Keep the page clear of the status bar, the navigation bar and any camera cut-out.
    ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content)) { v, insets ->
      val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
      v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
      WindowInsetsCompat.CONSUMED
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    takeAction(intent)
  }

  /** The quick settings tile opens Rekko with "record": the page starts a recording. */
  private fun takeAction(intent: Intent?) {
    intent?.getStringExtra(EXTRA_ACTION)?.let {
      RecorderState.launchAction = it
      intent.removeExtra(EXTRA_ACTION)
    }
  }
}
