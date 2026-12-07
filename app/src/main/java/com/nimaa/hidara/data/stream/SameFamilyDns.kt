package com.nimaa.hidara.data.stream

import okhttp3.Dns
import java.net.Inet4Address
import java.net.InetAddress

/**
 * YouTube ties a stream address to the internet address that asked for it. A phone with both
 * IPv4 and IPv6 (common on mobile data and on VPNs and tunnels) can ask over one and fetch the
 * bytes over the other, and then YouTube refuses the bytes. For YouTube's own hosts this keeps
 * every connection on IPv4 when there is any IPv4 address at all, so both halves match; other
 * hosts are left alone.
 */
object SameFamilyDns : Dns {
    private val hosts = listOf("youtube.com", "googlevideo.com", "youtubei.googleapis.com", "ytimg.com")

    override fun lookup(hostname: String): List<InetAddress> {
        val all = Dns.SYSTEM.lookup(hostname)
        if (hosts.none { hostname == it || hostname.endsWith(".$it") }) return all
        val v4 = all.filterIsInstance<Inet4Address>()
        return v4.ifEmpty { all }
    }
}
