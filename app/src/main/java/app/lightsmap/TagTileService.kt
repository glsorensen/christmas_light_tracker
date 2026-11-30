package app.lightsmap

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

/** Quick-settings tile: one tap from the notification shade tags the current spot. */
class TagTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            label = getString(R.string.tile_label)
            updateTile()
        }
    }

    override fun onClick() {
        if (!TrackingService.hasLocationPermission(this)) {
            Toast.makeText(this, "Open Lights Map to grant location access", Toast.LENGTH_LONG).show()
            return
        }
        TrackingService.send(this, TrackingService.ACTION_TAG, "tile")
    }
}
