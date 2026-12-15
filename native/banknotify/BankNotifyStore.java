package com.shipper.pro;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class BankNotifyStore {
    private static final String PREFS_NAME = "shipper_bank_notify_prefs";
    private static final String KEY_PENDING_EVENTS = "pending_events_json";
    private static final String KEY_RECENT_DEDUPE = "recent_dedupe_json";
    private static final String KEY_WATCHED_PACKAGES = "watched_packages_json";
    private static final String KEY_CANDIDATE_PACKAGES = "candidate_packages_json";
    private static final String KEY_CONNECTED = "listener_connected";
    private static final String KEY_LAST_CONNECTED_AT = "listener_last_connected_at";
    private static final String KEY_LAST_NOTIF_AT = "last_notif_at";
    private static final String KEY_LAST_NOTIF_PKG = "last_notif_pkg";
    private static final String KEY_LAST_NOTIF_NOTE = "last_notif_note";

    private static final long MAX_AGE_MS = 48L * 3600L * 1000L;
    private static final long DEDUPE_WINDOW_MS = 120L * 1000L;
    private static final int MAX_EVENTS = 200;
    private static final int MAX_CANDIDATES = 50;

    private static final Object LOCK = new Object();

    private BankNotifyStore() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static JSONArray readArray(SharedPreferences sp, String key) {
        String raw = sp.getString(key, "[]");
        try {
            return new JSONArray(raw);
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    private static JSONObject readObject(SharedPreferences sp, String key) {
        String raw = sp.getString(key, "{}");
        try {
            return new JSONObject(raw);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static JSONArray pruneAndCapEvents(JSONArray arr, long nowMs) {
        long cutoff = nowMs - MAX_AGE_MS;
        JSONArray filtered = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) continue;
            long ts = obj.optLong("ts", 0L);
            if (ts >= cutoff) {
                filtered.put(obj);
            }
        }
        if (filtered.length() <= MAX_EVENTS) {
            return filtered;
        }
        JSONArray capped = new JSONArray();
        int start = filtered.length() - MAX_EVENTS;
        for (int i = start; i < filtered.length(); i++) {
            capped.put(filtered.optJSONObject(i));
        }
        return capped;
    }

    public static JSONObject enqueueEvent(Context ctx, String pkg, String text, long nowMs) {
        if (pkg == null || pkg.isEmpty() || text == null || text.trim().isEmpty()) {
            return null;
        }
        synchronized (LOCK) {
            SharedPreferences sp = prefs(ctx);
            JSONArray pending = pruneAndCapEvents(readArray(sp, KEY_PENDING_EVENTS), nowMs);
            JSONArray recent = readArray(sp, KEY_RECENT_DEDUPE);
            JSONArray freshRecent = new JSONArray();
            long dedupeCutoff = nowMs - DEDUPE_WINDOW_MS;

            boolean isDup = false;
            for (int i = 0; i < recent.length(); i++) {
                JSONObject item = recent.optJSONObject(i);
                if (item == null) continue;
                long ts = item.optLong("ts", 0L);
                if (ts >= dedupeCutoff) {
                    freshRecent.put(item);
                    if (pkg.equals(item.optString("pkg")) && text.equals(item.optString("text"))) {
                        isDup = true;
                    }
                }
            }
            if (!isDup) {
                for (int i = 0; i < pending.length(); i++) {
                    JSONObject item = pending.optJSONObject(i);
                    if (item == null) continue;
                    long ts = item.optLong("ts", 0L);
                    if (ts >= dedupeCutoff && pkg.equals(item.optString("pkg")) && text.equals(item.optString("text"))) {
                        isDup = true;
                        break;
                    }
                }
            }

            if (isDup) {
                sp.edit()
                    .putString(KEY_PENDING_EVENTS, pending.toString())
                    .putString(KEY_RECENT_DEDUPE, freshRecent.toString())
                    .apply();
                return null;
            }

            JSONObject ev = new JSONObject();
            try {
                ev.put("id", nowMs + "_" + UUID.randomUUID().toString().substring(0, 8));
                ev.put("ts", nowMs);
                ev.put("pkg", pkg);
                ev.put("text", text);
            } catch (JSONException ignored) {
                return null;
            }

            pending.put(ev);
            pending = pruneAndCapEvents(pending, nowMs);

            JSONObject dedupeEntry = new JSONObject();
            try {
                dedupeEntry.put("ts", nowMs);
                dedupeEntry.put("pkg", pkg);
                dedupeEntry.put("text", text);
                freshRecent.put(dedupeEntry);
            } catch (JSONException ignored) {}

            if (freshRecent.length() > MAX_EVENTS) {
                JSONArray cappedRecent = new JSONArray();
                for (int i = freshRecent.length() - MAX_EVENTS; i < freshRecent.length(); i++) {
                    cappedRecent.put(freshRecent.optJSONObject(i));
                }
                freshRecent = cappedRecent;
            }

            sp.edit()
                .putString(KEY_PENDING_EVENTS, pending.toString())
                .putString(KEY_RECENT_DEDUPE, freshRecent.toString())
                .apply();
            return ev;
        }
    }

    public static JSONArray getPendingEvents(Context ctx) {
        synchronized (LOCK) {
            SharedPreferences sp = prefs(ctx);
            long nowMs = System.currentTimeMillis();
            JSONArray pending = pruneAndCapEvents(readArray(sp, KEY_PENDING_EVENTS), nowMs);
            sp.edit().putString(KEY_PENDING_EVENTS, pending.toString()).apply();
            return pending;
        }
    }

    public static int ackEvents(Context ctx, Set<String> ids) {
        synchronized (LOCK) {
            SharedPreferences sp = prefs(ctx);
            long nowMs = System.currentTimeMillis();
            JSONArray pending = pruneAndCapEvents(readArray(sp, KEY_PENDING_EVENTS), nowMs);
            JSONArray remaining = new JSONArray();
            for (int i = 0; i < pending.length(); i++) {
                JSONObject obj = pending.optJSONObject(i);
                if (obj == null) continue;
                String id = obj.optString("id", "");
                if (ids == null || !ids.contains(id)) {
                    remaining.put(obj);
                }
            }
            sp.edit().putString(KEY_PENDING_EVENTS, remaining.toString()).apply();
            return remaining.length();
        }
    }

    public static Set<String> getWatchedPackages(Context ctx) {
        synchronized (LOCK) {
            SharedPreferences sp = prefs(ctx);
            JSONArray arr = readArray(sp, KEY_WATCHED_PACKAGES);
            Set<String> out = new HashSet<>();
            for (int i = 0; i < arr.length(); i++) {
                String p = arr.optString(i, "").trim();
                if (!p.isEmpty()) out.add(p);
            }
            return out;
        }
    }

    public static int setWatchedPackages(Context ctx, Set<String> packages) {
        synchronized (LOCK) {
            JSONArray arr = new JSONArray();
            if (packages != null) {
                for (String p : packages) {
                    if (p != null && !p.trim().isEmpty()) {
                        arr.put(p.trim());
                    }
                }
            }
            prefs(ctx).edit().putString(KEY_WATCHED_PACKAGES, arr.toString()).apply();
            return arr.length();
        }
    }

    public static void recordCandidatePackage(Context ctx, String pkg, long nowMs) {
        if (pkg == null || pkg.trim().isEmpty()) return;
        synchronized (LOCK) {
            SharedPreferences sp = prefs(ctx);
            JSONObject obj = readObject(sp, KEY_CANDIDATE_PACKAGES);
            try {
                obj.put(pkg.trim(), nowMs);
            } catch (JSONException ignored) {
                return;
            }
            if (obj.length() > MAX_CANDIDATES) {
                Map<String, Long> sorted = new LinkedHashMap<>();
                JSONArray names = obj.names();
                if (names != null) {
                    String oldestKey = null;
                    long oldestTs = Long.MAX_VALUE;
                    for (int i = 0; i < names.length(); i++) {
                        String k = names.optString(i);
                        long v = obj.optLong(k, 0L);
                        sorted.put(k, v);
                        if (v < oldestTs) {
                            oldestTs = v;
                            oldestKey = k;
                        }
                    }
                    if (oldestKey != null && sorted.size() > MAX_CANDIDATES) {
                        obj.remove(oldestKey);
                    }
                }
            }
            sp.edit().putString(KEY_CANDIDATE_PACKAGES, obj.toString()).apply();
        }
    }

    public static JSONObject getCandidatePackages(Context ctx) {
        synchronized (LOCK) {
            return readObject(prefs(ctx), KEY_CANDIDATE_PACKAGES);
        }
    }

    public static void setConnected(Context ctx, boolean connected, long ts) {
        synchronized (LOCK) {
            SharedPreferences.Editor ed = prefs(ctx).edit().putBoolean(KEY_CONNECTED, connected);
            if (connected && ts > 0) {
                ed.putLong(KEY_LAST_CONNECTED_AT, ts);
            }
            ed.apply();
        }
    }

    public static boolean isConnected(Context ctx) {
        synchronized (LOCK) {
            return prefs(ctx).getBoolean(KEY_CONNECTED, false);
        }
    }

    public static long getLastConnectedAt(Context ctx) {
        synchronized (LOCK) {
            return prefs(ctx).getLong(KEY_LAST_CONNECTED_AT, 0L);
        }
    }

    public static void recordNotifDiag(Context ctx, String pkg, String note, long ts) {
        synchronized (LOCK) {
            prefs(ctx).edit()
                .putLong(KEY_LAST_NOTIF_AT, ts)
                .putString(KEY_LAST_NOTIF_PKG, pkg == null ? "" : pkg)
                .putString(KEY_LAST_NOTIF_NOTE, note == null ? "" : note)
                .apply();
        }
    }

    public static long getLastNotifAt(Context ctx) {
        synchronized (LOCK) {
            return prefs(ctx).getLong(KEY_LAST_NOTIF_AT, 0L);
        }
    }

    public static String getLastNotifPkg(Context ctx) {
        synchronized (LOCK) {
            return prefs(ctx).getString(KEY_LAST_NOTIF_PKG, "");
        }
    }

    public static String getLastNotifNote(Context ctx) {
        synchronized (LOCK) {
            return prefs(ctx).getString(KEY_LAST_NOTIF_NOTE, "");
        }
    }
}
