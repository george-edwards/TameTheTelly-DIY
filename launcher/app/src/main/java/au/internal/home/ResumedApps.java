// SPDX-License-Identifier: GPL-3.0-only
package au.internal.home;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The tracked activities that have been resumed and not yet stopped, built from the usage event stream.
 * A stop can be missed (it turns up late on a busy TV, or the TV loses power), and an entry that never goes away
 * makes every other app look like a timed one. So entries carry the time they were resumed (wall clock, as the events do),
 * and dropBefore() clears the ones that can't be on screen any more.
 */
final class ResumedApps {
    private static final class Entry {
        final String pkg;
        final long at;
        Entry(String pkg, long at) { this.pkg = pkg; this.at = at; }
    }

    private final Map<String, Entry> up = new HashMap<>();   // "pkg/class" -> entry

    void resumed(String pkg, String cls, long at) { up.put(pkg + "/" + cls, new Entry(pkg, at)); }

    /** A stop older than the latest resume is about an earlier showing: ignored. */
    void stopped(String pkg, String cls, long at) {
        Entry e = up.get(pkg + "/" + cls);
        if (e != null && e.at <= at) up.remove(pkg + "/" + cls);
    }

    void removePkg(String pkg) { up.values().removeIf(e -> e.pkg.equals(pkg)); }

    /** Forget everything resumed before `at`. True if there was anything. */
    boolean dropBefore(long at) { return up.values().removeIf(e -> e.at < at); }

    void clear() { up.clear(); }
    boolean isEmpty() { return up.isEmpty(); }

    Set<String> pkgs() {
        Set<String> out = new HashSet<>();
        for (Entry e : up.values()) out.add(e.pkg);
        return out;
    }
}
