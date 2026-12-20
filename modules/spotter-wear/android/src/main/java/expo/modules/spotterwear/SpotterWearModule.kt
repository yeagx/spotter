package expo.modules.spotterwear

import android.content.Context
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import expo.modules.kotlin.Promise
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import java.lang.ref.WeakReference

// The phone's end of the Wear OS Data Layer (docs/wear-os.md):
// - putSnapshot: the plan, history the watch pre-fills from, and any open session, as
//   one DataItem at /spotter/snapshot. The Data Layer keeps it and hands it to the watch
//   whenever the two connect, so the watch always has the latest even if it was away.
// - putLive: the open session, this moment of it (sets, the exercise on screen, the
//   rest). Small and sent on every change, so the watch shows the same moment.
// - collect: files anything from the watch that's waiting in the Data Layer, for when
//   Android didn't start the listener (it won't wake a force-stopped app).
// - takeInbox / ackInbox: batches the watch sent (SpotterWearListenerService files them).
// - sendMessage: quick, only-now messages (a takeover) to watches that are connected.
// - getWatches: which watches are paired, connected, and have Spotter.
class SpotterWearModule : Module() {
  private val context: Context
    get() = requireNotNull(appContext.reactContext) { "React context is gone" }

  override fun definition() = ModuleDefinition {
    Name("SpotterWear")

    Events("onInbox")

    OnCreate { current = WeakReference(this@SpotterWearModule) }

    OnDestroy { if (current?.get() === this@SpotterWearModule) current = null }

    AsyncFunction("putSnapshot") { json: String, promise: Promise ->
      val request = PutDataMapRequest.create(SpotterWearListenerService.PATH_SNAPSHOT).apply {
        dataMap.putAsset(SpotterWearListenerService.KEY_JSON, Asset.createFromBytes(json.toByteArray(Charsets.UTF_8)))
        // A DataItem only syncs when it changes; the time makes every push a change.
        dataMap.putLong("at", System.currentTimeMillis())
      }.asPutDataRequest().setUrgent()
      Wearable.getDataClient(context).putDataItem(request)
        .addOnSuccessListener { promise.resolve(true) }
        .addOnFailureListener { promise.reject("ERR_WEAR", it.message, it) }
    }

    AsyncFunction("putLive") { json: String, promise: Promise ->
      val request = PutDataMapRequest.create(SpotterWearListenerService.PATH_LIVE_PHONE).apply {
        dataMap.putByteArray(SpotterWearListenerService.KEY_BYTES, json.toByteArray(Charsets.UTF_8))
        dataMap.putLong("at", System.currentTimeMillis())
      }.asPutDataRequest().setUrgent()
      Wearable.getDataClient(context).putDataItem(request)
        .addOnSuccessListener { promise.resolve(true) }
        .addOnFailureListener { promise.reject("ERR_WEAR", it.message, it) }
    }

    // Runs on the modules' background thread, so it may wait.
    AsyncFunction("collect") { WatchMail.collect(context) }

    Function("takeInbox") {
      Inbox.list(context).map { (name, json) -> mapOf("name" to name, "json" to json) }
    }

    Function("ackInbox") { names: List<String> -> Inbox.ack(context, names) }

    AsyncFunction("sendMessage") { path: String, json: String, promise: Promise ->
      Wearable.getCapabilityClient(context)
        .getCapability(CAPABILITY_WATCH, CapabilityClient.FILTER_REACHABLE)
        .addOnSuccessListener { info ->
          val client = Wearable.getMessageClient(context)
          val bytes = json.toByteArray(Charsets.UTF_8)
          for (node in info.nodes) client.sendMessage(node.id, path, bytes)
          promise.resolve(info.nodes.size)
        }
        .addOnFailureListener { promise.reject("ERR_WEAR", it.message, it) }
    }

    // Each paired watch: its name, whether it's connected now, and whether it has
    // Spotter installed.
    AsyncFunction("getWatches") { promise: Promise ->
      val nodes = Wearable.getNodeClient(context).connectedNodes
      val capability = Wearable.getCapabilityClient(context).getCapability(CAPABILITY_WATCH, CapabilityClient.FILTER_ALL)
      nodes.continueWithTask { capability }
        .addOnCompleteListener {
          val connected = if (nodes.isSuccessful) nodes.result else emptyList()
          val withApp = if (capability.isSuccessful) capability.result.nodes.map { it.id }.toSet() else emptySet()
          val all = (connected.map { it.id to it.displayName } +
            (if (capability.isSuccessful) capability.result.nodes.map { it.id to it.displayName } else emptyList()))
            .distinctBy { it.first }
          promise.resolve(
            all.map { (id, name) ->
              mapOf(
                "id" to id,
                "name" to name,
                "connected" to connected.any { it.id == id },
                "hasApp" to withApp.contains(id),
              )
            },
          )
        }
    }
  }

  companion object {
    const val CAPABILITY_WATCH = "spotter_watch"

    @Volatile private var current: WeakReference<SpotterWearModule>? = null

    // Tells the running app something arrived. False when it isn't running.
    fun emit(event: String): Boolean {
      val module = current?.get() ?: return false
      return runCatching {
        module.sendEvent(event, mapOf<String, Any?>())
        true
      }.getOrDefault(false)
    }
  }
}
