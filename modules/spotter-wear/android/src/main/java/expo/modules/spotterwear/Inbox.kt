package expo.modules.spotterwear

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import java.io.File

// What the watch sent, waiting for the app's JavaScript to merge it into the database
// (src/lib/wear.ts → src/db/wearSync.ts). One JSON file per batch in
// files/wear-inbox. Files are written whole (temp file, then rename), so a half-written
// batch is never read. A batch is deleted only after it has been merged.
object Inbox {
  private const val DIR = "wear-inbox"
  private const val LIVE = "-live.json"

  private fun dir(context: Context): File = File(context.filesDir, DIR).apply { mkdirs() }

  fun put(context: Context, json: String) {
    val name = "${System.currentTimeMillis()}-${json.hashCode().toUInt().toString(16)}.json"
    val tmp = File(dir(context), "$name.tmp")
    tmp.writeText(json, Charsets.UTF_8)
    tmp.renameTo(File(dir(context), name))
  }

  // The watch's live state: each one replaces the last. A new file rather than the same
  // one rewritten, so acking one that was read can't delete a newer one that wasn't.
  fun putLive(context: Context, json: String) {
    val old = dir(context).listFiles { f -> f.name.endsWith(LIVE) }.orEmpty()
    val name = "${System.currentTimeMillis()}-${json.hashCode().toUInt().toString(16)}$LIVE"
    val tmp = File(dir(context), "$name.tmp")
    tmp.writeText(json, Charsets.UTF_8)
    if (!tmp.renameTo(File(dir(context), name))) return
    for (f in old) if (f.name != name) f.delete()
  }

  // Oldest first, so ops apply in the order the watch made them.
  fun list(context: Context): List<Pair<String, String>> =
    dir(context)
      .listFiles { f -> f.isFile && f.name.endsWith(".json") }
      ?.sortedBy { it.name }
      ?.mapNotNull { f -> runCatching { f.name to f.readText(Charsets.UTF_8) }.getOrNull() }
      ?: emptyList()

  fun ack(context: Context, names: List<String>) {
    for (name in names) {
      if (name.contains('/') || name.contains("..")) continue
      File(dir(context), name).delete()
    }
  }

  // With Spotter closed, nothing would merge the batch until it's opened. Asking the
  // home screen widgets to redraw runs their JavaScript task, which merges first
  // (src/widgets/register.tsx), so widgets show watch sessions straight away.
  fun wakeWidgets(context: Context) {
    runCatching {
      val manager = AppWidgetManager.getInstance(context)
      for (provider in manager.getInstalledProvidersForPackage(context.packageName, null)) {
        val ids = manager.getAppWidgetIds(provider.provider)
        if (ids.isEmpty()) continue
        context.sendBroadcast(
          Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
            .setComponent(ComponentName(context, provider.provider.className))
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids),
        )
      }
    }
  }
}
