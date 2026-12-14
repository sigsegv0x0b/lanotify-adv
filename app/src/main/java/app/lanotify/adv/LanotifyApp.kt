package app.lanotify.adv

import android.app.Application
import app.lanotify.adv.data.LanotifyStore
import app.lanotify.adv.data.TokenCipher
import app.lanotify.adv.icons.IconCache
import app.lanotify.adv.send.DeviceSender
import app.lanotify.adv.state.ActiveState
import app.lanotify.adv.wifi.SsidTracker

/** Holds the shared singletons used by the UI and the notification listener service. */
class LanotifyApp : Application() {

    lateinit var store: LanotifyStore
        private set
    lateinit var tokenCipher: TokenCipher
        private set
    lateinit var deviceSender: DeviceSender
        private set
    lateinit var ssidTracker: SsidTracker
        private set
    lateinit var iconCache: IconCache
        private set
    lateinit var activeState: ActiveState
        private set

    override fun onCreate() {
        super.onCreate()
        store = LanotifyStore(this)
        tokenCipher = TokenCipher()
        deviceSender = DeviceSender(tokenCipher)
        ssidTracker = SsidTracker(applicationContext)
        iconCache = IconCache(this)
        activeState = ActiveState()
    }
}
