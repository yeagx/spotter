package com.yeager.spotter.wear

import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService

// What the phone sends, delivered even when Spotter isn't open on the watch:
// the snapshot (plan, history, open session), the open session's live state, takeovers.
class PhoneListenerService : WearableListenerService() {
  override fun onDataChanged(events: DataEventBuffer) {
    Store.init(this)
    val client = Wearable.getDataClient(this)
    for (event in events) {
      if (event.type != DataEvent.TYPE_CHANGED) continue
      val item = event.dataItem
      if (item.uri.path == Sync.PATH_LIVE_PHONE) {
        runCatching {
          DataMapItem.fromDataItem(item).dataMap.getByteArray("bytes")?.let { Store.onLive(it.toString(Charsets.UTF_8)) }
        }
        continue
      }
      if (item.uri.path != Sync.PATH_SNAPSHOT) continue
      runCatching {
        val asset = DataMapItem.fromDataItem(item).dataMap.getAsset("json") ?: return@runCatching
        // Background thread: waiting is fine here.
        val text = Tasks.await(client.getFdForAsset(asset)).inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        Store.onSnapshot(text)
      }
    }
  }

  override fun onMessageReceived(event: MessageEvent) {
    Store.init(this)
    if (event.path == Sync.PATH_OWNER) Store.onOwner(event.data.toString(Charsets.UTF_8))
  }
}
