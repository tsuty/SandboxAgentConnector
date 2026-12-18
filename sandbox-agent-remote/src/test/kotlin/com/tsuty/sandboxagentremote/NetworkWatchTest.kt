package com.tsuty.sandboxagentremote

import java.net.InetAddress
import java.net.NetworkInterface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The outputs of the commands of each OS, as they look (the Windows ones translated). */
class NetworkWatchTest {

    @Test
    fun `the address listened on is found on its interface of this machine`() {
        val loopback = InetAddress.getLoopbackAddress()
        val name = NetworkInterface.getByInetAddress(loopback)?.name ?: return
        assertTrue(NetworkWatch.read(ListenAddress(name, name, loopback)).addressPresent)
        assertFalse(NetworkWatch.read(ListenAddress("$name-gone", name, loopback)).addressPresent)
    }

    @Test
    fun `macOS`() {
        val route = """
               route to: default
            destination: default
                   mask: default
                gateway: 192.168.1.1
              interface: en0
                  flags: <UP,GATEWAY,DONE,STATIC,PRCLONING,GLOBAL>
        """.trimIndent()
        assertEquals("192.168.1.1", NetworkWatch.macGateway(route))
        assertNull(NetworkWatch.macGateway("route: writing to routing socket: not in table"))
        assertEquals("a4:2b:b0:05:06:07", NetworkWatch.macAddress("? (192.168.1.1) at a4:2b:b0:5:6:7 on en0 ifscope [ethernet]"))
        assertNull(NetworkWatch.macAddress("? (192.168.1.1) at (incomplete) on en0 ifscope [ethernet]"))
        assertNull(NetworkWatch.macAddress("192.168.1.1 (192.168.1.1) -- no entry"))
    }

    @Test
    fun `Linux`() {
        val routes = """
            default via 10.0.0.1 dev eth0 proto dhcp metric 100
            default via 192.168.1.1 dev wlan0 proto dhcp src 192.168.1.20 metric 600
        """.trimIndent()
        assertEquals("192.168.1.1", NetworkWatch.linuxGateway(routes, "wlan0"), "the route of the interface listened on")
        assertEquals("10.0.0.1", NetworkWatch.linuxGateway(routes, "usb0"), "else the first")
        assertNull(NetworkWatch.linuxGateway("", "wlan0"))
        assertEquals("a4:2b:b0:05:06:07", NetworkWatch.macAddress("192.168.1.1 dev wlan0 lladdr a4:2b:b0:05:06:07 REACHABLE"))
        assertNull(NetworkWatch.macAddress("192.168.1.1 dev wlan0 FAILED"))
    }

    @Test
    fun `Windows, in another language`() {
        val routes = """
            ===========================================================================
            インターフェイス一覧
             12...a4 2b b0 05 06 07 ......Intel(R) Wi-Fi 6 AX201 160MHz
              1...........................Software Loopback Interface 1
            ===========================================================================

            IPv4 ルート テーブル
            ===========================================================================
            アクティブ ルート:
            ネットワーク宛先        ネットマスク          ゲートウェイ       インターフェイス  メトリック
                      0.0.0.0          0.0.0.0         10.0.0.1         10.0.0.5     25
                      0.0.0.0          0.0.0.0      192.168.1.1     192.168.1.20     35
            ===========================================================================
            固定ルート:
              なし
        """.trimIndent()
        assertEquals("192.168.1.1", NetworkWatch.windowsGateway(routes, "192.168.1.20"))
        assertEquals("10.0.0.1", NetworkWatch.windowsGateway(routes, "172.16.0.2"))
        val arp = """

            インターフェイス: 192.168.1.20 --- 0xc
              インターネット アドレス 物理アドレス           種類
              192.168.1.1           a4-2b-b0-05-06-07     動的
        """.trimIndent()
        assertEquals("a4:2b:b0:05:06:07", NetworkWatch.macAddress(arp))
        assertNull(NetworkWatch.macAddress("ARP エントリが見つかりませんでした。"))
    }
}
