package com.autocall.app;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.view.Gravity;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class MainActivity extends Activity {
    private static final int REQUEST_CALL_PERMISSION_FOR_AUTO = 1;
    private static final int REQUEST_READ_SIM_PERMISSION = 3;
    private static final int REQUEST_KEEP_ALIVE_NOTIFICATION_PERMISSION = 4;
    private static final int REQUEST_READ_PHONE_NUMBERS_PERMISSION = 5;
    private static final String FILE_PROVIDER_SUFFIX = ".fileprovider";

    private SharedPreferences preferences;
    private EditText keywordsInput;
    private EditText excludedKeywordsInput;
    private String excludedKeywordsDraft;
    private Spinner simSpinner;
    private Switch autoCallSwitch;
    private Switch floatingLogSwitch;
    private Switch keepAliveSwitch;
    private Button simPermissionButton;
    private Button batteryOptimizationButton;
    private TextView phoneState, accessibilityState;
    private TextView serviceStatus;
    private TextView licenseStatus;
    private List<SimAccountHelper.SimAccount> simAccounts = new ArrayList<>();
    private boolean loadingSimAccounts;
    private boolean updatingKeepAliveSwitch;
    private boolean updatingAutoCallSwitch;
    private boolean showingSettings;
    private boolean showingNotificationSettings;
    private boolean showingPermissions;
    private boolean permissionFlowActive;
    private boolean authorizationCheckInProgress;
    private boolean appContentInitialized;
    private String keywordDraft;
    private String permissionNotice;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        preferences = getSharedPreferences(AutoCallAccessibilityService.PREFERENCES_NAME, MODE_PRIVATE);
        AppLog.write(this, "应用界面已打开。");
        TextView loading = new TextView(this);
        loading.setText("正在验证账号授权…");
        loading.setTextSize(16);
        loading.setGravity(android.view.Gravity.CENTER);
        setContentView(loading);
    }

    @Override
    protected void onResume() {
        super.onResume();
        AppUpdater.resumeInstall(this);
        if (authorizationCheckInProgress) {
            return;
        }
        authorizationCheckInProgress = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        LicenseGateActivity.checkLicense(this, authorized -> {
            authorizationCheckInProgress = false;
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (!authorized) {
                startActivity(new Intent(this, LicenseGateActivity.class));
                finish();
                return;
            }
            if (!appContentInitialized) {
                appContentInitialized = true;
                buildHomeScreen();
                AppUpdater.check(this, false);
                return;
            }
            refreshHomeState();
        });
    }

    private void refreshHomeState() {
        if (licenseStatus != null) {
            licenseStatus.setText(LicenseAccess.cachedLicenseLabel(this));
        }
        if (showingPermissions) {
            buildPermissionScreen();
        } else if (showingNotificationSettings) {
            refreshNotificationSettingsState();
        } else if (showingSettings) {
            refreshSettingsState();
        } else if (serviceStatus != null) {
            updateHomeStatus();
            refreshKeepAliveSwitch();
        }
    }

    private void buildSettingsScreen() {
        showingSettings = true;
        showingNotificationSettings = false;
        showingPermissions = false;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(24), dp(20), dp(32));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        Button backButton = new Button(this);
        backButton.setText(R.string.back);
        styleButton(backButton, Color.WHITE, Color.rgb(38, 90, 160));
        backButton.setOnClickListener(view -> returnHome());
        header.addView(backButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        TextView title = new TextView(this);
        title.setText(R.string.settings_title);
        title.setTextSize(22);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Color.rgb(24, 39, 61));
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.leftMargin = dp(12);
        header.addView(title, titleParams);
        content.addView(header, matchWrap());

        LinearLayout simCard = createCard();
        addCardTitle(simCard, getString(R.string.sim_card_label),
                "可选：指定呼出 SIM。未设置时使用 Android 默认线路。");
        simSpinner = new Spinner(this);
        addWithTopMargin(simCard, simSpinner, 8);
        simPermissionButton = new Button(this);
        simPermissionButton.setText(R.string.load_sim_cards);
        styleButton(simPermissionButton, Color.rgb(235, 242, 252), Color.rgb(37, 91, 166));
        simPermissionButton.setOnClickListener(view -> requestSimPermission());
        addWithTopMargin(simCard, simPermissionButton, 4);
        TextView simExplanation = createDescription(getString(R.string.sim_card_explanation));
        addWithTopMargin(simCard, simExplanation, 8);
        addWithTopMargin(content, simCard, 14);

        LinearLayout batteryCard = createCard();
        addCardTitle(batteryCard, "后台运行与省电优化", "可选；部分手机限制自动打电话后台运行时可尝试豁免。");
        batteryOptimizationButton = new Button(this);
        batteryOptimizationButton.setOnClickListener(
                view -> requestBatteryOptimizationExemption());
        styleButton(batteryOptimizationButton, Color.rgb(235, 242, 252), Color.rgb(37, 91, 166));
        addWithTopMargin(batteryCard, batteryOptimizationButton, 10);
        addWithTopMargin(content, batteryCard, 14);

        LinearLayout extrasCard = createCard();
        addCardTitle(extrasCard, "运行选项", "这些选项不是开启自动打电话的必需权限。");
        floatingLogSwitch = new Switch(this);
        floatingLogSwitch.setText(R.string.floating_log_toggle);
        floatingLogSwitch.setTextSize(15);
        floatingLogSwitch.setTextColor(Color.rgb(28, 43, 64));
        extrasCard.addView(floatingLogSwitch, matchWrap());
        floatingLogSwitch.setOnCheckedChangeListener((button, checked) -> {
            preferences.edit().putBoolean(
                    AutoCallAccessibilityService.KEY_FLOAT_LOG_ENABLED, checked).apply();
            AutoCallAccessibilityService.setFloatingLogVisible(checked);
        });

        addWithTopMargin(content, extrasCard, 14);

        LinearLayout diagnosticsCard = createCard();
        addCardTitle(diagnosticsCard, "隐私与诊断", "号码与关键词在本机匹配，日志中的号码会隐藏中间位。");
        TextView privacyNote = createDescription(getString(R.string.privacy_explanation));
        addWithTopMargin(diagnosticsCard, privacyNote, 8);
        TextView logDescription = createDescription(getString(R.string.log_privacy_description));
        addWithTopMargin(diagnosticsCard, logDescription, 6);
        addWithTopMargin(content, diagnosticsCard, 14);

        LinearLayout updateCard = createCard();
        addCardTitle(updateCard, "软件更新", getString(R.string.app_version));
        Button updateButton = new Button(this);
        updateButton.setText("检查更新");
        styleButton(updateButton, Color.rgb(235, 242, 252), Color.rgb(37, 91, 166));
        updateButton.setOnClickListener(view -> AppUpdater.check(this, true));
        addWithTopMargin(updateCard, updateButton, 8);
        addWithTopMargin(content, updateCard, 14);

        ScrollView scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setBackgroundColor(Color.rgb(244, 247, 252));
        scrollView.addView(content);
        showScrollPage(scrollView);
        refreshSettingsState();
    }

    private void buildNotificationSettingsScreen() {
        showingSettings = false;
        showingNotificationSettings = true;
        showingPermissions = false;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(24), dp(20), dp(32));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        Button backButton = new Button(this);
        backButton.setText(R.string.back);
        styleButton(backButton, Color.WHITE, Color.rgb(38, 90, 160));
        backButton.setOnClickListener(view -> returnHome());
        header.addView(backButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        TextView title = new TextView(this);
        title.setText(R.string.notification_settings_title);
        title.setTextSize(22);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Color.rgb(24, 39, 61));
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.leftMargin = dp(12);
        header.addView(title, titleParams);
        content.addView(header, matchWrap());

        LinearLayout notificationCard = createCard();
        addCardTitle(notificationCard, "通知提醒", getString(R.string.keep_alive_description));
        keepAliveSwitch = createKeepAliveSwitch();
        addWithTopMargin(notificationCard, keepAliveSwitch, 12);
        Button systemNotificationSettings = new Button(this);
        systemNotificationSettings.setText("系统通知设置");
        styleButton(systemNotificationSettings, Color.rgb(235, 242, 252), Color.rgb(37, 91, 166));
        systemNotificationSettings.setOnClickListener(view -> openNotificationSettings());
        addWithTopMargin(notificationCard, systemNotificationSettings, 8);
        addWithTopMargin(content, notificationCard, 14);

        LinearLayout keywordsCard = createCard();
        addCardTitle(keywordsCard, "匹配规则", "自动呼叫只在微信号码和关键词同时出现时触发。");
        TextView keywordsLabel = createDescription(getString(R.string.keywords_label));
        addWithTopMargin(keywordsCard, keywordsLabel, 12);
        keywordsInput = new EditText(this);
        keywordsInput.setSingleLine(false);
        keywordsInput.setMinLines(2);
        keywordsInput.setHint(R.string.keywords_hint);
        keywordsInput.setText(keywordDraft != null
                ? keywordDraft
                : preferences.getString(
                        AutoCallAccessibilityService.KEY_KEYWORDS,
                        PhoneMatcher.DEFAULT_KEYWORDS));
        addWithTopMargin(keywordsCard, keywordsInput, 6);
        TextView excludedLabel = createDescription("排除关键词（可留空；命中后不自动呼叫）");
        addWithTopMargin(keywordsCard, excludedLabel, 12);
        excludedKeywordsInput = new EditText(this);
        excludedKeywordsInput.setMinLines(2);
        excludedKeywordsInput.setHint("例如：已联系，取消，非南宁；用空格或逗号分隔");
        excludedKeywordsInput.setText(excludedKeywordsDraft != null ? excludedKeywordsDraft
                : preferences.getString(AutoCallAccessibilityService.KEY_EXCLUDED_KEYWORDS, ""));
        addWithTopMargin(keywordsCard, excludedKeywordsInput, 6);
        Button saveKeywords = new Button(this);
        saveKeywords.setText(R.string.save_keywords);
        styleButton(saveKeywords, Color.rgb(37, 91, 166), Color.WHITE);
        saveKeywords.setOnClickListener(view -> saveKeywords());
        addWithTopMargin(keywordsCard, saveKeywords, 8);
        TextView testLabel = createDescription("规则测试：使用当前输入的规则，不会发起电话。每次测试一条消息。");
        addWithTopMargin(keywordsCard, testLabel, 12);
        EditText testInput = new EditText(this);
        testInput.setMinLines(2);
        testInput.setHint("输入一条微信消息，例如：南宁 13800138000");
        addWithTopMargin(keywordsCard, testInput, 6);
        TextView testResult = createDescription("尚未测试");
        Button testButton = new Button(this);
        testButton.setText("测试匹配规则");
        styleButton(testButton, Color.rgb(235, 242, 252), Color.rgb(37, 91, 166));
        testButton.setOnClickListener(view -> {
            if (PhoneMatcher.parseOptionalKeywords(keywordsInput.getText().toString()).isEmpty()) {
                testResult.setText("请先填写至少一个触发关键词。");
                return;
            }
            String sample = testInput.getText().toString();
            if (sample.contains("\n") || sample.contains("\r")) {
                testResult.setText("请只输入一行消息进行测试。");
                return;
            }
            PhoneMatcher.Result result = PhoneMatcher.evaluate(sample,
                    PhoneMatcher.parseOptionalKeywords(keywordsInput.getText().toString()),
                    PhoneMatcher.parseOptionalKeywords(excludedKeywordsInput.getText().toString()));
            if (result.exclusion != null) testResult.setText("不会呼叫：命中排除词“" + result.exclusion + "”。");
            else if (result.keyword == null) testResult.setText("不会呼叫：未命中触发关键词。");
            else if (result.phone == null) testResult.setText("不会呼叫：未识别到手机号。命中关键词：“" + result.keyword + "”。");
            else if (result.multiplePhones) testResult.setText("不会呼叫：同一消息包含多个不同手机号。");
            else testResult.setText("规则匹配：关键词“" + result.keyword + "”，号码尾号 "
                    + result.phone.substring(result.phone.length() - 4) + "。实际呼叫还受开关、授权及权限影响。");
        });
        addWithTopMargin(keywordsCard, testButton, 8);
        addWithTopMargin(keywordsCard, testResult, 8);
        addWithTopMargin(content, keywordsCard, 14);

        ScrollView scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setBackgroundColor(Color.rgb(244, 247, 252));
        scrollView.addView(content);
        showScrollPage(scrollView);
        refreshNotificationSettingsState();
    }

    private GradientDrawable homeGradient(int start, int end, int radius) {
        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{start, end});
        background.setCornerRadius(dp(radius));
        return background;
    }

    private LinearLayout homeRow() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private void addFlexible(LinearLayout row, TextView label) {
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    private TextView homeTitle(String title, int size, int color) {
        TextView label = new TextView(this);
        label.setText(title);
        label.setTextSize(size);
        label.setTextColor(color);
        label.setTypeface(null, android.graphics.Typeface.BOLD);
        return label;
    }

    private void addHomeAction(LinearLayout row, int icon, String label, Runnable action) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(icon);
        button.setContentDescription(label);
        if (Build.VERSION.SDK_INT >= 26) button.setTooltipText(label);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(0x332558BC), createRoundedBackground(0xDDFFFFFF, dp(15)), null));
        button.setOnClickListener(view -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(48), dp(48));
        params.leftMargin = dp(8);
        row.addView(button, params);
    }

    private TextView addPermissionSummary(LinearLayout card, String name) {
        LinearLayout row = homeRow();
        TextView label = createDescription(name);
        label.setTextColor(0xFF405574);
        label.setTextSize(15);
        addFlexible(row, label);
        TextView state = homeTitle("", 13, 0xFF405574);
        state.setPadding(dp(12), dp(5), dp(12), dp(5));
        row.addView(state);
        addWithTopMargin(card, row, 12);
        return state;
    }

    private void renderPermission(TextView state, boolean granted) {
        state.setText(granted ? "已开启" : "未开启");
        state.setTextColor(granted ? 0xFF096655 : 0xFF945014);
        state.setBackground(createRoundedBackground(granted ? 0xFFDDF8EE : 0xFFFFF1DC, dp(16)));
    }

    private void buildHomeScreen() {
        showingSettings = false;
        showingNotificationSettings = false;
        showingPermissions = false;
        ScrollView scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setBackground(homeGradient(0xFFDEEDFF, 0xFFE4F8F5, 0));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(22), dp(18), dp(24));
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(scrollView, (view, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars()
                            | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        LinearLayout header = homeRow();
        ImageView logo = new ImageView(this);
        logo.setBackground(homeGradient(0xFF427CFA, 0xFF1745AA, 15));
        logo.setImageResource(R.drawable.ic_launcher_foreground);
        header.addView(logo, new LinearLayout.LayoutParams(dp(46), dp(46)));
        TextView title = homeTitle(getString(R.string.app_name), 24, 0xFF153465);
        title.setPadding(dp(10), 0, 0, 0);
        addFlexible(header, title);
        addHomeAction(header, R.drawable.ic_export, getString(R.string.export_logs), this::exportLogs);
        addHomeAction(header, R.drawable.ic_logout, "退出登录", () ->
                new android.app.AlertDialog.Builder(this)
                        .setTitle("退出当前账号？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("退出登录", (dialog, which) ->
                                LicenseAccess.logout(this, () -> {
                                    startActivity(new Intent(this, LicenseGateActivity.class));
                                    finish();
                                })).show());
        content.addView(header, matchWrap());
        licenseStatus = createDescription(LicenseAccess.cachedLicenseLabel(this));
        licenseStatus.setTextColor(0xFF476285);
        addWithTopMargin(content, licenseStatus, 12);

        LinearLayout serviceCard = createCard();
        serviceCard.setBackground(homeGradient(0xFF254CC0, 0xFF097FA0, 24));
        serviceCard.setElevation(dp(4));
        LinearLayout serviceRow = homeRow();
        addFlexible(serviceRow, homeTitle("自动打电话", 21, Color.WHITE));
        autoCallSwitch = new Switch(this);
        autoCallSwitch.setContentDescription("自动打电话");
        autoCallSwitch.setMinHeight(dp(48));
        autoCallSwitch.setMinWidth(dp(52));
        autoCallSwitch.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        autoCallSwitch.setTrackTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}}, new int[]{0xFF3BDDB8, 0xFF97B9E4}));
        serviceRow.addView(autoCallSwitch);
        serviceCard.addView(serviceRow, matchWrap());
        serviceStatus = homeTitle("", 15, Color.WHITE);
        serviceCard.addView(serviceStatus, matchWrap());
        autoCallSwitch.setOnCheckedChangeListener((button, checked) -> setAutoCallEnabled(checked));
        Button settings = new Button(this);
        settings.setText("拨号设置");
        settings.setTextColor(0xFF184DA3);
        settings.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_settings, 0, 0, 0);
        settings.setPadding(dp(16), 0, dp(16), 0);
        settings.setMinHeight(dp(48));
        settings.setBackground(new android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(0x332558BC), createRoundedBackground(0xFFF2F8FF, dp(14)), null));
        settings.setOnClickListener(view -> buildSettingsScreen());
        addWithTopMargin(serviceCard, settings, 18);
        addWithTopMargin(content, serviceCard, 16);

        LinearLayout permissions = createCard();
        permissions.setBackground(homeGradient(Color.WHITE, 0xFFF6FAFF, 22));
        LinearLayout permissionRow = homeRow();
        addFlexible(permissionRow, homeTitle("必要权限", 18, 0xFF19345C));
        TextView check = homeTitle("检查权限  ›", 14, 0xFF2459BA);
        check.setGravity(Gravity.CENTER_VERTICAL);
        check.setMinHeight(dp(48));
        permissionRow.addView(check);
        permissions.addView(permissionRow, matchWrap());
        permissions.setOnClickListener(view -> {
            permissionFlowActive = false;
            permissionNotice = null;
            buildPermissionScreen();
        });
        phoneState = addPermissionSummary(permissions, "拨打电话");
        accessibilityState = addPermissionSummary(permissions, "无障碍服务");
        addWithTopMargin(content, permissions, 16);

        LinearLayout notificationCard = createCard();
        notificationCard.setBackground(homeGradient(0xFFF5FEFF, 0xFFCDF4EB, 22));
        LinearLayout reminder = homeRow();
        addFlexible(reminder, homeTitle("通知提醒", 18, 0xFF124C59));
        keepAliveSwitch = createKeepAliveSwitch();
        keepAliveSwitch.setText(null);
        keepAliveSwitch.setContentDescription("通知提醒");
        keepAliveSwitch.setMinHeight(dp(48));
        reminder.addView(keepAliveSwitch);
        notificationCard.addView(reminder, matchWrap());
        TextView hint = createDescription("在通知栏显示运行状态");
        hint.setTextColor(0xFF43666D);
        notificationCard.addView(hint, matchWrap());
        TextView more = homeTitle("通知与自启动设置  ›", 14, 0xFF076D69);
        more.setGravity(Gravity.CENTER_VERTICAL);
        more.setMinHeight(dp(48));
        addWithTopMargin(notificationCard, more, 4);
        notificationCard.setOnClickListener(view -> buildNotificationSettingsScreen());
        addWithTopMargin(content, notificationCard, 16);

        scrollView.addView(content);
        showScrollPage(scrollView);
        updateHomeStatus();
    }

    private void buildPermissionScreen() {
        showingPermissions = true;
        showingSettings = false;
        showingNotificationSettings = false;
        boolean callGranted = hasCallPhonePermission();
        boolean accessibilityGranted = isAccessibilityServiceEnabled();
        boolean requiredPermissionsGranted = callGranted && accessibilityGranted;

        ScrollView scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setBackgroundColor(Color.rgb(244, 247, 252));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(24), dp(20), dp(32));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        Button backButton = new Button(this);
        backButton.setText(R.string.back);
        styleButton(backButton, Color.WHITE, Color.rgb(38, 90, 160));
        backButton.setOnClickListener(view -> {
            permissionFlowActive = false;
            permissionNotice = null;
            returnHome();
        });
        header.addView(backButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        TextView title = new TextView(this);
        title.setText("权限检查");
        title.setTextSize(22);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Color.rgb(24, 39, 61));
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.leftMargin = dp(12);
        header.addView(title, titleParams);
        content.addView(header, matchWrap());

        LinearLayout requiredCard = createCard();
        addCardTitle(requiredCard, "自动打电话所需权限", "完成这两项后，服务才能读取微信并发起呼叫。");
        addPermissionStatusRow(
                requiredCard,
                "电话权限",
                "用于将匹配到的号码交给 Android 呼叫。",
                callGranted,
                true,
                "已授权",
                "待授权");
        addPermissionStatusRow(
                requiredCard,
                "无障碍服务",
                "仅监听微信界面与通知，用于在本机匹配号码和关键词。",
                accessibilityGranted,
                true,
                "已开启",
                "待开启");
        addWithTopMargin(content, requiredCard, 14);

        LinearLayout optionalCard = createCard();
        addCardTitle(optionalCard, "可选权限", "这些权限仅在使用对应功能时需要，不影响开启核心服务。");
        boolean simGranted = checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED
                && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                || checkSelfPermission(Manifest.permission.READ_PHONE_NUMBERS)
                == PackageManager.PERMISSION_GRANTED);
        boolean notificationsGranted = areNotificationsEnabled()
                && (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED);
        addPermissionStatusRow(
                optionalCard,
                "读取 SIM 通话账户",
                "仅在手动选择默认呼出 SIM 时需要。",
                simGranted,
                false,
                "已授权",
                "未开启");
        addPermissionStatusRow(
                optionalCard,
                "通知权限",
                "仅在启用通知提醒时需要。",
                notificationsGranted,
                false,
                "已授权",
                "未开启");
        addPermissionStatusRow(
                optionalCard,
                "省电优化豁免",
                "可选；部分手机限制后台运行时可尝试开启。",
                isIgnoringBatteryOptimizations(),
                false,
                "已豁免",
                "未豁免");
        addWithTopMargin(content, optionalCard, 14);

        if (permissionNotice != null && !permissionNotice.isEmpty()) {
            TextView notice = createDescription(permissionNotice);
            notice.setTextColor(Color.rgb(170, 64, 81));
            notice.setBackground(createRoundedBackground(Color.rgb(255, 240, 242), dp(12)));
            notice.setPadding(dp(12), dp(10), dp(12), dp(10));
            addWithTopMargin(content, notice, 12);
        }

        LinearLayout actionCard = createCard();
        if (requiredPermissionsGranted) {
            TextView readyTitle = new TextView(this);
            readyTitle.setText("必要权限已就绪");
            readyTitle.setTextSize(17);
            readyTitle.setTypeface(null, android.graphics.Typeface.BOLD);
            readyTitle.setTextColor(Color.rgb(46, 139, 118));
            actionCard.addView(readyTitle, matchWrap());
            TextView readyHint = createDescription(permissionFlowActive
                    ? "确认后开启自动打电话。"
                    : "当前必要权限完整，可以返回首页。");
            addWithTopMargin(actionCard, readyHint, 4);
            Button finishButton = new Button(this);
            finishButton.setText(permissionFlowActive
                    ? "完成并开启自动打电话" : "返回首页");
            styleButton(finishButton, Color.rgb(37, 91, 166), Color.WHITE);
            finishButton.setOnClickListener(view -> {
                if (permissionFlowActive) {
                    preferences.edit().putBoolean(
                            AutoCallAccessibilityService.KEY_AUTO_CALL_ENABLED, true).apply();
                    Toast.makeText(this, "自动打电话已开启", Toast.LENGTH_SHORT).show();
                }
                permissionFlowActive = false;
                permissionNotice = null;
                buildHomeScreen();
            });
            addWithTopMargin(actionCard, finishButton, 12);
        } else if (!permissionFlowActive) {
            TextView checkHint = createDescription("发现尚未完成的必要权限。继续后会按步骤引导授权。");
            actionCard.addView(checkHint, matchWrap());
            Button continueButton = new Button(this);
            continueButton.setText("继续授权");
            styleButton(continueButton, Color.rgb(37, 91, 166), Color.WHITE);
            continueButton.setOnClickListener(view -> {
                permissionFlowActive = true;
                permissionNotice = null;
                buildPermissionScreen();
            });
            addWithTopMargin(actionCard, continueButton, 12);
        } else if (!callGranted) {
            TextView stepTitle = new TextView(this);
            stepTitle.setText("第 1 步：允许电话权限");
            stepTitle.setTextSize(17);
            stepTitle.setTypeface(null, android.graphics.Typeface.BOLD);
            stepTitle.setTextColor(Color.rgb(28, 43, 64));
            actionCard.addView(stepTitle, matchWrap());
            TextView stepHint = createDescription("系统会弹出权限确认。允许后将自动进入下一步。");
            addWithTopMargin(actionCard, stepHint, 4);
            Button actionButton = new Button(this);
            actionButton.setText("允许电话权限");
            styleButton(actionButton, Color.rgb(37, 91, 166), Color.WHITE);
            actionButton.setOnClickListener(view -> requestPermissions(
                    new String[]{Manifest.permission.CALL_PHONE},
                    REQUEST_CALL_PERMISSION_FOR_AUTO));
            addWithTopMargin(actionCard, actionButton, 12);
        } else {
            TextView stepTitle = new TextView(this);
            stepTitle.setText("第 2 步：开启无障碍服务");
            stepTitle.setTextSize(17);
            stepTitle.setTypeface(null, android.graphics.Typeface.BOLD);
            stepTitle.setTextColor(Color.rgb(28, 43, 64));
            actionCard.addView(stepTitle, matchWrap());
            TextView stepHint = createDescription(
                    "在系统页面找到 AutoCall 并开启。仅处理微信界面与通知；返回后会自动检查并进入完成步骤。");
            addWithTopMargin(actionCard, stepHint, 4);
            Button actionButton = new Button(this);
            actionButton.setText("前往开启无障碍服务");
            styleButton(actionButton, Color.rgb(37, 91, 166), Color.WHITE);
            actionButton.setOnClickListener(view -> openAccessibilitySettings());
            addWithTopMargin(actionCard, actionButton, 12);
        }
        addWithTopMargin(content, actionCard, 14);

        Button settingsButton = new Button(this);
        settingsButton.setText("自动打电话设置");
        styleButton(settingsButton, Color.WHITE, Color.rgb(38, 90, 160));
        settingsButton.setOnClickListener(view -> {
            permissionFlowActive = false;
            buildSettingsScreen();
        });
        addWithTopMargin(content, settingsButton, 8);

        scrollView.addView(content);
        showScrollPage(scrollView);
    }

    private void addPermissionStatusRow(
            LinearLayout parent,
            String titleText,
            String descriptionText,
            boolean granted,
            boolean required,
            String grantedText,
            String missingText) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout textColumn = new LinearLayout(this);
        textColumn.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(titleText + (required ? " · 必需" : " · 可选"));
        title.setTextSize(14);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Color.rgb(28, 43, 64));
        textColumn.addView(title, matchWrap());
        TextView description = createDescription(descriptionText);
        LinearLayout.LayoutParams descriptionParams = matchWrap();
        descriptionParams.topMargin = dp(2);
        textColumn.addView(description, descriptionParams);
        row.addView(textColumn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView status = new TextView(this);
        status.setText(granted ? grantedText : missingText);
        status.setTextSize(12);
        status.setTypeface(null, android.graphics.Typeface.BOLD);
        status.setTextColor(granted ? Color.rgb(46, 139, 118) : Color.rgb(175, 120, 45));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.leftMargin = dp(8);
        row.addView(status, statusParams);

        LinearLayout.LayoutParams rowParams = matchWrap();
        rowParams.topMargin = dp(12);
        parent.addView(row, rowParams);
    }

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (ActivityNotFoundException exception) {
            Log.e("AutoCall", "Unable to open accessibility settings", exception);
            Toast.makeText(this, R.string.battery_optimization_unavailable,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void showScrollPage(ScrollView scrollView) {
        scrollView.setFocusableInTouchMode(true);
        setContentView(scrollView);
        scrollView.post(() -> {
            scrollView.scrollTo(0, 0);
            scrollView.requestFocus();
        });
    }

    private boolean hasCallPhonePermission() {
        return checkSelfPermission(Manifest.permission.CALL_PHONE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void updateHomeStatus() {
        if (serviceStatus == null || autoCallSwitch == null) {
            return;
        }
        boolean enabled = preferences.getBoolean(
                AutoCallAccessibilityService.KEY_AUTO_CALL_ENABLED, false);
        updatingAutoCallSwitch = true;
        autoCallSwitch.setChecked(enabled);
        updatingAutoCallSwitch = false;

        boolean phone = hasCallPhonePermission();
        boolean accessibility = isAccessibilityServiceEnabled();
        renderPermission(phoneState, phone);
        renderPermission(accessibilityState, accessibility);
        if (!enabled) {
            serviceStatus.setText("未开启 · 开启前将检查必要权限");
            serviceStatus.setTextColor(0xFFE0EFFF);
        } else if (phone && accessibility) {
            serviceStatus.setText("已开启");
            serviceStatus.setTextColor(0xFFADFFEB);
        } else {
            serviceStatus.setText("已开启 · 请补全下方权限");
            serviceStatus.setTextColor(0xFFFFE3AD);
        }
    }

    @Override
    public void onBackPressed() {
        if (showingSettings || showingNotificationSettings || showingPermissions) {
            permissionFlowActive = false;
            permissionNotice = null;
            returnHome();
            return;
        }
        super.onBackPressed();
    }

    private void returnHome() {
        if (keywordsInput != null) {
            keywordDraft = keywordsInput.getText().toString();
        }
        if (excludedKeywordsInput != null) {
            excludedKeywordsDraft = excludedKeywordsInput.getText().toString();
        }
        buildHomeScreen();
    }

    private void exportLogs() {
        AppLog.write(this, "用户请求导出运行日志。");
        Toast.makeText(this, R.string.preparing_logs, Toast.LENGTH_SHORT).show();
        AppLog.export(this, new AppLog.ExportCallback() {
            @Override
            public void onSuccess(File file) {
                try {
                    Uri uri = FileProvider.getUriForFile(
                            MainActivity.this,
                            getPackageName() + FILE_PROVIDER_SUFFIX,
                            file);
                    Intent shareIntent = new Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.log_share_subject))
                            .putExtra(Intent.EXTRA_STREAM, uri);
                    shareIntent.setClipData(ClipData.newUri(
                            getContentResolver(), getString(R.string.log_share_subject), uri));
                    shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(
                            shareIntent, getString(R.string.share_logs)));
                } catch (ActivityNotFoundException | IllegalArgumentException exception) {
                    Log.e("AutoCall", "Unable to share diagnostic logs", exception);
                    Toast.makeText(MainActivity.this, R.string.log_share_failed,
                            Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onFailure(IOException exception) {
                Log.e("AutoCall", "Unable to export diagnostic logs", exception);
                Toast.makeText(MainActivity.this, R.string.log_export_failed,
                        Toast.LENGTH_LONG).show();
            }
        });
    }

    private void saveKeywords() {
        String keywords = keywordsInput.getText().toString().trim();
        if (PhoneMatcher.parseOptionalKeywords(keywords).isEmpty()) {
            keywordsInput.setError(getString(R.string.keywords_required));
            return;
        }
        String exclusions = excludedKeywordsInput.getText().toString().trim();
        preferences.edit().putString(AutoCallAccessibilityService.KEY_KEYWORDS, keywords)
                .putString(AutoCallAccessibilityService.KEY_EXCLUDED_KEYWORDS, exclusions).apply();
        keywordDraft = keywords;
        excludedKeywordsDraft = exclusions;
        Toast.makeText(this, R.string.keywords_saved, Toast.LENGTH_SHORT).show();
    }

    private void setAutoCallEnabled(boolean enabled) {
        if (updatingAutoCallSwitch) {
            return;
        }
        if (!enabled) {
            preferences.edit().putBoolean(
                    AutoCallAccessibilityService.KEY_AUTO_CALL_ENABLED, false).apply();
            permissionFlowActive = false;
            permissionNotice = null;
            updateHomeStatus();
            return;
        }

        updatingAutoCallSwitch = true;
        autoCallSwitch.setChecked(false);
        updatingAutoCallSwitch = false;
        permissionFlowActive = true;
        permissionNotice = null;
        buildPermissionScreen();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_CALL_PERMISSION_FOR_AUTO
                && requestCode != REQUEST_READ_SIM_PERMISSION
                && requestCode != REQUEST_READ_PHONE_NUMBERS_PERMISSION
                && requestCode != REQUEST_KEEP_ALIVE_NOTIFICATION_PERMISSION) {
            return;
        }
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == REQUEST_KEEP_ALIVE_NOTIFICATION_PERMISSION) {
            if (granted) {
                keepAliveSwitch.setChecked(true);
            } else {
                Toast.makeText(this, R.string.keep_alive_notifications_required,
                        Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQUEST_READ_SIM_PERMISSION) {
            AppLog.write(this, granted
                    ? "读取 SIM 卡状态权限已授予。"
                    : "读取 SIM 卡状态权限被拒绝。");
            if (granted) {
                requestPhoneNumbersPermissionOrLoad();
            } else {
                Toast.makeText(this, R.string.sim_permission_denied, Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQUEST_READ_PHONE_NUMBERS_PERMISSION) {
            AppLog.write(this, granted
                    ? "读取电话号码权限已授予。"
                    : "读取电话号码权限被拒绝。");
            if (granted) {
                loadSimAccounts(true);
            } else {
                Toast.makeText(this, R.string.sim_permission_denied, Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQUEST_CALL_PERMISSION_FOR_AUTO) {
            permissionNotice = granted ? null : "电话权限未开启。自动打电话需要此权限；你可以稍后重试。";
            buildPermissionScreen();
        } else if (granted) {
            Toast.makeText(this, R.string.call_permission_granted, Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, R.string.call_permission_required, Toast.LENGTH_LONG).show();
        }
        if (showingSettings) {
            refreshSettingsState();
        } else if (showingNotificationSettings) {
            refreshNotificationSettingsState();
        } else {
            refreshKeepAliveSwitch();
        }
    }

    private void refreshSettingsState() {
        if (floatingLogSwitch != null) {
            floatingLogSwitch.setChecked(preferences.getBoolean(
                    AutoCallAccessibilityService.KEY_FLOAT_LOG_ENABLED, true));
        }
        if (simSpinner != null) {
            if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                    == PackageManager.PERMISSION_GRANTED) {
                loadSimAccounts(false);
            } else {
                showSimPlaceholder(R.string.sim_permission_needed);
            }
        }
        updateBatteryOptimizationButton();
    }

    private void refreshNotificationSettingsState() {
        refreshKeepAliveSwitch();
    }

    private void refreshKeepAliveSwitch() {
        if (keepAliveSwitch == null) {
            return;
        }
        updatingKeepAliveSwitch = true;
        keepAliveSwitch.setChecked(preferences.getBoolean(
                AutoCallAccessibilityService.KEY_KEEP_ALIVE_ENABLED, false));
        updatingKeepAliveSwitch = false;
    }

    private Switch createKeepAliveSwitch() {
        keepAliveSwitch = new Switch(this);
        keepAliveSwitch.setText(R.string.keep_alive_toggle);
        keepAliveSwitch.setTextSize(15);
        keepAliveSwitch.setTextColor(Color.rgb(28, 43, 64));
        refreshKeepAliveSwitch();
        keepAliveSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (updatingKeepAliveSwitch) {
                return;
            }
            if (checked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                keepAliveSwitch.setChecked(false);
                requestPermissions(
                        new String[]{Manifest.permission.POST_NOTIFICATIONS},
                        REQUEST_KEEP_ALIVE_NOTIFICATION_PERMISSION);
                return;
            }
            if (checked && !areNotificationsEnabled()) {
                keepAliveSwitch.setChecked(false);
                openNotificationSettings();
                return;
            }
            setKeepAliveEnabled(checked);
        });
        return keepAliveSwitch;
    }

    private void setKeepAliveEnabled(boolean enabled) {
        if (!enabled) {
            preferences.edit().putBoolean(
                    AutoCallAccessibilityService.KEY_KEEP_ALIVE_ENABLED, false).apply();
            stopService(new Intent(this, KeepAliveService.class));
            return;
        }

        preferences.edit().putBoolean(
                AutoCallAccessibilityService.KEY_KEEP_ALIVE_ENABLED, true).apply();
        if (!KeepAliveService.startIfEnabled(this)) {
            preferences.edit().putBoolean(
                    AutoCallAccessibilityService.KEY_KEEP_ALIVE_ENABLED, false).apply();
            keepAliveSwitch.setChecked(false);
            Toast.makeText(this, R.string.keep_alive_start_failed, Toast.LENGTH_LONG).show();
        }
    }

    private boolean areNotificationsEnabled() {
        android.app.NotificationManager notificationManager =
                getSystemService(android.app.NotificationManager.class);
        return notificationManager != null && notificationManager.areNotificationsEnabled();
    }

    private void openNotificationSettings() {
        Intent intent;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        } else {
            intent = new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
        }
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException exception) {
            Log.e("AutoCall", "Unable to open notification settings", exception);
            Toast.makeText(this, R.string.keep_alive_notifications_required,
                    Toast.LENGTH_LONG).show();
        }
    }

    private boolean isIgnoringBatteryOptimizations() {
        PowerManager powerManager = getSystemService(PowerManager.class);
        return powerManager != null
                && powerManager.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void requestBatteryOptimizationExemption() {
        if (isIgnoringBatteryOptimizations()) {
            Toast.makeText(this, R.string.battery_optimization_already_enabled,
                    Toast.LENGTH_SHORT).show();
            updateBatteryOptimizationButton();
            return;
        }

        Intent intent = new Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + getPackageName()));
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException exception) {
            Log.e("AutoCall", "Unable to open battery optimization request", exception);
            Toast.makeText(this, R.string.battery_optimization_unavailable,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void updateBatteryOptimizationButton() {
        if (batteryOptimizationButton != null) {
            batteryOptimizationButton.setText(isIgnoringBatteryOptimizations()
                    ? R.string.battery_optimization_enabled
                    : R.string.battery_optimization_request);
        }
    }

    private void requestSimPermission() {
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                != PackageManager.PERMISSION_GRANTED) {
            AppLog.write(this, "请求读取 SIM 卡状态权限。");
            requestPermissions(
                    new String[]{Manifest.permission.READ_PHONE_STATE},
                    REQUEST_READ_SIM_PERMISSION);
            return;
        }
        requestPhoneNumbersPermissionOrLoad();
    }

    private void requestPhoneNumbersPermissionOrLoad() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && checkSelfPermission(Manifest.permission.READ_PHONE_NUMBERS)
                != PackageManager.PERMISSION_GRANTED) {
            AppLog.write(this, "请求读取电话号码权限以加载 SIM 通话账户。");
            requestPermissions(
                    new String[]{Manifest.permission.READ_PHONE_NUMBERS},
                    REQUEST_READ_PHONE_NUMBERS_PERMISSION);
            return;
        }
        loadSimAccounts(true);
    }

    private void loadSimAccounts(boolean requestAdditionalPermissions) {
        if (loadingSimAccounts) {
            return;
        }
        loadingSimAccounts = true;
        try {
            simAccounts = SimAccountHelper.getAvailableAccounts(this);
            AppLog.write(this, "SIM 通话账户加载完成，可用账户数：" + simAccounts.size() + "。");
            simSpinner.setOnItemSelectedListener(null);
            List<String> labels = new ArrayList<>();
            for (SimAccountHelper.SimAccount account : simAccounts) {
                labels.add(account.label);
            }
            if (labels.isEmpty()) {
                showSimPlaceholder(R.string.no_sim_cards);
                return;
            }

            ArrayAdapter<String> adapter = new ArrayAdapter<>(
                    this, android.R.layout.simple_spinner_item, labels);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            simSpinner.setAdapter(adapter);

            int selectedSlot = preferences.getInt(
                    AutoCallAccessibilityService.KEY_SIM_SLOT_INDEX, simAccounts.get(0).slotIndex);
            int selectedPosition = 0;
            for (int index = 0; index < simAccounts.size(); index++) {
                if (simAccounts.get(index).slotIndex == selectedSlot) {
                    selectedPosition = index;
                    break;
                }
            }
            SimAccountHelper.SimAccount selectedAccount = simAccounts.get(selectedPosition);
            simSpinner.setSelection(selectedPosition, false);
            preferences.edit().putInt(
                    AutoCallAccessibilityService.KEY_SIM_SLOT_INDEX,
                    selectedAccount.slotIndex).apply();
            simSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(
                        AdapterView<?> parent, android.view.View view, int position, long id) {
                    if (position >= 0 && position < simAccounts.size()) {
                        int slotIndex = simAccounts.get(position).slotIndex;
                        preferences.edit().putInt(
                                AutoCallAccessibilityService.KEY_SIM_SLOT_INDEX, slotIndex).apply();
                    }
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {
                }
            });
            simPermissionButton.setText(R.string.refresh_sim_cards);
            simPermissionButton.setVisibility(android.view.View.GONE);
        } catch (SecurityException exception) {
            AppLog.write(this, "加载 SIM 通话账户失败，权限异常："
                    + exception.getClass().getSimpleName() + "。");
            showSimPlaceholder(R.string.sim_permission_needed);
            if (requestAdditionalPermissions
                    && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && checkSelfPermission(Manifest.permission.READ_PHONE_NUMBERS)
                    != PackageManager.PERMISSION_GRANTED
                    && exception.getMessage() != null
                    && exception.getMessage().contains(
                    Manifest.permission.READ_PHONE_NUMBERS)) {
                requestPermissions(
                        new String[]{Manifest.permission.READ_PHONE_NUMBERS},
                        REQUEST_READ_PHONE_NUMBERS_PERMISSION);
                return;
            }
            if (requestAdditionalPermissions) {
                Toast.makeText(this, R.string.sim_permission_denied, Toast.LENGTH_LONG).show();
            }
        } finally {
            loadingSimAccounts = false;
        }
    }

    private void showSimPlaceholder(int messageResource) {
        simAccounts = new ArrayList<>();
        simSpinner.setOnItemSelectedListener(null);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item,
                new String[]{getString(messageResource)});
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        simSpinner.setAdapter(adapter);
        simPermissionButton.setText(
                messageResource == R.string.sim_permission_needed
                        ? R.string.load_sim_cards : R.string.refresh_sim_cards);
        simPermissionButton.setVisibility(android.view.View.VISIBLE);
    }

    private boolean isAccessibilityServiceEnabled() {
        String enabledServices = Settings.Secure.getString(
                getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(enabledServices)) {
            return false;
        }
        ComponentName expectedComponent =
                new ComponentName(this, AutoCallAccessibilityService.class);
        TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
        splitter.setString(enabledServices);
        for (String serviceId : splitter) {
            if (expectedComponent.flattenToString().equals(serviceId)
                    || expectedComponent.flattenToShortString().equals(serviceId)) {
                return true;
            }
        }
        return false;
    }

    private LinearLayout createCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.WHITE);
        background.setCornerRadius(dp(18));
        background.setStroke(dp(1), Color.rgb(229, 235, 243));
        card.setBackground(background);
        card.setElevation(dp(1));
        return card;
    }

    private GradientDrawable createRoundedBackground(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(radius);
        return background;
    }

    private void addCardTitle(LinearLayout card, String titleText, String descriptionText) {
        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextSize(17);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Color.rgb(28, 43, 64));
        card.addView(title, matchWrap());
        TextView description = createDescription(descriptionText);
        addWithTopMargin(card, description, 4);
    }

    private TextView createDescription(String text) {
        TextView description = new TextView(this);
        description.setText(text);
        description.setTextSize(13);
        description.setLineSpacing(dp(2), 1f);
        description.setTextColor(Color.rgb(103, 118, 140));
        return description;
    }

    private void addWithTopMargin(LinearLayout parent, android.view.View child, int marginDp) {
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(marginDp);
        parent.addView(child, params);
    }

    private void styleButton(Button button, int backgroundColor, int textColor) {
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTypeface(null, android.graphics.Typeface.BOLD);
        button.setTextColor(textColor);
        button.setBackgroundTintList(ColorStateList.valueOf(backgroundColor));
        button.setMinHeight(dp(44));
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }
}
