package mx.xpulse.rutas

@Suppress("DEPRECATION")
class MotoPresence : android.companion.CompanionDeviceService() {
    override fun onDeviceAppeared(address: String) {
        if (SupabaseAccount.currentUserId(this) == null) return
        if (getSharedPreferences("MainActivity", MODE_PRIVATE).getString("motorcycle_address", null).equals(address, true))
            DashboardService.start(this, DashboardService.ACTION_ENSURE, address)
    }
}
