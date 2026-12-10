# LSPosed loads the entry class by name from META-INF/xposed/java_init.list.
# libxposed is compileOnly; keep the whole engine so R8 cannot strip or merge
# classes that are reached through hidden framework APIs and reflection.
-dontwarn io.github.libxposed.**
-adaptresourcefilecontents META-INF/xposed/java_init.list
-keep class io.github.dryearth.Nanaya.workspace.** { *; }
