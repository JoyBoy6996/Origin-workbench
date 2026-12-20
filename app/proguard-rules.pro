# Keep Shizuku UserService entry point & AIDL Binder classes
-keep class com.qtools.workbench.daemon.DisplayDaemonService { *; }
-keep interface com.qtools.workbench.daemon.IDisplayDaemon { *; }
-keep class com.qtools.workbench.daemon.IDisplayDaemon$* { *; }
