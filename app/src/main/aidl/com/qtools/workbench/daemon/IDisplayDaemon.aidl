package com.qtools.workbench.daemon;

import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

/**
 * IPC contract between the Compose UI process and the Shizuku UserService (UID 2000).
 */
interface IDisplayDaemon {
    /** Creates a VirtualDisplay bound to [surface] and returns its displayId (>= 0), or -1 on error. */
    int createVirtualDisplay(
        String name,
        int width,
        int height,
        int densityDpi,
        in Surface surface
    );

    /** Resizes an existing VirtualDisplay only after the user finishes dragging the resize handle. */
    void resizeVirtualDisplay(int displayId, int width, int height, int densityDpi);

    /** Swaps the backing Surface (e.g. when a TextureView is recreated or parked/unparked). */
    void setVirtualDisplaySurface(int displayId, in Surface surface);

    /** Releases a VirtualDisplay and frees its slot. */
    void releaseVirtualDisplay(int displayId);

    /** Launches [componentName] (e.g. "pkg/cls") directly onto [displayId]. Returns true on success. */
    boolean launchOnDisplay(int displayId, String componentName);

    /** Injects a MotionEvent mapped to [displayId]. */
    boolean injectMotion(int displayId, in MotionEvent event);

    /** Injects a KeyEvent (e.g. Back) mapped to [displayId]. */
    boolean injectKey(int displayId, in KeyEvent event);

    /** Marks active packages as 'active' standby bucket and trims cached background processes. */
    void boostSession(in String[] packages);

    /** Returns true if the app on [displayId] is currently in landscape orientation. */
    boolean isDisplayLandscape(int displayId);

    /** Returns a human-readable ROM/flag diagnostic summary. */
    String getDiagnostics();

    /** Returns the latest permission/launch error message if any, or empty string. */
    String getLastError();

    /** Returns the UID this daemon runs under (2000 for shell via Shizuku). */
    int getUid();

    /** Mandatory Shizuku UserService teardown hook. */
    void destroy();
}
