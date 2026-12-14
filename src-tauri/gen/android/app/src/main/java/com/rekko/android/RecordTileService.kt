// Rekko for Android: a quick settings tile. Tap to open Rekko and record;
// while recording, tap to stop and save.
package com.rekko.android

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class RecordTileService : TileService() {
  override fun onStartListening() {
    super.onStartListening()
    refresh()
  }

  private fun refresh() {
    val tile = qsTile ?: return
    val active = RecorderState.isActive()
    tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
    tile.label = getString(R.string.app_name)
    tile.subtitle = getString(if (active) R.string.tile_stop else R.string.tile_record)
    tile.updateTile()
  }

  override fun onClick() {
    super.onClick()
    if (RecorderState.phase == Phase.RECORDING || RecorderState.phase == Phase.PAUSED) {
      RecorderService.instance?.stopAndSave()
      refresh()
      return
    }
    val intent = Intent(this, MainActivity::class.java)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      .putExtra(MainActivity.EXTRA_ACTION, "record")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startActivityAndCollapse(
        PendingIntent.getActivity(this, 7, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
      )
    } else {
      @Suppress("DEPRECATION")
      startActivityAndCollapse(intent)
    }
  }
}
