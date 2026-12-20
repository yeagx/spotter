package expo.modules.spotterwear

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

// Google Play services starts this when the watch sends something, even with Spotter
// closed. It only files what arrived (Inbox) and tells the app; merging is JavaScript's
// job, so there is one set of merge rules (src/db/wearSync.ts).
//
// - DataItems under /spotter/ops: batches of what was done on the watch. Data Layer items
//   are kept and re-delivered until removed, so the item is deleted only once it's safely
//   on disk here: that's the watch's "received".
// - The DataItem /spotter/live/watch: where the watch's workout is right now. Only the
//   latest matters, so it's replaced, not queued.
// - Messages under /spotter/: quick ones (a takeover) that only matter right now.
class SpotterWearListenerService : WearableListenerService() {
  override fun onDataChanged(events: DataEventBuffer) {
    var work = false
    var live = false
    for (event in events) {
      if (event.type != DataEvent.TYPE_CHANGED) continue
      // Callbacks here run on a background thread, so waiting is allowed.
      when (WatchMail.file(this, event.dataItem)) {
        WatchMail.Kind.OPS -> work = true
        WatchMail.Kind.LIVE -> live = true
        null -> Unit
      }
    }
    if (work) delivered()
    // Where the watch's workout is only matters to a running app; a closed one reads the
    // latest when it opens.
    else if (live) SpotterWearModule.emit("onInbox")
  }

  override fun onMessageReceived(event: MessageEvent) {
    if (!event.path.startsWith("/spotter/")) return
    if (event.path == PATH_OWNER) {
      runCatching { Inbox.put(this, event.data.toString(Charsets.UTF_8)) }
      delivered()
    }
  }

  private fun delivered() {
    if (!SpotterWearModule.emit("onInbox")) Inbox.wakeWidgets(this)
  }

  companion object {
    const val PATH_OPS = "/spotter/ops"
    const val PATH_LIVE_WATCH = "/spotter/live/watch"
    const val PATH_LIVE_PHONE = "/spotter/live/phone"
    const val PATH_OWNER = "/spotter/owner"
    const val PATH_SNAPSHOT = "/spotter/snapshot"
    const val KEY_JSON = "json"
    const val KEY_BYTES = "bytes"
  }
}
