package com.yeager.spotter.wear

import android.Manifest
import android.app.Application
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.yeager.spotter.wear.ui.SpotterApp

class SpotterWearApp : Application() {
  override fun onCreate() {
    super.onCreate()
    Store.init(this)
  }
}

class MainActivity : ComponentActivity() {
  private var afterAsk: (() -> Unit)? = null

  // Asked once, as the first session starts: the Ongoing Activity needs notifications,
  // heart rate needs body sensors. Saying no still starts the session, without them.
  private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
    afterAsk?.invoke()
    afterAsk = null
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    Store.init(this)
    Sync.pull(this)
    Sync.flush(this)
    setContent { SpotterApp(askPermissions = ::withPermissions) }
  }

  override fun onResume() {
    super.onResume()
    Sync.pull(this)
  }

  private fun withPermissions(then: () -> Unit) {
    val wanted = buildList {
      if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
      if (Build.VERSION.SDK_INT >= 36) add("android.permission.health.READ_HEART_RATE") else add(Manifest.permission.BODY_SENSORS)
    }.filter { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
    if (wanted.isEmpty()) {
      then()
      return
    }
    afterAsk = then
    ask.launch(wanted.toTypedArray())
  }
}
