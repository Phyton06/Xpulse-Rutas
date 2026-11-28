package mx.xpulse.rutas

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restores the saved BLE link after a phone restart or the first unlock. */
class DashboardBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_USER_UNLOCKED) return
        val owner = SupabaseAccount.currentUserId(context) ?: return
        runCatching {
            RouteLibrary(context, owner).pendingSyncRevision()?.let { RouteSyncScheduler.enqueue(context, owner, it) }
        }
        val address = context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE)
            .getString("motorcycle_address", null)
        val servicePreferences = context.getSharedPreferences(DashboardService.PREFS, Context.MODE_PRIVATE)
        if (address == null) {
            servicePreferences.edit().remove(DashboardService.KEY_ADDRESS).apply()
            return
        }
        servicePreferences.edit().putString(DashboardService.KEY_ADDRESS, address).apply()
        runCatching { DashboardService.start(context, DashboardService.ACTION_ENSURE, address) }
    }
}
