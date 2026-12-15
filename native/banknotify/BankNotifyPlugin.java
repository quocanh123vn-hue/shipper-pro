package com.shipper.pro;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@CapacitorPlugin(name = "BankNotify")
public class BankNotifyPlugin extends Plugin {
    private static final String MB_PACKAGE = "com.mbmobile";

    @Override
    public void load() {
        super.load();
        BankNotifyListenerService.setEventCallback(event -> {
            if (event == null || !hasListeners("bankEvent")) return;
            try {
                notifyListeners("bankEvent", JSObject.fromJSONObject(event));
            } catch (JSONException ignored) {}
        });
        maybeRequestRebind();
    }

    @Override
    protected void handleOnDestroy() {
        BankNotifyListenerService.setEventCallback(null);
        super.handleOnDestroy();
    }

    private boolean isNotificationAccessEnabled() {
        Context ctx = getContext();
        if (ctx == null) return false;
        String pkg = ctx.getPackageName();
        String flat = Settings.Secure.getString(ctx.getContentResolver(), "enabled_notification_listeners");
        if (flat == null || flat.isEmpty()) return false;
        ComponentName target = new ComponentName(ctx, BankNotifyListenerService.class);
        String[] entries = flat.split(":");
        for (String entry : entries) {
            ComponentName cn = ComponentName.unflattenFromString(entry);
            if (cn != null && cn.equals(target)) {
                return true;
            }
            if (entry.startsWith(pkg + "/") && entry.contains("BankNotifyListenerService")) {
                return true;
            }
        }
        return false;
    }

    private void maybeRequestRebind() {
        Context ctx = getContext();
        if (ctx == null) return;
        boolean enabled = isNotificationAccessEnabled();
        // Only trust live in-process sConnected; stale SharedPreferences blocks rebind after process kill.
        boolean connected = BankNotifyListenerService.isServiceConnected();
        if (enabled && !connected && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                NotificationListenerService.requestRebind(new ComponentName(ctx, BankNotifyListenerService.class));
            } catch (Exception ignored) {}
        }
    }

    @PluginMethod
    public void getStatus(PluginCall call) {
        maybeRequestRebind();
        Context ctx = getContext();
        boolean enabled = isNotificationAccessEnabled();
        boolean connected = BankNotifyListenerService.isServiceConnected();
        long lastConnected = BankNotifyListenerService.getLastConnectedAt();
        if (lastConnected <= 0 && ctx != null) {
            lastConnected = BankNotifyStore.getLastConnectedAt(ctx);
        }
        JSObject ret = new JSObject();
        ret.put("enabled", enabled);
        ret.put("connected", connected);
        ret.put("lastConnectedAt", lastConnected);
        ret.put("lastNotifAt", ctx != null ? BankNotifyStore.getLastNotifAt(ctx) : 0L);
        ret.put("lastNotifPkg", ctx != null ? BankNotifyStore.getLastNotifPkg(ctx) : "");
        ret.put("lastNotifNote", ctx != null ? BankNotifyStore.getLastNotifNote(ctx) : "");
        call.resolve(ret);
    }

    @PluginMethod
    public void openNotificationAccessSettings(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            call.resolve();
        } catch (Exception e) {
            try {
                Intent fallback = new Intent(Settings.ACTION_SETTINGS);
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(fallback);
                call.resolve();
            } catch (Exception err) {
                call.reject("Cannot open notification settings", err);
            }
        }
    }

    @PluginMethod
    public void openBatterySettings(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            call.resolve();
        } catch (Exception e) {
            try {
                Intent fallback = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                fallback.setData(Uri.parse("package:" + ctx.getPackageName()));
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(fallback);
                call.resolve();
            } catch (Exception err) {
                call.reject("Cannot open battery settings", err);
            }
        }
    }

    @PluginMethod
    public void setWatchedPackages(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        JSArray arr = call.getArray("packages", new JSArray());
        Set<String> pkgs = new HashSet<>();
        for (int i = 0; i < arr.length(); i++) {
            try {
                String p = arr.getString(i);
                if (p != null && !p.trim().isEmpty()) {
                    pkgs.add(p.trim());
                }
            } catch (JSONException ignored) {}
        }
        int count = BankNotifyStore.setWatchedPackages(ctx, pkgs);
        JSObject ret = new JSObject();
        ret.put("count", count);
        call.resolve(ret);
    }

    @PluginMethod
    public void getCandidatePackages(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        PackageManager pm = ctx.getPackageManager();
        JSONObject stored = BankNotifyStore.getCandidatePackages(ctx);
        Map<String, Long> merged = new LinkedHashMap<>();

        try {
            pm.getApplicationInfo(MB_PACKAGE, 0);
            merged.put(MB_PACKAGE, stored.optLong(MB_PACKAGE, 0L));
        } catch (Exception ignored) {}

        Iterator<String> it = stored.keys();
        while (it.hasNext()) {
            String pkg = it.next();
            merged.put(pkg, stored.optLong(pkg, 0L));
        }

        JSArray list = new JSArray();
        for (Map.Entry<String, Long> entry : merged.entrySet()) {
            String pkg = entry.getKey();
            String label = resolveLabel(pm, pkg);
            JSObject item = new JSObject();
            item.put("pkg", pkg);
            item.put("label", label);
            item.put("lastSeen", entry.getValue());
            list.put(item);
        }

        JSObject ret = new JSObject();
        ret.put("packages", list);
        call.resolve(ret);
    }

    private String resolveLabel(PackageManager pm, String pkg) {
        try {
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(info);
            if (label != null && label.length() > 0) {
                return label.toString();
            }
        } catch (Exception ignored) {}
        return pkg;
    }

    @PluginMethod
    public void getPendingEvents(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        JSONArray events = BankNotifyStore.getPendingEvents(ctx);
        try {
            JSObject ret = new JSObject();
            ret.put("events", new JSArray(events.toString()));
            call.resolve(ret);
        } catch (JSONException e) {
            call.reject("Failed to serialize events", e);
        }
    }

    @PluginMethod
    public void ackEvents(PluginCall call) {
        Context ctx = getContext();
        if (ctx == null) {
            call.reject("Context unavailable");
            return;
        }
        JSArray arr = call.getArray("ids", new JSArray());
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < arr.length(); i++) {
            try {
                String id = arr.getString(i);
                if (id != null && !id.isEmpty()) {
                    ids.add(id);
                }
            } catch (JSONException ignored) {}
        }
        int remaining = BankNotifyStore.ackEvents(ctx, ids);
        JSObject ret = new JSObject();
        ret.put("remaining", remaining);
        call.resolve(ret);
    }
}
