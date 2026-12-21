package com.ilmi.termon.vision;

import android.content.Context;
import com.ilmi.termon.Logger;
import com.ilmi.termon.NativeBridge;
import com.ilmi.termon.action.ActionExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

public class VisionAgent {

    private static VisionAgent instance;
    private static final long MIN_REQUEST_INTERVAL = 8000;
    private static final int MAX_CONSECUTIVE_FAILURES = 3;
    private static final int COOLDOWN_AFTER_FAILURES = 30000;

    private long lastRequestTime = 0;
    private int consecutiveFailures = 0;
    private long lastFailureTime = 0;
    private final AtomicBoolean isRunning = new AtomicBoolean(false);
    private String currentGoal = "";
    private int stepCount = 0;
    private int unchangedStreak = 0;
    private static final int MAX_UNCHANGED_STREAK = 3;

    public static VisionAgent getInstance() {
        if (instance == null) {
            instance = new VisionAgent();
        }
        return instance;
    }

    public void executeGoal(Context ctx, String goal) {
        if (!isRunning.compareAndSet(false, true)) {
            Logger.add("[Vision] Already running, ignoring");
            return;
        }

        new Thread(() -> {
            currentGoal = goal;
            stepCount = 0;
            unchangedStreak = 0;
            ScreenState.reset();

            Logger.add("[Vision] Starting goal: " + goal);

            try {
                while (isRunning.get() && !com.ilmi.termon.agent.AutonomousTaskRunner.isStopRequested()) {
                    if (!canMakeRequest()) {
                        Thread.sleep(2000);
                        continue;
                    }

                    boolean changed = captureAndAnalyze(ctx);
                    if (!isRunning.get()) {
                        break;
                    }
                    if (!changed && stepCount > 0) {
                        unchangedStreak++;
                        Logger.add("[Vision] Screen unchanged (" + unchangedStreak + "/" + MAX_UNCHANGED_STREAK + ")");
                        if (unchangedStreak >= MAX_UNCHANGED_STREAK) {
                            Logger.add("[Vision] Loop guard paused unchanged screen");
                            break;
                        }
                        Thread.sleep(3000);
                        continue;
                    }
                    unchangedStreak = 0;
                    stepCount++;
                    Logger.add("[Vision] Step " + stepCount);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                isRunning.set(false);
                Logger.add("[Vision] Goal execution finished");
            }
        }).start();
    }

    public void stop() {
        isRunning.set(false);
        Logger.add("[Vision] Stopped by user");
    }

    public boolean isRunning() {
        return isRunning.get();
    }

    public String getCurrentGoal() {
        return currentGoal;
    }

    public int getStepCount() {
        return stepCount;
    }

    public interface AnalysisCallback {
        void onResult(String result);
    }

    public static void analyzeScreen(AnalysisCallback callback) {
        new Thread(() -> {
            try {
                if (!ScreenCapture.takeScreenshot()) {
                    if (callback != null) {
                        callback.onResult("Failed to capture screenshot");
                    }
                    return;
                }
                byte[] screenshot = ScreenCapture.readScreenshotBytes();
                if (screenshot.length == 0) {
                    if (callback != null) {
                        callback.onResult("Screenshot empty");
                    }
                    return;
                }
                String hierarchy = ScreenCapture.getUIHierarchy();
                String focusedApp = ScreenCapture.getFocusedApp();
                String visibleText = ScreenCapture.getVisibleText();
                int[] screenSize = ScreenCapture.getScreenSize();

                String prompt = VisionPromptBuilder.buildAnalysisPrompt(
                        hierarchy, visibleText, focusedApp, screenSize
                );

                String response = NativeBridge.safeAnalyzeScreenImage(screenshot, prompt);

                if (callback != null) {
                    callback.onResult(response != null ? response : "No response from AI");
                }
            } catch (Exception e) {
                if (callback != null) {
                    callback.onResult("Analysis error: " + e.getMessage());
                }
            }
        }).start();
    }

    private boolean canMakeRequest() {
        long now = System.currentTimeMillis();
        long timeSinceLast = now - lastRequestTime;

        if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
            long cooldownElapsed = now - lastFailureTime;
            if (cooldownElapsed < COOLDOWN_AFTER_FAILURES) {
                Logger.add("[Vision] Rate limit cooldown, " + (COOLDOWN_AFTER_FAILURES - cooldownElapsed) + "ms left");
                return false;
            }
            consecutiveFailures = 0;
        }

        if (timeSinceLast < MIN_REQUEST_INTERVAL) {
            return false;
        }

        return true;
    }

