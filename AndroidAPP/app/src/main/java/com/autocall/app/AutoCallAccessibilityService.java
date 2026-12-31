package com.autocall.app;

import android.Manifest;
import android.app.Notification;
import android.accessibilityservice.AccessibilityService;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.telecom.TelecomManager;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class AutoCallAccessibilityService extends AccessibilityService {
    public static final String PREFERENCES_NAME = "autocall_settings";
    public static final String KEY_KEYWORDS = "keywords";
    public static final String KEY_EXCLUDED_KEYWORDS = "excluded_keywords";
    public static final String KEY_AUTO_CALL_ENABLED = "auto_call_enabled";
    public static final String KEY_FLOAT_LOG_ENABLED = "float_log_enabled";
    public static final String KEY_SIM_SLOT_INDEX = "sim_slot_index";
    public static final String KEY_KEEP_ALIVE_ENABLED = "keep_alive_enabled";

    private static final String WECHAT_PACKAGE = "com.tencent.mm";
    private static final String KEY_LAST_HANDLED_PHONE_SHEET = "last_handled_phone_sheet";
    private static final String LOG_TAG = "AutoCall";
    private static final String WECHAT_PHONE_PROMPT = "可能是一个电话号码";
    private static final long WINDOW_SCAN_DEBOUNCE_MS = 30L;
    private static final long CHAT_POLL_INTERVAL_MS = 200L;
    private static final long WECHAT_SCREEN_POLL_INTERVAL_MS = 1_000L;
    private static final long CLICK_SHEET_DEDUPE_MS = 3_000L;
    private static final long SHEET_ABSENCE_CONFIRM_MS = 750L;
    private static final int MAX_NODE_COUNT = 1_200;
    private static final int MAX_TREE_DEPTH = 24;
    private static final int MAX_MATCH_TEXT_NODES = 12;
    private String lastMatchedPhone;
    private final AutomaticCallGate automaticCallGate = new AutomaticCallGate();
    private String awaitingSheetPhone;
    private long awaitingSheetDeadline;
    private boolean sheetResetScheduled;
    private boolean windowScanScheduled;
    private boolean chatPollingScheduled;
    private boolean chatPageVisible;
    private boolean weChatWindowVisible;
    private long scheduledChatPollIntervalMs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable windowScanRunnable = this::scanCurrentWeChatWindow;
    private final Runnable chatPollRunnable = this::pollChatWindow;
    private final Runnable sheetResetRunnable = this::clearHandledPhoneSheetIfAbsent;
    private PhoneSheetCallGate phoneSheetCallGate;
    private FloatingLogOverlay floatingLogOverlay;
    private static AutoCallAccessibilityService activeService;
    private BackgroundLicenseRefresh backgroundLicenseRefresh;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        activeService = this;
        backgroundLicenseRefresh = new BackgroundLicenseRefresh(this);
        backgroundLicenseRefresh.start();
        SharedPreferences preferences = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE);
        phoneSheetCallGate = new PhoneSheetCallGate(
                preferences.getString(KEY_LAST_HANDLED_PHONE_SHEET, null));
        floatingLogOverlay = new FloatingLogOverlay(this);
        logMessage("无障碍服务已连接，仅处理微信事件。");
        if (preferences.getBoolean(KEY_FLOAT_LOG_ENABLED, true)) {
            showFloatingLog();
        }
        scheduleWindowScan();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || !WECHAT_PACKAGE.contentEquals(event.getPackageName())) {
            return;
        }

        int eventType = event.getEventType();
        if (eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
                || eventType == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED) {
            handleWeChatClick(event);
        } else if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                || eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            scheduleWindowScan();
        } else if (eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            handleWeChatNotification(event);
        }
    }

    private void handleWeChatNotification(AccessibilityEvent event) {
        SharedPreferences preferences =
                getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE);
        if (!preferences.getBoolean(KEY_AUTO_CALL_ENABLED, false)) {
            logMessage("收到微信通知；自动匹配呼叫开关已关闭。");
            return;
        }

        List<String> keywords = PhoneMatcher.parseKeywords(
                preferences.getString(KEY_KEYWORDS, PhoneMatcher.DEFAULT_KEYWORDS));
        List<String> exclusions = PhoneMatcher.parseOptionalKeywords(
                preferences.getString(KEY_EXCLUDED_KEYWORDS, ""));
        // Treat each text field as a separate message. Never join a sender/title or
        // multiple notification lines with a number from another message.
        String phone = null;
        CharSequence notificationBody = null;
        if (event.getParcelableData() instanceof Notification) {
            Notification notification = (Notification) event.getParcelableData();
            if (notification.extras != null) {
                notificationBody = notification.extras.getCharSequence(Notification.EXTRA_TEXT);
            }
        }
        if (notificationBody != null && notificationBody.length() > 0) {
            phone = findNotificationPhone(notificationBody, keywords, exclusions);
        } else {
            for (CharSequence text : event.getText()) {
                phone = findNotificationPhone(text, keywords, exclusions);
                if (phone != null) break;
            }
        }
        if (phone == null) {
            logMessage("微信通知未匹配规则；请确认通知显示消息内容且不含排除词。");
        } else {
            handleAutomaticPhone(phone);
        }
    }

    private String findNotificationPhone(CharSequence text, List<String> keywords,
            List<String> exclusions) {
        if (text == null) return null;
        // Inbox-style summaries can contain several separate messages.
        for (String line : text.toString().split("[\\r\\n]+")) {
            PhoneMatcher.Result result = PhoneMatcher.evaluate(line, keywords, exclusions);
            if (result.matches()) return result.phone;
        }
        return null;
    }

    private void handleAutomaticPhone(String phone) {
        long now = SystemClock.elapsedRealtime();
        if (!automaticCallGate.canCall(phone, now)) {
            logMessage("短时间内已请求呼叫号码尾号 " + lastFour(phone) + "，跳过重复事件。");
            return;
        }
        if (handlePhone(phone, true)) {
            automaticCallGate.recordCall(phone, now);
        }
    }

    private void scheduleWindowScan() {
        if (windowScanScheduled) {
            return;
        }
        windowScanScheduled = true;
        mainHandler.postDelayed(windowScanRunnable, WINDOW_SCAN_DEBOUNCE_MS);
    }

    private void scheduleChatPoll() {
        if (!weChatWindowVisible) {
            return;
        }
        long intervalMs = chatPageVisible
                ? CHAT_POLL_INTERVAL_MS
                : WECHAT_SCREEN_POLL_INTERVAL_MS;
        if (chatPollingScheduled && scheduledChatPollIntervalMs == intervalMs) {
            return;
        }
        if (chatPollingScheduled) {
            mainHandler.removeCallbacks(chatPollRunnable);
        }
        chatPollingScheduled = true;
        scheduledChatPollIntervalMs = intervalMs;
        mainHandler.postDelayed(chatPollRunnable, intervalMs);
    }

    private void pollChatWindow() {
        chatPollingScheduled = false;
        scheduledChatPollIntervalMs = 0L;
        if (weChatWindowVisible && !windowScanScheduled) {
            scanCurrentWeChatWindow();
        }
    }

    private void stopChatPolling() {
        chatPollingScheduled = false;
        scheduledChatPollIntervalMs = 0L;
        mainHandler.removeCallbacks(chatPollRunnable);
    }

    private void scanCurrentWeChatWindow() {
        windowScanScheduled = false;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            weChatWindowVisible = false;
            chatPageVisible = false;
            stopChatPolling();
            return;
        }

        try {
            if (!WECHAT_PACKAGE.contentEquals(root.getPackageName())) {
                weChatWindowVisible = false;
                chatPageVisible = false;
                stopChatPolling();
                return;
            }
            weChatWindowVisible = true;

            SharedPreferences preferences =
                    getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE);
            List<String> keywords = PhoneMatcher.parseKeywords(
                    preferences.getString(KEY_KEYWORDS, PhoneMatcher.DEFAULT_KEYWORDS));
            NodeSearch search = new NodeSearch(keywords, PhoneMatcher.parseOptionalKeywords(
                    preferences.getString(KEY_EXCLUDED_KEYWORDS, "")));
            NodeInspection inspection = search.inspect(root, 0);
            boolean callSheetVisible = processWeChatPhoneSheet(search.allText.toString());
            chatPageVisible = isWeChatChatPage(search.allText.toString())
                    || callSheetVisible
                    || phoneSheetCallGate.handledPhone() != null;
            scheduleChatPoll();

            if (callSheetVisible) {
                return;
            }

            if (!preferences.getBoolean(KEY_AUTO_CALL_ENABLED, false)) {
                lastMatchedPhone = null;
                return;
            }

            String phone = inspection == null ? null : inspection.phone;
            if (phone != null) {
                if (!phone.equals(lastMatchedPhone)) {
                    lastMatchedPhone = phone;
                    logMessage("自动扫描命中号码尾号 " + lastFour(phone) + "，准备交给系统呼叫。");
                    handleAutomaticPhone(phone);
                }
            } else {
                lastMatchedPhone = null;
            }
        } finally {
            root.recycle();
        }
    }

    private void handleWeChatClick(AccessibilityEvent event) {
        AccessibilityNodeInfo source = event.getSource();
        String nodeClass = source == null || source.getClassName() == null
                ? "未知" : source.getClassName().toString();
        String eventText = buildEventText(event);
        StringBuilder sourceText = new StringBuilder();
        if (source != null) {
            appendText(sourceText, source.getText());
            appendText(sourceText, source.getContentDescription());
            source.recycle();
        }
        String clickedPhone = PhoneMatcher.findPhoneInText(sourceText.toString());

        if (clickedPhone == null) {
            logMessage("收到微信点击事件但节点没有号码：节点=" + nodeClass
                    + "，文本=" + safeLogText(eventText));
            return;
        }
        if (!phoneSheetCallGate.shouldHandle(clickedPhone)) {
            logMessage("同一微信号码被重复点击；跳过重复呼叫。");
            return;
        }
        logMessage("点击节点直接识别到号码尾号 " + lastFour(clickedPhone)
                + "；不等微信弹窗，立即由 AutoCall 直接请求呼叫。");
        lastMatchedPhone = clickedPhone;
        persistHandledPhoneSheet();
        awaitingSheetPhone = clickedPhone;
        awaitingSheetDeadline = SystemClock.uptimeMillis() + CLICK_SHEET_DEDUPE_MS;
        handlePhone(clickedPhone, false);
    }

    private boolean processWeChatPhoneSheet(String windowText) {
        String dialogPhone = PhoneMatcher.findPhoneNearMarker(
                windowText, WECHAT_PHONE_PROMPT);
        boolean callSheetVisible = hasWeChatPhoneSheet(windowText);
        if (callSheetVisible) {
            lastMatchedPhone = dialogPhone;
            mainHandler.removeCallbacks(sheetResetRunnable);
            sheetResetScheduled = false;
            boolean alreadyCalledFromClick = dialogPhone.equals(awaitingSheetPhone)
                    && SystemClock.uptimeMillis() <= awaitingSheetDeadline;
            awaitingSheetPhone = null;
            awaitingSheetDeadline = 0L;
            if (alreadyCalledFromClick) {
                logMessage("检测到同一次号码点击弹出的确认窗；号码尾号 "
                        + lastFour(dialogPhone) + " 已立即请求呼叫，不重复提交。");
            } else if (phoneSheetCallGate.shouldHandle(dialogPhone)) {
                persistHandledPhoneSheet();
                logMessage("检测到微信号码弹窗，从弹窗读取到号码尾号 "
                        + lastFour(dialogPhone) + "；由 AutoCall 直接请求已选 SIM 呼叫。");
                handlePhone(dialogPhone, false);
            } else {
                logMessage("同一个微信号码弹窗仍在显示；号码尾号 "
                        + lastFour(dialogPhone) + " 已处理，跳过重复呼叫。");
            }
            return true;
        }

        scheduleHandledPhoneSheetReset();
        if (SystemClock.uptimeMillis() > awaitingSheetDeadline) {
            awaitingSheetPhone = null;
            awaitingSheetDeadline = 0L;
        }
        return false;
    }

    private void scheduleHandledPhoneSheetReset() {
        if (phoneSheetCallGate.handledPhone() == null || sheetResetScheduled) {
            return;
        }
        long delay = SHEET_ABSENCE_CONFIRM_MS;
        long clickDeadlineRemaining = awaitingSheetDeadline - SystemClock.uptimeMillis();
        if (awaitingSheetPhone != null && clickDeadlineRemaining > delay) {
            delay = clickDeadlineRemaining;
        }
        sheetResetScheduled = true;
        mainHandler.postDelayed(sheetResetRunnable, delay);
    }

    private void clearHandledPhoneSheetIfAbsent() {
        sheetResetScheduled = false;
        if (phoneSheetCallGate == null || phoneSheetCallGate.handledPhone() == null) {
            return;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return;
        }
        try {
            if (!WECHAT_PACKAGE.contentEquals(root.getPackageName())) {
                return;
            }
            NodeSearch search = new NodeSearch(PhoneMatcher.parseKeywords(
                    getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
                            .getString(KEY_KEYWORDS, PhoneMatcher.DEFAULT_KEYWORDS)),
                    PhoneMatcher.parseOptionalKeywords(getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
                            .getString(KEY_EXCLUDED_KEYWORDS, "")));
            search.inspect(root, 0);
            if (hasWeChatPhoneSheet(search.allText.toString())) {
                return;
            }
        } finally {
            root.recycle();
        }

        long now = SystemClock.uptimeMillis();
        if (awaitingSheetPhone != null && now <= awaitingSheetDeadline) {
            scheduleHandledPhoneSheetReset();
            return;
        }
        phoneSheetCallGate.clear();
        persistHandledPhoneSheet();
        awaitingSheetPhone = null;
        awaitingSheetDeadline = 0L;
        logMessage("已确认微信号码弹窗消失；后续新的号码点击可以正常呼叫。");
    }

    private void persistHandledPhoneSheet() {
        SharedPreferences.Editor editor =
                getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit();
        String handledPhone = phoneSheetCallGate.handledPhone();
        if (handledPhone == null) {
            editor.remove(KEY_LAST_HANDLED_PHONE_SHEET);
        } else {
            editor.putString(KEY_LAST_HANDLED_PHONE_SHEET, handledPhone);
        }
        editor.apply();
    }

    private boolean hasWeChatPhoneSheet(String windowText) {
        return PhoneMatcher.findPhoneNearMarker(windowText, WECHAT_PHONE_PROMPT) != null
                && windowText.contains("复制号码");
    }

    private boolean isWeChatChatPage(String windowText) {
        return windowText.contains("按住说话")
                || windowText.contains("更多功能按钮，已折叠");
    }

    private String safeLogText(String text) {
        String masked = text.replaceAll("\\d", "*").trim();
        if (masked.length() > 48) {
            return masked.substring(0, 48) + "…";
        }
        return masked.isEmpty() ? "<空>" : masked;
    }

    private String buildEventText(AccessibilityEvent event) {
        StringBuilder text = new StringBuilder();
        for (CharSequence value : event.getText()) {
            appendText(text, value);
        }
        appendText(text, event.getContentDescription());
        return text.toString();
    }

    private boolean handlePhone(String phone, boolean automatic) {
        if (!LicenseAccess.cachedLicenseIsUsable(this)) {
            logMessage("授权已过期或待联网验证，跳过本次呼叫请求。");
            return false;
        }
        SharedPreferences preferences =
                getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE);
        if (automatic && !preferences.getBoolean(KEY_AUTO_CALL_ENABLED, false)) {
            logMessage("自动呼叫开关关闭，跳过号码尾号 " + lastFour(phone) + "。");
            return false;
        }
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            logMessage("缺少电话权限；尝试打开系统拨号界面供你确认。");
        }
        callPhone(phone);
        return true;
    }

    @Override
    public void onInterrupt() {
        logMessage("无障碍服务被系统中断。");
    }

    @Override
    public void onDestroy() {
        if (backgroundLicenseRefresh != null) backgroundLicenseRefresh.stop();
        mainHandler.removeCallbacks(windowScanRunnable);
        mainHandler.removeCallbacks(chatPollRunnable);
        mainHandler.removeCallbacks(sheetResetRunnable);
        windowScanScheduled = false;
        stopChatPolling();
        sheetResetScheduled = false;
        chatPageVisible = false;
        weChatWindowVisible = false;
        hideFloatingLog();
        if (activeService == this) {
            activeService = null;
        }
        super.onDestroy();
    }

    public static void setFloatingLogVisible(boolean visible) {
        AutoCallAccessibilityService service = activeService;
        if (service != null) {
            service.getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_FLOAT_LOG_ENABLED, visible)
                    .apply();
            if (visible) {
                service.showFloatingLog();
            } else {
                service.hideFloatingLog();
            }
        }
    }

    private void showFloatingLog() {
        if (floatingLogOverlay == null) {
            return;
        }
        try {
            floatingLogOverlay.show();
            logMessage("运行日志浮窗已显示。");
        } catch (SecurityException | android.view.WindowManager.BadTokenException exception) {
            Log.e(LOG_TAG, "Could not show accessibility log overlay", exception);
        }
    }

    private void hideFloatingLog() {
        if (floatingLogOverlay != null) {
            floatingLogOverlay.hide();
        }
    }

    private void logMessage(String message) {
        String timestamp = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        String line = timestamp + "  " + message;
        Log.i(LOG_TAG, line);
        AppLog.write(this, line);
        if (floatingLogOverlay != null) {
            floatingLogOverlay.append(line);
        }
    }

    private String lastFour(String phone) {
        return phone.length() <= 4 ? phone : phone.substring(phone.length() - 4);
    }

    private void callPhone(String phone) {
        try {
            TelecomManager telecomManager = getSystemService(TelecomManager.class);
            if (telecomManager == null) {
                logMessage("系统 Telecom 服务不可用，改为打开拨号界面。");
                openDialer(phone);
                return;
            }
            int selectedSlot = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
                    .getInt(KEY_SIM_SLOT_INDEX, -1);
            Bundle extras = null;
            if (selectedSlot >= 0
                    && checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                    == PackageManager.PERMISSION_GRANTED) {
                android.telecom.PhoneAccountHandle phoneAccountHandle = null;
                try {
                    phoneAccountHandle = SimAccountHelper.findForSlot(this, selectedSlot);
                } catch (SecurityException exception) {
                    logMessage("读取所选 SIM 卡失败；未指定呼出卡，交由 Android 选择默认线路。");
                }
                if (phoneAccountHandle != null) {
                    extras = new Bundle();
                    extras.putParcelable(
                            TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, phoneAccountHandle);
                    logMessage("正在通过 TelecomManager.placeCall 请求系统呼叫号码尾号 "
                            + lastFour(phone) + "，SIM 卡 " + (selectedSlot + 1) + "。");
                } else {
                    logMessage("所选 SIM 卡当前不可用；未指定呼出卡，交由 Android 选择默认线路。");
                }
            } else {
                logMessage(selectedSlot < 0
                        ? "尚未选择 SIM 卡；未指定呼出卡，交由 Android 选择默认线路。"
                        : "缺少 SIM 卡状态权限；未指定呼出卡，交由 Android 选择默认线路。");
            }
            telecomManager.placeCall(Uri.fromParts("tel", phone, null), extras);
            logMessage(extras == null
                    ? "已将呼叫请求交给 Android Telecom 服务，由系统选择呼出线路。"
                    : "已将呼叫请求交给 Android Telecom 服务，使用 SIM 卡 "
                            + (selectedSlot + 1) + "。");
        } catch (SecurityException exception) {
            Log.e(LOG_TAG, "Android denied the direct phone call", exception);
            logMessage("系统拒绝直接呼叫，退回系统拨号界面。");
            openDialer(phone);
        } catch (RuntimeException exception) {
            Log.e(LOG_TAG, "Telecom could not place the direct phone call", exception);
            logMessage("系统 Telecom 无法发起呼叫，尝试打开拨号界面。");
            openDialer(phone);
        }
    }

    private void openDialer(String phone) {
        Intent dialIntent = new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null));
        dialIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(dialIntent);
            logMessage("已打开系统拨号界面；若未自动呼叫，请在拨号器确认。");
        } catch (SecurityException | ActivityNotFoundException exception) {
            Log.e(LOG_TAG, "Could not open the system dialer", exception);
            logMessage("系统拨号界面也无法打开，请检查设备拨号器。");
            Toast.makeText(this, R.string.call_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void appendText(StringBuilder builder, CharSequence text) {
        if (text != null && text.length() > 0) {
            builder.append(text).append(' ');
        }
    }

    private final class NodeSearch {
        private final List<String> keywords;
        private final List<String> exclusions;
        private final StringBuilder allText = new StringBuilder();
        private int visitedNodes;

        private NodeSearch(List<String> keywords, List<String> exclusions) {
            this.keywords = keywords;
            this.exclusions = exclusions;
        }

        private NodeInspection inspect(AccessibilityNodeInfo node, int depth) {
            if (node == null || depth > MAX_TREE_DEPTH || visitedNodes >= MAX_NODE_COUNT) {
                return null;
            }
            visitedNodes++;

            StringBuilder subtreeText = new StringBuilder();
            int textNodeCount = 0;
            CharSequence ownText = node.getText();
            CharSequence ownDescription = node.getContentDescription();
            appendText(subtreeText, ownText);
            appendText(subtreeText, ownDescription);
            appendText(allText, ownText);
            appendText(allText, ownDescription);
            if (hasText(ownText)) {
                textNodeCount++;
            }
            if (hasText(ownDescription)) {
                textNodeCount++;
            }

            String matchedPhone = null;
            for (int index = 0; index < node.getChildCount(); index++) {
                if (visitedNodes >= MAX_NODE_COUNT) {
                    break;
                }
                AccessibilityNodeInfo child = node.getChild(index);
                if (child == null) {
                    continue;
                }
                try {
                    NodeInspection childInspection = inspect(child, depth + 1);
                    if (childInspection != null) {
                        if (matchedPhone == null) {
                            matchedPhone = childInspection.phone;
                        }
                        subtreeText.append(childInspection.text);
                        textNodeCount += childInspection.textNodeCount;
                    }
                    if (textNodeCount > MAX_MATCH_TEXT_NODES) {
                        textNodeCount = MAX_MATCH_TEXT_NODES + 1;
                    }

                } finally {
                    child.recycle();
                }
            }
            // Match only text belonging to one node, never a container assembled
            // from separate chat bubbles. This favors missed calls over wrong calls.
            if (matchedPhone == null) {
                PhoneMatcher.Result textResult = PhoneMatcher.evaluate(
                        ownText == null ? "" : ownText.toString(), keywords, exclusions);
                PhoneMatcher.Result descriptionResult = PhoneMatcher.evaluate(
                        ownDescription == null ? "" : ownDescription.toString(), keywords, exclusions);
                if (textResult.matches()) matchedPhone = textResult.phone;
                else if (descriptionResult.matches()) matchedPhone = descriptionResult.phone;
            }
            return new NodeInspection(subtreeText.toString(), textNodeCount, matchedPhone);
        }

    }

    private boolean hasText(CharSequence text) {
        return text != null && text.length() > 0;
    }

    private static final class NodeInspection {
        private final String text;
        private final int textNodeCount;
        private final String phone;

        private NodeInspection(String text, int textNodeCount, String phone) {
            this.text = text;
            this.textNodeCount = textNodeCount;
            this.phone = phone;
        }
    }
}
