package com.yeager.spotter.wear

import android.content.Context
import android.net.Uri
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

// The watch's end of the Wear OS Data Layer (docs/wear-os.md).
//
// Out: the outbox goes into the Data Layer as one DataItem per batch under
// /spotter/ops/<batch>. The Data Layer keeps it (through restarts too) and delivers it
// when the phone is next connected; the phone deletes it once it's safely filed. So the
// outbox only holds what hasn't reached the Data Layer yet, and nothing done here is
// lost while the phone is far away.
//
// In: the phone's snapshot at /spotter/snapshot (PhoneListenerService), also read on
// launch in case it changed while Spotter wasn't running.
object Sync {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mutex = Mutex()

  private const val PATH_OPS = "/spotter/ops"
  const val PATH_SNAPSHOT = "/spotter/snapshot"
  const val PATH_OWNER = "/spotter/owner"
  private const val CAPABILITY_PHONE = "spotter_phone"

  fun flush(context: Context) {
    scope.launch {
      mutex.withLock {
        val ops = Store.pending()
        if (ops.isEmpty()) return@withLock
        val batch = JSONObject()
          .put("batch", "w-${UUID.randomUUID()}")
          .put("from", "watch")
          .put("ops", JSONArray(ops))
        val request = PutDataMapRequest.create("$PATH_OPS/${batch.getString("batch")}").apply {
          dataMap.putAsset("json", Asset.createFromBytes(batch.toString().toByteArray(Charsets.UTF_8)))
          dataMap.putLong("at", System.currentTimeMillis())
        }.asPutDataRequest().setUrgent()
        runCatching {
          Wearable.getDataClient(context).putDataItem(request).await()
          Store.sent(ops)
        }
      }
    }
  }

  // A takeover is also sent as a message, so a phone that's close switches at once
  // instead of when the batch lands.
  fun sendOwner(context: Context, owner: JSONObject) {
    scope.launch {
      runCatching {
        val nodes = Wearable.getCapabilityClient(context)
          .getCapability(CAPABILITY_PHONE, CapabilityClient.FILTER_REACHABLE).await().nodes
        val bytes = owner.toString().toByteArray(Charsets.UTF_8)
        for (node in nodes) Wearable.getMessageClient(context).sendMessage(node.id, PATH_OWNER, bytes).await()
      }
    }
  }

  // The latest snapshot the Data Layer holds, for a launch after time away.
  fun pull(context: Context) {
    scope.launch {
      runCatching {
        val client = Wearable.getDataClient(context)
        val items = client.getDataItems(Uri.parse("wear://*$PATH_SNAPSHOT")).await()
        try {
          for (item in items) {
            val asset = DataMapItem.fromDataItem(item).dataMap.getAsset("json") ?: continue
            val text = client.getFdForAsset(asset).await().inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            Store.onSnapshot(text)
          }
        } finally {
          items.release()
        }
      }
    }
  }

  // Whether the phone is connected right now (for Today's quiet status line).
  suspend fun phoneNearby(context: Context): Boolean = runCatching {
    Wearable.getCapabilityClient(context)
      .getCapability(CAPABILITY_PHONE, CapabilityClient.FILTER_REACHABLE).await().nodes.isNotEmpty()
  }.getOrDefault(false)
}
