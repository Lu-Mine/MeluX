package io.github.lumine.melux.source.di

import io.github.lumine.melux.core.platform.MeluxPaths
import io.github.lumine.melux.source.script.HostDevice
import io.github.lumine.melux.source.script.InstallationIds
import io.github.lumine.melux.source.script.PluginStore
import io.github.lumine.melux.source.script.ScriptRuntime
import io.github.lumine.melux.source.script.SourceManager
import org.koin.dsl.module

val sourceModule = module {
    single { PluginStore(MeluxPaths.plugins) }
    single { InstallationIds(MeluxPaths.root.resolve("installations")) }
    single { ScriptRuntime { instanceKey -> HostDevice.system(get<InstallationIds>().of(instanceKey)) } }
    single { SourceManager(get(), get(), get(), MeluxPaths.artwork) }
}
