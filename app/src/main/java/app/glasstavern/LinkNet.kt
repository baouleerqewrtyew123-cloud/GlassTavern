package app.glasstavern

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Socket
import javax.net.SocketFactory

/**
 * Маршрут трафика связи с администратором (мост, FTP, LAN) при активном VPN.
 * auto — как решит система; direct — в обход VPN (родной IP, нужен, если VPN режет/подменяет адрес);
 * vpn — только через туннель (прямые адреса внутри VPN, напр. 10.x WireGuard).
 */
object LinkNet {
    const val AUTO = "auto"; const val DIRECT = "direct"; const val VPN = "vpn"
    @Volatile var route: String = AUTO
    @Volatile private var cm: ConnectivityManager? = null

    fun init(ctx: Context) { cm = ctx.applicationContext.getSystemService(ConnectivityManager::class.java) }

    /** Сеть под выбранный маршрут; null — пусть решает система. */
    fun network(): Network? {
        val m = cm ?: return null
        if (route == AUTO) return null
        return runCatching {
            val all = m.allNetworks.mapNotNull { n -> m.getNetworkCapabilities(n)?.let { n to it } }
                .filter { it.second.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
            if (route == VPN) all.firstOrNull { it.second.hasTransport(NetworkCapabilities.TRANSPORT_VPN) }?.first
            else all.filter { !it.second.hasTransport(NetworkCapabilities.TRANSPORT_VPN) }
                .sortedByDescending { it.second.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) }.firstOrNull()?.first
        }.getOrNull()
    }

    fun vpnActive(): Boolean = runCatching {
        cm?.allNetworks?.any { cm?.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true } == true
    }.getOrDefault(false)

    fun socket(): Socket = network()?.let { runCatching { it.socketFactory.createSocket() }.getOrNull() } ?: Socket()

    fun bind(s: DatagramSocket) { network()?.let { runCatching { it.bindSocket(s) } } }

    /** Фабрика для OkHttp: сеть выбирается в момент создания сокета, поэтому смена VPN подхватывается без пересоздания клиента. */
    val factory: SocketFactory = object : SocketFactory() {
        private fun d(): SocketFactory = network()?.socketFactory ?: getDefault()
        override fun createSocket(): Socket = d().createSocket()
        override fun createSocket(h: String, p: Int): Socket = d().createSocket(h, p)
        override fun createSocket(h: String, p: Int, a: InetAddress, lp: Int): Socket = d().createSocket(h, p, a, lp)
        override fun createSocket(a: InetAddress, p: Int): Socket = d().createSocket(a, p)
        override fun createSocket(a: InetAddress, p: Int, la: InetAddress, lp: Int): Socket = d().createSocket(a, p, la, lp)
    }

    val dns: okhttp3.Dns = object : okhttp3.Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val n = network()
            return (if (n != null) runCatching { n.getAllByName(hostname).toList() }.getOrNull() else null)
                ?: okhttp3.Dns.SYSTEM.lookup(hostname)
        }
    }

    /** Свои адреса (в т.ч. туннеля tun/wg), чтобы сообщить их администратору для прямого подключения. */
    fun localAddrs(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { i ->
            i.inetAddresses.toList().filter { it is java.net.Inet4Address && !it.isLinkLocalAddress }.map { "${it.hostAddress} (${i.name})" }
        }
    }.getOrDefault(emptyList())

    /** Только IPv4-адреса без имён интерфейсов: из них собирается подсказка для LAN-подключения. */
    fun localIpv4(): List<String> = localAddrs().map { it.substringBefore(' ').trim() }
        .filter { it.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) }.distinct()
}
