-keep class dev.local.embedded.EmbeddedEngine { public *; }
# Retain service providers instantiated through DexClassLoader resources.
-keep class kotlinx.coroutines.android.AndroidDispatcherFactory { *; }
-keep class kotlinx.coroutines.android.AndroidExceptionPreHandler { *; }
