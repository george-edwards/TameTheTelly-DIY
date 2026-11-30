// SPDX-License-Identifier: GPL-3.0-only
package au.internal.home;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Tracks when a YouTube package is invoked directly by another untimed app (for example, Wholphin playing a
 * movie trailer via ACTION_VIEW) so it can open normally full-screen instead of entering kids' mode.
 *
 * Launching YouTube from Home, from a mapped remote button (WatchActivity -> noteHomeLaunch), or from another
 * timed/grown-up app never triggers a bypass.
 */
final class ExternalYouTube {
    static final long HOME_LAUNCH_WINDOW_MS = 10_000L;

    private static final Set<String> TRANSIENT_PACKAGES = new HashSet<>(Arrays.asList(
            "android",
            "com.android.systemui",
            "com.android.intentresolver",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.google.android.packageinstaller",
            "com.android.packageinstaller"
    ));

    private final String selfPkg;
    private String lastExternalCaller;
    private String bypassPkg;
    private final Set<String> bypassActivities = new HashSet<>();
    private String homeLaunchPkg;
    private long homeLaunchUntilMs;

    ExternalYouTube(String selfPkg) {
        this.selfPkg = selfPkg;
    }

    /** Called when Home (tile or mapped remote button via WatchActivity) intentionally launches `pkg`. */
    synchronized void noteHomeLaunch(String pkg, long nowElapsedMs) {
        homeLaunchPkg = pkg;
        homeLaunchUntilMs = nowElapsedMs + HOME_LAUNCH_WINDOW_MS;
        lastExternalCaller = null;
        if (pkg != null && pkg.equals(bypassPkg)) clearBypass();
    }

    /** Called when Home itself comes back to the top. */
    synchronized void onHomeOnTop() {
        lastExternalCaller = null;
        clearBypass();
    }

    /**
     * Process an ACTIVITY_RESUMED event.
     * Returns true if `pkg` should be bypassed (opened normally, not in kids' mode) because it is a YouTube
     * package invoked directly from an untimed external app.
     */
    synchronized boolean onResumed(String pkg, String className, boolean isTimed, boolean isYoutube,
                                   boolean isGrownUp, long nowElapsedMs) {
        if (pkg == null) return false;
        // FrameHolder is an invisible helper started by Framer while a timed app is already running.
        if (pkg.equals(selfPkg) && className != null && className.endsWith(".FrameHolder")) return false;
        if (TRANSIENT_PACKAGES.contains(pkg)) return false;

        String key = pkg + "/" + className;

        if (isTimed && isYoutube) {
            boolean homeLaunched = pkg.equals(homeLaunchPkg) && nowElapsedMs < homeLaunchUntilMs;
            if (homeLaunched) {
                homeLaunchPkg = null;
                lastExternalCaller = null;
                clearBypass();
                return false;
            }
            if (pkg.equals(bypassPkg)) {
                bypassActivities.add(key);
                return true;
            }
            if (lastExternalCaller != null) {
                bypassPkg = pkg;
                bypassActivities.clear();
                bypassActivities.add(key);
                return true;
            }
            clearBypass();
            return false;
        }

        // Any other non-transient app coming to the foreground ends any active YouTube bypass.
        clearBypass();
        if (pkg.equals(selfPkg) || isTimed || isGrownUp) {
            lastExternalCaller = null;
        } else {
            lastExternalCaller = pkg;
        }
        return false;
    }

    /** Process an ACTIVITY_STOPPED event. */
    synchronized void onStopped(String pkg, String className) {
        if (pkg == null || !pkg.equals(bypassPkg)) return;
        bypassActivities.remove(pkg + "/" + className);
        if (bypassActivities.isEmpty()) clearBypass();
    }

    synchronized String activeBypassPkg() { return bypassPkg; }

    private void clearBypass() {
        bypassPkg = null;
        bypassActivities.clear();
    }
}
