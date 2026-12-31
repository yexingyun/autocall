package com.autocall.app;

import android.accessibilityservice.AccessibilityService;
import android.annotation.SuppressLint;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class FloatingLogOverlay {
    private static final int MAX_LOG_CHARS = 7000;

    private final AccessibilityService service;
    private final StringBuilder history = new StringBuilder();

    private WindowManager windowManager;
    private WindowManager.LayoutParams windowParams;
    private LinearLayout root;
    private TextView logText;
    private ScrollView scrollView;
    private TextView title;
    private TextView clearButton;
    private TextView expandButton;
    private TextView closeButton;
    private TextView edgeHandle;
    private boolean collapsed = true;
    private boolean edgeHidden;
    private boolean edgeAtLeft;
    private boolean draggingWindow;
    private boolean draggingFromEdge;
    private float dragStartRawX;
    private float dragStartRawY;
    private float edgeTouchOffsetX;
    private float edgeTouchOffsetY;
    private int dragStartWindowX;
    private int dragStartWindowY;
    private int foldedHeight;

    FloatingLogOverlay(AccessibilityService service) {
        this.service = service;
        windowManager = (WindowManager) service.getSystemService(AccessibilityService.WINDOW_SERVICE);
    }

    @SuppressLint("ClickableViewAccessibility")
    void show() {
        if (root != null) {
            return;
        }

        root = new LinearLayout(service);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(10), dp(6), dp(10), dp(8));
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xE9222933);
        background.setCornerRadius(dp(12));
        root.setBackground(background);

        LinearLayout header = new LinearLayout(service);
        header.setGravity(Gravity.CENTER_VERTICAL);
        title = new TextView(service);
        title.setText(R.string.floating_log_title);
        title.setTextColor(Color.WHITE);
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(4), dp(8), dp(8), dp(8));
        title.setOnClickListener(view -> setCollapsed(!collapsed));
        title.setOnTouchListener(this::moveWindow);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(36), 1f));

        clearButton = createHeaderButton(R.string.floating_log_clear);
        clearButton.setOnClickListener(view -> clear());
        header.addView(clearButton);

        expandButton = createHeaderButton(R.string.floating_log_collapse);
        expandButton.setOnClickListener(view -> setCollapsed(!collapsed));
        header.addView(expandButton);

        closeButton = createHeaderButton(R.string.floating_log_close);
        closeButton.setOnClickListener(
                view -> AutoCallAccessibilityService.setFloatingLogVisible(false));
        header.addView(closeButton);
        root.addView(header, new LinearLayout.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT));

        scrollView = new ScrollView(service);
        scrollView.setFillViewport(true);
        logText = new TextView(service);
        logText.setTextColor(0xFFF1F4F7);
        logText.setTextSize(11);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setTextIsSelectable(false);
        scrollView.addView(logText);
        root.addView(scrollView, new LinearLayout.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, dp(180)));
        logText.setText(history.toString());

        edgeHandle = new TextView(service);
        edgeHandle.setText(R.string.floating_log_short_title);
        edgeHandle.setTextColor(Color.WHITE);
        edgeHandle.setTextSize(12);
        edgeHandle.setTypeface(Typeface.DEFAULT_BOLD);
        edgeHandle.setGravity(Gravity.CENTER);
        edgeHandle.setContentDescription(service.getString(R.string.floating_log_short_title));
        edgeHandle.setVisibility(View.GONE);
        edgeHandle.setOnClickListener(view -> revealFromEdge(0f, 0f, false));
        edgeHandle.setOnTouchListener(this::handleEdgeTouch);
        root.addView(edgeHandle, new LinearLayout.LayoutParams(dp(28), dp(72)));

        windowParams = new WindowManager.LayoutParams(
                dp(300),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        windowParams.gravity = Gravity.TOP | Gravity.END;
        windowParams.x = dp(12);
        windowParams.y = dp(90);

        windowManager.addView(root, windowParams);
        setCollapsed(collapsed);
        scrollToLatest();
    }

    void hide() {
        if (root == null) {
            return;
        }
        try {
            windowManager.removeView(root);
        } catch (IllegalArgumentException exception) {
            Log.w("AutoCall", "Log overlay was already detached", exception);
        }
        root = null;
        logText = null;
        scrollView = null;
        title = null;
        clearButton = null;
        expandButton = null;
        closeButton = null;
        edgeHandle = null;
        windowParams = null;
        edgeHidden = false;
        draggingWindow = false;
        draggingFromEdge = false;
        foldedHeight = 0;
    }

    void append(String line) {
        history.append(line).append('\n');
        if (history.length() > MAX_LOG_CHARS) {
            int removeLength = history.length() - MAX_LOG_CHARS;
            int nextLine = history.indexOf("\n", removeLength);
            history.delete(0, nextLine < 0 ? removeLength : nextLine + 1);
        }
        if (logText != null) {
            logText.setText(history.toString());
            scrollToLatest();
        }
    }

    private void clear() {
        history.setLength(0);
        if (logText != null) {
            logText.setText("");
        }
    }

    private TextView createHeaderButton(int labelResource) {
        TextView button = new TextView(service);
        button.setText(labelResource);
        button.setTextColor(Color.WHITE);
        button.setTextSize(12);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(8), dp(8), dp(8), dp(8));
        button.setClickable(true);
        button.setFocusable(false);
        return button;
    }

    private void setCollapsed(boolean value) {
        collapsed = value;
        if (scrollView != null) {
            scrollView.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        }
        if (expandButton != null) {
            expandButton.setText(collapsed
                    ? R.string.floating_log_expand
                    : R.string.floating_log_collapse);
        }
        if (root != null && windowManager != null && windowParams != null) {
            int previousWidth = windowParams.width;
            int targetWidth = dp(collapsed ? 148 : 300);
            if (!edgeHidden && previousWidth > 0) {
                int screenWidth = screenWidth();
                int left = screenWidth - windowParams.x - previousWidth;
                boolean preserveLeft = left + previousWidth / 2 < screenWidth / 2;
                if (preserveLeft) {
                    windowParams.x = Math.max(0, screenWidth - left - targetWidth);
                }
            }
            if (edgeHidden) {
                return;
            }
            windowParams.width = targetWidth;
            windowParams.height = WindowManager.LayoutParams.WRAP_CONTENT;
            foldedHeight = 0;
            if (title != null) {
                title.setText(collapsed
                        ? R.string.floating_log_short_title
                        : R.string.floating_log_title);
            }
            if (clearButton != null) {
                clearButton.setVisibility(collapsed ? View.GONE : View.VISIBLE);
            }
            windowManager.updateViewLayout(root, windowParams);
        }
    }

    private boolean moveWindow(View view, MotionEvent event) {
        if (windowParams == null || root == null) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragStartRawX = event.getRawX();
                dragStartRawY = event.getRawY();
                dragStartWindowX = windowParams.x;
                dragStartWindowY = windowParams.y;
                draggingWindow = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                float deltaX = event.getRawX() - dragStartRawX;
                float deltaY = event.getRawY() - dragStartRawY;
                if (!draggingWindow && !hasPassedTouchSlop(deltaX, deltaY)) {
                    return true;
                }
                draggingWindow = true;
                updateDraggedPosition(deltaX, deltaY, dragStartWindowX, dragStartWindowY);
                return true;
            case MotionEvent.ACTION_UP:
                if (draggingWindow) {
                    int left = screenWidth() - windowParams.x - root.getWidth();
                    int rightGap = screenWidth() - left - root.getWidth();
                    int edgeThreshold = dp(48);
                    if (left <= edgeThreshold && event.getRawX() < dragStartRawX) {
                        foldToEdge(true);
                    } else if (rightGap <= edgeThreshold
                            && event.getRawX() > dragStartRawX) {
                        foldToEdge(false);
                    }
                } else {
                    view.performClick();
                }
                draggingWindow = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                draggingWindow = false;
                return true;
            default:
                return false;
        }
    }

    private boolean handleEdgeTouch(View view, MotionEvent event) {
        if (windowParams == null || root == null || edgeHandle == null) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragStartRawX = event.getRawX();
                dragStartRawY = event.getRawY();
                edgeTouchOffsetX = event.getRawX()
                        - (screenWidth() - windowParams.x - root.getWidth());
                edgeTouchOffsetY = event.getRawY() - windowParams.y;
                draggingFromEdge = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                float deltaX = event.getRawX() - dragStartRawX;
                float deltaY = event.getRawY() - dragStartRawY;
                if (edgeHidden && !draggingFromEdge && hasPassedTouchSlop(deltaX, deltaY)) {
                    draggingFromEdge = true;
                    revealFromEdge(event.getRawX(), event.getRawY(), true);
                    dragStartRawX = event.getRawX();
                    dragStartRawY = event.getRawY();
                    dragStartWindowX = windowParams.x;
                    dragStartWindowY = windowParams.y;
                    return true;
                }
                if (draggingFromEdge) {
                    updateDraggedPosition(deltaX, deltaY, dragStartWindowX, dragStartWindowY);
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (edgeHidden) {
                    if (!draggingFromEdge) {
                        view.performClick();
                    }
                } else if (draggingFromEdge) {
                    edgeHandle.setVisibility(View.GONE);
                    windowManager.updateViewLayout(root, windowParams);
                }
                draggingFromEdge = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (draggingFromEdge && edgeHandle != null) {
                    edgeHandle.setVisibility(View.GONE);
                    windowManager.updateViewLayout(root, windowParams);
                }
                draggingFromEdge = false;
                return true;
            default:
                return false;
        }
    }

    private void foldToEdge(boolean left) {
        if (root == null || windowParams == null || windowManager == null) {
            return;
        }
        int screenWidth = screenWidth();
        int screenHeight = screenHeight();
        int currentHeight = root.getHeight();
        foldedHeight = currentHeight > 0 ? currentHeight : dp(collapsed ? 54 : 240);
        int centerY = windowParams.y + foldedHeight / 2;
        int handleWidth = dp(28);
        int handleHeight = dp(72);

        edgeHidden = true;
        edgeAtLeft = left;
        root.setPadding(0, 0, 0, 0);
        title.setVisibility(View.GONE);
        clearButton.setVisibility(View.GONE);
        expandButton.setVisibility(View.GONE);
        closeButton.setVisibility(View.GONE);
        scrollView.setVisibility(View.GONE);
        edgeHandle.setAlpha(1f);
        edgeHandle.setVisibility(View.VISIBLE);

        windowParams.width = handleWidth;
        windowParams.height = handleHeight;
        windowParams.x = left ? screenWidth - handleWidth : 0;
        windowParams.y = clamp(centerY - handleHeight / 2, 0, screenHeight - handleHeight);
        windowManager.updateViewLayout(root, windowParams);
    }

    private void revealFromEdge(float rawX, float rawY, boolean draggedOut) {
        if (root == null || windowParams == null || windowManager == null) {
            return;
        }
        int screenWidth = screenWidth();
        int screenHeight = screenHeight();
        int width = dp(collapsed ? 148 : 300);
        int height = foldedHeight > 0 ? foldedHeight : dp(collapsed ? 54 : 240);
        int handleCenterY = windowParams.y + windowParams.height / 2;
        int left = edgeAtLeft ? 0 : screenWidth - width;
        int top = handleCenterY - height / 2;
        if (draggedOut) {
            left = clamp(Math.round(rawX - edgeTouchOffsetX), 0, screenWidth - width);
            top = Math.round(rawY - edgeTouchOffsetY);
        }

        edgeHidden = false;
        root.setPadding(dp(10), dp(6), dp(10), dp(8));
        title.setVisibility(View.VISIBLE);
        clearButton.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        expandButton.setVisibility(View.VISIBLE);
        closeButton.setVisibility(View.VISIBLE);
        scrollView.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        title.setText(collapsed
                ? R.string.floating_log_short_title
                : R.string.floating_log_title);
        expandButton.setText(collapsed
                ? R.string.floating_log_expand
                : R.string.floating_log_collapse);
        edgeHandle.setVisibility(View.VISIBLE);
        edgeHandle.setAlpha(0f);

        windowParams.width = width;
        windowParams.height = draggedOut ? height : WindowManager.LayoutParams.WRAP_CONTENT;
        windowParams.x = screenWidth - left - width;
        windowParams.y = clamp(top, 0, screenHeight - height);
        foldedHeight = 0;
        windowManager.updateViewLayout(root, windowParams);
        if (!draggedOut) {
            edgeHandle.setVisibility(View.GONE);
        }
    }

    private void updateDraggedPosition(
            float deltaX, float deltaY, int startWindowX, int startWindowY) {
        int screenWidth = screenWidth();
        int screenHeight = screenHeight();
        int width = windowParams.width > 0 ? windowParams.width : root.getWidth();
        int height = windowParams.height > 0
                ? windowParams.height
                : Math.max(root.getHeight(), foldedHeight);
        int left = screenWidth - startWindowX - width + Math.round(deltaX);
        left = clamp(left, 0, screenWidth - width);
        windowParams.x = screenWidth - left - width;
        windowParams.y = clamp(startWindowY + Math.round(deltaY), 0, screenHeight - height);
        windowManager.updateViewLayout(root, windowParams);
    }

    private boolean hasPassedTouchSlop(float deltaX, float deltaY) {
        int touchSlop = ViewConfiguration.get(service).getScaledTouchSlop();
        return deltaX * deltaX + deltaY * deltaY >= touchSlop * touchSlop;
    }

    private int screenWidth() {
        return service.getResources().getDisplayMetrics().widthPixels;
    }

    private int screenHeight() {
        return service.getResources().getDisplayMetrics().heightPixels;
    }

    private int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(value, Math.max(minimum, maximum)));
    }

    private void scrollToLatest() {
        ScrollView currentScrollView = scrollView;
        if (currentScrollView != null) {
            currentScrollView.post(() -> currentScrollView.fullScroll(View.FOCUS_DOWN));
        }
    }

    private int dp(int value) {
        return (int) (value * service.getResources().getDisplayMetrics().density);
    }
}
