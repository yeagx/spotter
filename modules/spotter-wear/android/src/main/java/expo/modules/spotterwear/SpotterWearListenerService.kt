package expo.modules.spotterwear

import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService

// Google Play services starts this when the watch sends something, even with Spotter
// closed. It only files what arrived (Inbox) and tells the app; merging is JavaScript's
// job, so there is one set of merge rules (src/db/wearSync.ts).
//
// - DataItems under /spotter/ops: batches of what was done on the watch. Data Layer items
//   are kept and re-delivered until removed, so the item is deleted only once it's safely
//   on disk here: that's the watch's "received".
// - Messages under /spotter/: quick ones (a takeover) that only matter right now.
class SpotterWearListenerService : WearableListenerService() {
  override fun onDataChanged(events: DataEventBuffer) {
    val client = Wearable.getDataClient(this)
    var got = false
    for (event in events) {
      if (event.type != DataEvent.TYPE_CHANGED) continue
      val item = event.dataItem
      if (item.uri.path?.startsWith(PATH_OPS) != true) continue
      val json = runCatching {
        val map = DataMapItem.fromDataItem(item).dataMap
        val asset = map.getAsset(KEY_JSON)
        if (asset != null) {
          // Callbacks here run on a background thread, so waiting is allowed.
          val fd = Tasks.await(client.getFdForAsset(asset))
          fd.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } else {
          map.getByteArray(KEY_BYTES)?.toString(Charsets.UTF_8)
        }
      }.getOrNull() ?: continue
      runCatching {
        Inbox.put(this, json)
        got = true
        Tasks.await(client.deleteDataItems(item.uri))
      }
    }
    if (got) delivered()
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
    const val PATH_OWNER = "/spotter/owner"
    const val PATH_SNAPSHOT = "/spotter/snapshot"
    const val KEY_JSON = "json"
    const val KEY_BYTES = "bytes"
  }
}
