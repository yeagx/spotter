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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
// In: the phone's snapshot at /spotter/snapshot and its open session, moment by moment, at
// /spotter/live/phone (PhoneListenerService), also read on launch in case they changed
// while Spotter wasn't running.
object Sync {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mutex = Mutex()

  private const val PATH_OPS = "/spotter/ops"
  const val PATH_SNAPSHOT = "/spotter/snapshot"
  const val PATH_OWNER = "/spotter/owner"
  const val PATH_LIVE_PHONE = "/spotter/live/phone"
  private const val PATH_LIVE_WATCH = "/spotter/live/watch"
  private const val INLINE_MAX = 60_000 // a DataItem holds 100 KB; bigger goes as an Asset
  private const val CAPABILITY_PHONE = "spotter_phone"
  private const val LIVE_QUIET_MS = 120L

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
          // Inline when it fits: an Asset is a second trip, and a set should show on the
          // phone as it's ticked.
          val bytes = batch.toString().toByteArray(Charsets.UTF_8)
          if (bytes.size < INLINE_MAX) dataMap.putByteArray("bytes", bytes)
          else dataMap.putAsset("json", Asset.createFromBytes(bytes))
          dataMap.putLong("at", System.currentTimeMillis())
        }.asPutDataRequest().setUrgent()
        runCatching {
          Wearable.getDataClient(context).putDataItem(request).await()
          Store.sent(ops)
        }
      }
    }
  }

  // Where this workout is right now (the set, the rest, the numbers dialed in), so the
  // phone shows the same moment and can carry on from it. One DataItem, replaced each
  // time; gone when the session leaves the watch. Waits a blink, so turning the crown
  // sends where it stopped, not every step.
  private var liveJob: Job? = null
  private var lastLive: String? = null
  private var liveCleared = false

  @Synchronized
  fun pushLive(context: Context) {
    liveJob?.cancel()
    liveJob = scope.launch {
      delay(LIVE_QUIET_MS)
      mutex.withLock {
        val client = Wearable.getDataClient(context)
        val live = Store.live()
        runCatching {
          if (live == null) {
            if (!liveCleared) client.deleteDataItems(Uri.parse("wear://*$PATH_LIVE_WATCH")).await()
            liveCleared = true
            lastLive = null
            return@runCatching
          }
          val body = live.toString()
          if (body == lastLive) return@runCatching
          val request = PutDataMapRequest.create(PATH_LIVE_WATCH).apply {
            val text = live.put("at", System.currentTimeMillis()).toString()
            dataMap.putByteArray("bytes", text.toByteArray(Charsets.UTF_8))
          }.asPutDataRequest().setUrgent()
          client.putDataItem(request).await()
          lastLive = body
          liveCleared = false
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

  // The latest snapshot and live state the Data Layer holds, for a launch after time away.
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
      runCatching {
        val items = Wearable.getDataClient(context).getDataItems(Uri.parse("wear://*$PATH_LIVE_PHONE")).await()
        try {
          for (item in items) {
            DataMapItem.fromDataItem(item).dataMap.getByteArray("bytes")?.let { Store.onLive(it.toString(Charsets.UTF_8)) }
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
