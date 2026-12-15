@file:JvmName("AntiSkydiveAndroid")

package dev.antiskydive.android

import android.app.Application
import dev.antiskydive.AntiSkydive
import dev.antiskydive.SkydiveGuardOptions

/**
 * Installs the process-wide [SkydiveGuard] on every activity of [application]. Call once from
 * `Application.onCreate`. Replaces any previously installed global guard.
 */
public fun AntiSkydive.install(application: Application, options: SkydiveGuardOptions = SkydiveGuardOptions()): SkydiveGuard =
    SkydiveGuard.installGlobal(application, options)

/** DSL variant: `AntiSkydive.install(this) { mode = SkydiveMode.THROW }`. */
public inline fun AntiSkydive.install(application: Application, configure: SkydiveGuardOptions.() -> Unit): SkydiveGuard =
    install(application, SkydiveGuardOptions().apply(configure))

/** Uninstalls the global guard and restores every window callback. */
public fun AntiSkydive.uninstall(): Unit = SkydiveGuard.uninstallGlobal()

/** The global guard installed with [install], if any. */
public val AntiSkydive.guard: SkydiveGuard? get() = SkydiveGuard.current
