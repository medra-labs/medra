package dev.medra.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dev.medra.app.settings.ConnectionSettings
import kotlinx.coroutines.CoroutineScope

/** What the phone's network looks like, from the system's ConnectivityManager. A VPN such as Tailscale is TRANSPORT_VPN. */
class PhoneNetwork(context: Context) {
  private val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)

  fun view(): NetworkView {
    val m = manager ?: return NetworkView(online = true, vpn = false)
    val active = m.activeNetwork?.let { m.getNetworkCapabilities(it) }
    val online = active?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    @Suppress("DEPRECATION")
    val vpn = active?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true ||
      runCatching { m.allNetworks.any { m.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true } }.getOrDefault(false)
    return NetworkView(online, vpn)
  }

  /** Calls [changed] whenever what [view] says changes: a network came or went, a VPN turned on or off. */
  fun listen(changed: () -> Unit) {
    val m = manager ?: return
    var last = view()
    val callback = object : ConnectivityManager.NetworkCallback() {
      private fun maybe() {
        val now = view()
        if (now != last) {
          last = now
          changed()
        }
      }

      override fun onAvailable(network: Network) = maybe()
      override fun onLost(network: Network) = maybe()
      override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = maybe()
    }
    runCatching { m.registerDefaultNetworkCallback(callback) }
  }

  companion object {
    /** Makes the app's one connection: the paired server from the encrypted store, this phone's network, and its callback. */
    fun connect(context: Context, scope: CoroutineScope, settings: ConnectionSettings = ConnectionSettings()): Connection {
      val network = PhoneNetwork(context)
      // The reads the screens show are kept on the phone, so they still show while the server cannot be reached (batch V4).
      val kept = FileKeptReads(java.io.File(context.applicationContext.noBackupFilesDir, "kept"))
      val connection = Connection(settings, ServerStore(context), network::view, scope, kept = kept)
      Connection.install(connection)
      network.listen { connection.networkChanged() }
      connection.start()
      return connection
    }
  }
}
