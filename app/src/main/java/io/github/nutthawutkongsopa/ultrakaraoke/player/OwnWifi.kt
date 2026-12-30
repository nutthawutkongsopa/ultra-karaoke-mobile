package io.github.nutthawutkongsopa.ultrakaraoke.player

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * This device's own Wi-Fi, for the devices that watch the stage: a Wi-Fi Direct group with nobody else in it,
 * which others see as an ordinary network. Most devices stay on their router beside it.
 */
@Suppress("DEPRECATION")
@SuppressLint("MissingPermission") // asked for by MainActivity.ownWifi
class OwnWifi(private val context: Context) {
    class Failed(val why: Int) : Exception("$why")

    companion object {
        const val OFF = -1
        const val IN_USE = -2
        private const val NAME = "DIRECT-uk-Ultra Karaoke" // the start is a must
    }

    private val router = context.getSystemService(WifiManager::class.java)
    private val p2p = context.getSystemService(WifiP2pManager::class.java)
    private val channel by lazy { p2p?.initialize(context, Looper.getMainLooper(), null) }

    /** Which `open` the group is from: closing an older one leaves it alone. 0 = there is none. */
    private var number = 0
    private var opened = 0

    private fun act(what: (WifiP2pManager.ActionListener) -> Unit) {
        val done = CompletableFuture<Int?>()
        what(object : WifiP2pManager.ActionListener {
            override fun onSuccess() { done.complete(null) }
            override fun onFailure(reason: Int) { done.complete(reason) }
        })
        done.get(15, TimeUnit.SECONDS)?.let { throw Failed(it) }
    }

    private fun group(p2p: WifiP2pManager): WifiP2pGroup? {
        val group = CompletableFuture<WifiP2pGroup?>()
        p2p.requestGroupInfo(channel) { group.complete(it) }
        return group.get(5, TimeUnit.SECONDS)
    }

    private fun <T : Any> wait(what: () -> T?): T? {
        repeat(50) {
            what()?.let { return it }
            Thread.sleep(200)
        }
        return null
    }

    @Synchronized
    fun open(password: String): String {
        val p2p = p2p?.takeIf { channel != null } ?: throw Failed(WifiP2pManager.P2P_UNSUPPORTED)
        if (router?.isWifiEnabled != true) throw Failed(OFF)
        group(p2p)?.let { old ->
            // ours, of a run that was cut short; before Android 10 the system chose its name
            if (!old.isGroupOwner || Build.VERSION.SDK_INT >= 29 && old.networkName != NAME) throw Failed(IN_USE)
            act { p2p.removeGroup(channel, it) }
            wait { if (group(p2p) == null) true else null }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val config = { band: Int -> WifiP2pConfig.Builder().setNetworkName(NAME).setPassphrase(password).setGroupOperatingBand(band).build() }
            val create = { band: Int -> act { p2p.createGroup(channel!!, config(band), it) } }
            // on a router it has to share the router's channel, which the system knows best
            val free = router.connectionInfo.networkId == -1
            try {
                create(if (free) WifiP2pConfig.GROUP_OWNER_BAND_5GHZ else WifiP2pConfig.GROUP_OWNER_BAND_AUTO)
            } catch (e: Failed) {
                if (!free) throw e
                create(WifiP2pConfig.GROUP_OWNER_BAND_AUTO)
            }
        } else {
            act { p2p.createGroup(channel, it) }
        }
        number = ++opened
        try {
            val ip = wait {
                val info = CompletableFuture<WifiP2pInfo?>()
                p2p.requestConnectionInfo(channel) { info.complete(it) }
                info.get(5, TimeUnit.SECONDS)?.takeIf { it.groupFormed }?.groupOwnerAddress?.hostAddress
            }
            val made = group(p2p)
            if (ip == null || made?.passphrase == null) throw Failed(WifiP2pManager.ERROR)
            return "on\n$number\n${made.networkName}\n${made.passphrase}\n$ip"
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    @Synchronized
    fun close(which: Int = number) {
        if (number == 0 || which != number) return
        number = 0
        p2p?.removeGroup(channel, null)
    }

    /** With the app. Waits for nothing, as it is on the thread that `open` may be waiting for. */
    fun end() {
        if (opened > 0) p2p?.removeGroup(channel, null)
    }
}
