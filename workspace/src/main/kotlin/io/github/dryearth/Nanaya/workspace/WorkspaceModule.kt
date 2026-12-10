package io.github.dryearth.Nanaya.workspace

/**
 * Identity of the APK that hosts this module.
 *
 * Inside the Nanaya app process this is the real application id (including the
 * debug suffix). Inside hooked SystemUI / Launcher / system_server processes it
 * is initialized from [io.github.libxposed.api.XposedModule.getModuleApplicationInfo].
 */
object WorkspaceModule {
    const val DEFAULT_PACKAGE = "io.github.dryearth.Nanaya"

    @Volatile
    var packageName: String = DEFAULT_PACKAGE
        private set

    fun initialize(packageName: String) {
        if (packageName.isNotBlank()) this.packageName = packageName
    }
}
