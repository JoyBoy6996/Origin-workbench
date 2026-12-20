# Keep Shizuku UserService entry point & AIDL Binder classes
-keep class com.example.ministage.daemon.DisplayDaemonService { *; }
-keep interface com.example.ministage.daemon.IDisplayDaemon { *; }
-keep class com.example.ministage.daemon.IDisplayDaemon$* { *; }
