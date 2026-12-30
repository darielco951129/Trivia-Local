package local.trivia
import android.app.*
import android.content.*
import android.net.wifi.WifiManager
import android.os.*

object Hub {
    private var server: Server? = null
    fun start(c: Context): Server = server ?: Server(c.applicationContext).also { server = it }
}

class HostService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    override fun onBind(i: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("game", "Partida", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "game").setContentTitle("Trivia Local: partida activa").setSmallIcon(R.drawable.icon).build())
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "trivia:host").apply { acquire(4 * 3600000L) }
        @Suppress("DEPRECATION")
        wifi = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "trivia").apply { acquire() }
    }
    override fun onDestroy() { wake?.let { if (it.isHeld) it.release() }; wifi?.let { if (it.isHeld) it.release() }; super.onDestroy() }
}