    private boolean captureAndAnalyze(Context ctx) {
        if (!ScreenState.shouldCapture()) {
            return false;
        }

        String hierarchy = ScreenCapture.getUIHierarchy();
        String focusedApp = ScreenCapture.getFocusedApp();

        if (!ScreenState.hasScreenChanged(hierarchy, focusedApp)) {
            return false;
        }

        ScreenState.markCaptured();

        int[] screenSize = ScreenCapture.getScreenSize();
        String visibleText = ScreenCapture.getVisibleText();

        String prompt = VisionPromptBuilder.buildVisionPrompt(
            currentGoal, hierarchy, visibleText, focusedApp, screenSize
        );

        Logger.add("[Vision] Sending to AI...");

        try {
            String response = sendToAI(prompt);
            lastRequestTime = System.currentTimeMillis();

            if (response != null && !response.isEmpty()) {
                JSONObject action = parseAIResponse(response);
                if (action != null) {
                    String act = action.optString("action", "");
                    String reason = action.optString("reason", "");
                    if ("error".equals(act) || "unimplemented".equals(act)
                        || reason.toLowerCase(java.util.Locale.US).contains("not implemented")) {
                        Logger.add("[Vision] Stopping: " + (reason.isEmpty() ? "AI vision backend unavailable" : reason));
                        isRunning.set(false);
                        return false;
                    }
                    executeAction(action);
                    consecutiveFailures = 0;
                    return true;
                }
            }

            consecutiveFailures++;
            lastFailureTime = System.currentTimeMillis();
            Logger.add("[Vision] AI response invalid (fail " + consecutiveFailures + "/" + MAX_CONSECUTIVE_FAILURES + ")");
            return false;

        } catch (Exception e) {
            consecutiveFailures++;
            lastFailureTime = System.currentTimeMillis();
            Logger.add("[Vision] Request failed: " + e.getMessage());
            return false;
        }
    }

    private String sendToAI(String prompt) {
        return "{\"action\":\"error\",\"reason\":\"native analysis not implemented\"}";
    }

    private JSONObject parseAIResponse(String response) {
        try {
            String cleaned = response.trim();
            int start = cleaned.indexOf("{");
            int end = cleaned.lastIndexOf("}");
            if (start >= 0 && end > start) {
                return new JSONObject(cleaned.substring(start, end + 1));
            }
        } catch (Exception e) {
            Logger.add("[Vision] Parse error: " + e.getMessage());
        }
        return null;
    }

    private void executeAction(JSONObject action) {
        try {
            String act = action.optString("action", "wait");
            String reason = action.optString("reason", "");

            Logger.add("[Vision] Action: " + act + " - " + reason);

            switch (act) {
                case "tap":
                    int x = action.optInt("x", -1);
                    int y = action.optInt("y", -1);
                    if (x > 0 && y > 0) {
                        ActionExecutor.injectTap(x, y);
                        Logger.add("[Vision] Tapped: " + x + "," + y);
                    }
                    break;
                case "swipe":
                    int x1 = action.optInt("x1", -1);
                    int y1 = action.optInt("y1", -1);
                    int x2 = action.optInt("x2", -1);
                    int y2 = action.optInt("y2", -1);
                    int dur = action.optInt("duration", 300);
                    if (x1 > 0 && y1 > 0 && x2 > 0 && y2 > 0) {
                        ActionExecutor.injectSwipe(x1, y1, x2, y2, dur);
                        Logger.add("[Vision] Swiped: " + x1 + "," + y1 + " -> " + x2 + "," + y2);
                    }
                    break;
                case "type":
                    String text = action.optString("text", "");
                    if (!text.isEmpty()) {
                        ActionExecutor.injectText(text);
                        Logger.add("[Vision] Typed text (" + text.length() + " chars)");
                    }
                    break;
                case "back":
                    ActionExecutor.injectKey(4);
                    break;
                case "home":
                    ActionExecutor.injectKey(3);
                    break;
                case "done":
                    isRunning.set(false);
                    Logger.add("[Vision] Goal completed");
                    break;
                case "error":
                    isRunning.set(false);
                    Logger.add("[Vision] Stopping due to error: " + reason);
                    break;
                case "wait":
                    Thread.sleep(2000);
                    break;
            }
        } catch (Exception e) {
            Logger.add("[Vision] Execute error: " + e.getMessage());
        }
    }
}
