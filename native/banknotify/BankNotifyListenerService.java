package com.shipper.pro;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public class BankNotifyListenerService extends NotificationListenerService {
    public interface EventCallback {
        void onBankEvent(JSONObject event);
    }

    private static volatile boolean sConnected = false;
    private static volatile long sLastConnectedAt = 0L;
    private static volatile EventCallback sCallback = null;

    private static final Pattern MONEY_PATTERN = Pattern.compile(
        "\\d[\\d.,]*\\s?(?:VND|VNĐ|đ|₫)",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern PLUS_MONEY_PATTERN = Pattern.compile(
        "\\+\\s?\\d[\\d.,]*\\s?(?:VND|VNĐ|đ|₫)",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern MINUS_MONEY_PATTERN = Pattern.compile(
        "(?:^|[\\s:|])-\\s?\\d[\\d.,]*\\s?(?:VND|VNĐ|đ|₫)",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern IN_KEYWORDS = Pattern.compile("\\b(tang|ghi\\s*co|nhan|cong)\\b");
    private static final Pattern OUT_KEYWORDS = Pattern.compile("\\b(giam|ghi\\s*no|tru|rut\\s*tien)\\b");

    public static void setEventCallback(EventCallback cb) {
        sCallback = cb;
    }

    public static boolean isServiceConnected() {
        return sConnected;
    }

    public static long getLastConnectedAt() {
        return sLastConnectedAt;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        long now = System.currentTimeMillis();
        sConnected = true;
        sLastConnectedAt = now;
        BankNotifyStore.setConnected(this, true, now);
        // Recover bank notifications that arrived while the listener was unbound/asleep.
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification sbn : active) {
                    handleNotification(sbn);
                }
            }
        } catch (Exception ignored) {}
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        sConnected = false;
        BankNotifyStore.setConnected(this, false, 0L);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        handleNotification(sbn);
    }

    private void handleNotification(StatusBarNotification sbn) {
        if (sbn == null) return;
        String pkg = sbn.getPackageName();
        if (pkg == null || pkg.isEmpty() || pkg.equals(getPackageName())) {
            return;
        }
        Notification notification = sbn.getNotification();
        if (notification == null) return;

        long eventTs = sbn.getPostTime() > 0 ? sbn.getPostTime() : System.currentTimeMillis();
        String fullText = extractFullText(notification);
        Set<String> watched = BankNotifyStore.getWatchedPackages(this);
        if (fullText.isEmpty() || !MONEY_PATTERN.matcher(fullText).find()) {
            if (watched.contains(pkg)) {
                BankNotifyStore.recordNotifDiag(this, pkg, "no_money", eventTs);
            }
            return;
        }

        if (watched.contains(pkg)) {
            BankNotifyStore.recordNotifDiag(this, pkg, "watched", eventTs);
            JSONObject ev = BankNotifyStore.enqueueEvent(this, pkg, fullText, eventTs);
            EventCallback cb = sCallback;
            if (ev != null && cb != null) {
                try {
                    cb.onBankEvent(ev);
                } catch (Exception ignored) {}
            }
        } else if (looksLikeIncomingMoney(fullText)) {
            BankNotifyStore.recordNotifDiag(this, pkg, "candidate", eventTs);
            BankNotifyStore.recordCandidatePackage(this, pkg, eventTs);
        }
    }

    private static String extractFullText(Notification notification) {
        Bundle extras = notification.extras;
        List<String> parts = new ArrayList<>();
        if (extras != null) {
            String title = charSeqToString(extras.getCharSequence(Notification.EXTRA_TITLE));
            String subText = charSeqToString(extras.getCharSequence(Notification.EXTRA_SUB_TEXT));
            String text = charSeqToString(extras.getCharSequence(Notification.EXTRA_TEXT));
            String bigText = charSeqToString(extras.getCharSequence(Notification.EXTRA_BIG_TEXT));

            addUnique(parts, title);
            addUnique(parts, subText);
            if (!bigText.isEmpty()) {
                addUnique(parts, bigText);
                if (!text.isEmpty() && !bigText.contains(text)) {
                    addUnique(parts, text);
                }
            } else {
                addUnique(parts, text);
            }

            CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null) {
                String joinedSoFar = TextUtils.join("\n", parts);
                for (CharSequence line : lines) {
                    String s = charSeqToString(line);
                    if (!s.isEmpty() && !joinedSoFar.contains(s)) {
                        addUnique(parts, s);
                    }
                }
            }
        }
        if (parts.isEmpty() && notification.tickerText != null) {
            addUnique(parts, notification.tickerText.toString());
        }
        return TextUtils.join("\n", parts).trim();
    }

    private static String charSeqToString(CharSequence cs) {
        return cs == null ? "" : cs.toString().trim();
    }

    private static void addUnique(List<String> parts, String value) {
        if (value == null || value.isEmpty()) return;
        for (String existing : parts) {
            if (existing.equals(value)) return;
        }
        parts.add(value);
    }

    private static boolean looksLikeIncomingMoney(String text) {
        if (PLUS_MONEY_PATTERN.matcher(text).find()) {
            return true;
        }
        if (MINUS_MONEY_PATTERN.matcher(text).find()) {
            return false;
        }
        String folded = foldVi(text);
        if (OUT_KEYWORDS.matcher(folded).find() && !IN_KEYWORDS.matcher(folded).find()) {
            return false;
        }
        return IN_KEYWORDS.matcher(folded).find();
    }

    private static String foldVi(String input) {
        String nfd = Normalizer.normalize(input == null ? "" : input, Normalizer.Form.NFD);
        return nfd
            .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
            .replace('đ', 'd')
            .replace('Đ', 'D')
            .toLowerCase(Locale.ROOT);
    }
}
