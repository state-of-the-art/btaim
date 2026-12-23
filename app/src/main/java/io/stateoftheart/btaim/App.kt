package io.stateoftheart.btaim

import android.app.Application
import io.stateoftheart.btaim.data.Store
import io.stateoftheart.btaim.hid.Finder
import io.stateoftheart.btaim.hid.Hid
import io.stateoftheart.btaim.ir.Ir
import kotlinx.coroutines.flow.MutableStateFlow

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Hid.init(this)
        Finder.init(this)
        Ir.init(this)
    }

    companion object {
        /** True while the activity is on screen. */
        val visible = MutableStateFlow(false)

        /** Text another app shared with this one, waiting for the user to say "type it". */
        val shared = MutableStateFlow<String?>(null)
    }
}
