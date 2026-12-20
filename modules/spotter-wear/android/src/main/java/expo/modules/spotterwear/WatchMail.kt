package expo.modules.spotterwear

import android.content.Context
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import java.util.concurrent.TimeUnit

// Takes what the watch put in the Data Layer and files it in the Inbox, for both ways it
// turns up: handed over as it arrives (SpotterWearListenerService), or found waiting when
// the app opens (collect). Filing the same item twice is harmless: every operation in it
// is applied once (src/db/wearSync.ts). Waits, so never call it on the main thread.
object WatchMail {
  enum class Kind { OPS, LIVE }

  private const val WAIT_S = 5L

  fun file(context: Context, item: DataItem): Kind? {
    val path = item.uri.path ?: return null
    val kind = when {
      path.startsWith(SpotterWearListenerService.PATH_OPS) -> Kind.OPS
      path == SpotterWearListenerService.PATH_LIVE_WATCH -> Kind.LIVE
      else -> return null
    }
    return runCatching {
      val json = read(context, item) ?: return null
      if (kind == Kind.LIVE) {
        Inbox.putLive(context, json)
      } else {
        Inbox.put(context, json)
        // Safely on disk: deleting it tells the watch it arrived.
        runCatching {
          Tasks.await(Wearable.getDataClient(context).deleteDataItems(item.uri), WAIT_S, TimeUnit.SECONDS)
        }
      }
      kind
    }.getOrNull()
  }

  private fun read(context: Context, item: DataItem): String? {
    val map = DataMapItem.fromDataItem(item).dataMap
    val asset = map.getAsset(SpotterWearListenerService.KEY_JSON)
      ?: return map.getByteArray(SpotterWearListenerService.KEY_BYTES)?.toString(Charsets.UTF_8)
    val fd = Tasks.await(Wearable.getDataClient(context).getFdForAsset(asset), WAIT_S, TimeUnit.SECONDS)
    return fd.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
  }

  // How many items were waiting.
  fun collect(context: Context): Int =
    collect(context, SpotterWearListenerService.PATH_OPS, DataClient.FILTER_PREFIX) +
      collect(context, SpotterWearListenerService.PATH_LIVE_WATCH, DataClient.FILTER_LITERAL)

  private fun collect(context: Context, path: String, filter: Int): Int {
    var found = 0
    runCatching {
      val request = Wearable.getDataClient(context).getDataItems(Uri.parse("wear://*$path"), filter)
      val items = Tasks.await(request, WAIT_S, TimeUnit.SECONDS)
      try {
        for (item in items) if (file(context, item) != null) found++
      } finally {
        items.release()
      }
    }
    return found
  }
}
