package dev.antiskydive.sample

import android.app.Application
import android.util.Log
import dev.antiskydive.AntiSkydive
import dev.antiskydive.SkydiveMode
import dev.antiskydive.android.install

class SampleApp : Application() {
    override fun onCreate() {
        super.onCreate()
        installGuard(SkydiveMode.EVENT, block = false)

        // The single, central place where the R&D team handles every detection.
        AntiSkydive.onSkydive { error ->
            Log.w("SampleApp", "skydive: ${error.toJson()}")
        }
    }

    fun installGuard(mode: SkydiveMode, block: Boolean) {
        AntiSkydive.install(this) {
            this.mode = mode
            this.block = block
            source = "sample"
            report = { Log.i("SampleApp", "report: ${it.toJson()}") }
            fatalHandler = { Log.e("SampleApp", "throw mode: ${it.message}") }
        }
    }
}
