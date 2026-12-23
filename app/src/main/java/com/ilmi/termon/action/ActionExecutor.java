package com.ilmi.termon.action;

import com.ilmi.termon.Logger;
import com.ilmi.termon.NativeBridge;
import com.ilmi.termon.core.RootHandler;
import com.ilmi.termon.core.ShizukuBridge;
import com.ilmi.termon.model.Action;
import com.ilmi.termon.agent.SafetyGuard;
import com.ilmi.termon.agent.RateLimiter;

public class ActionExecutor {

    private static ActionExecutor instance;

    public static synchronized ActionExecutor getInstance() {
        if (instance == null) {
            instance = new ActionExecutor();
        }
        return instance;
    }

    private static boolean runPrivilegedInput(String cmd) {
        if (RootHandler.isRooted()) {
            RootHandler.executeCommand(cmd);
            return true;
        }
        if (ShizukuBridge.isReady()) {
            ShizukuBridge.exec(cmd);
            return true;
        }
        return false;
    }

    private static String sanitizeAndQuoteText(String text) {
        if (text == null) return null;
        StringBuilder clean = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 32 && c != 127) {
                clean.append(c);
            }
        }
        if (clean.length() == 0) return null;
        return "'" + clean.toString().replace("'", "'\\''") + "'";
    }

    public static void injectTap(int x, int y) {
        if (x < 0 || y < 0) return;
        String cmd = "input tap " + x + " " + y;
        if (!runPrivilegedInput(cmd)) {
            NativeBridge.tapScreen(x, y);
        }
    }

    public static void injectSwipe(int x1, int y1, int x2, int y2, int duration) {
        if (x1 < 0 || y1 < 0 || x2 < 0 || y2 < 0) return;
        int safeDur = duration > 0 ? Math.min(duration, 10000) : 300;
        String cmd = "input swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + safeDur;
        if (!runPrivilegedInput(cmd)) {
            NativeBridge.swipeScreen(x1, y1, x2, y2, safeDur);
        }
    }

    public static void injectKey(int keycode) {
        if (keycode < 0) return;
        String cmd = "input keyevent " + keycode;
        if (!runPrivilegedInput(cmd)) {
            NativeBridge.pressKey(keycode);
        }
    }

    public static void injectText(String text) {
        String quoted = sanitizeAndQuoteText(text);
        if (quoted == null) return;
        String cmd = "input text " + quoted;
        if (!runPrivilegedInput(cmd)) {
            NativeBridge.typeText(text);
        }
    }

    public String execute(Action action) {
        if (action == null || action.type == null) {
            return "Invalid action";
        }
        if (!SafetyGuard.getInstance().validateAction(action)) {
            return "Action blocked by safety guard";
        }

        if (!RateLimiter.getInstance().canProceed(RateLimiter.TASK_EXECUTION)) {
            return "Action rate limited";
        }

        String result;
        try {
            switch (action.type) {
                case TAP:
                    result = executeTap(action);
                    break;
                case SWIPE:
                    result = executeSwipe(action);
                    break;
                case KEY:
                    result = executeKey(action);
                    break;
                case TEXT:
                    result = executeText(action);
                    break;
                case SHELL:
                    result = executeShell(action);
                    break;
                case FILE_READ:
                    result = executeFileRead(action);
                    break;
                case FILE_WRITE:
                    result = executeFileWrite(action);
                    break;
                case APP_OPEN:
                    result = executeAppOpen(action);
                    break;
                case URL_OPEN:
                    result = executeUrlOpen(action);
                    break;
                case WAIT:
                    result = executeWait(action);
                    break;
                case BACK:
                    result = executeBack(action);
                    break;
                case HOME:
                    result = executeHome(action);
                    break;
                default:
                    result = "Unknown action type: " + action.type;
            }

            action.markExecuted(result);
            SafetyGuard.getInstance().recordAction(action);
            String lowRes = result != null ? result.toLowerCase(java.util.Locale.ROOT) : "";
            boolean isFail = lowRes.startsWith("app not found") || lowRes.startsWith("open app error")
                || lowRes.startsWith("failed") || lowRes.startsWith("error")
                || lowRes.startsWith("invalid") || lowRes.startsWith("no url")
                || lowRes.startsWith("unknown action");
            if (isFail) {
                RateLimiter.getInstance().recordFailure(RateLimiter.TASK_EXECUTION);
            } else {
                RateLimiter.getInstance().recordSuccess(RateLimiter.TASK_EXECUTION);
            }
            return result;

        } catch (Exception e) {
            RateLimiter.getInstance().recordFailure(RateLimiter.TASK_EXECUTION);
            return "Action failed: " + e.getMessage();
        }
    }

    private String executeTap(Action action) {
        int x = action.getX();
        int y = action.getY();
        if (x < 0 || y < 0) return "Invalid tap coordinates";
        injectTap(x, y);
        return "Tapped at " + x + "," + y;
    }

    private String executeSwipe(Action action) {
        int x1 = action.getX1();
        int y1 = action.getY1();
        int x2 = action.getX2();
        int y2 = action.getY2();
        int duration = action.getDuration();
        if (x1 < 0 || y1 < 0 || x2 < 0 || y2 < 0) return "Invalid swipe coordinates";
        injectSwipe(x1, y1, x2, y2, duration);
        return "Swiped from " + x1 + "," + y1 + " to " + x2 + "," + y2;
    }

    private String executeKey(Action action) {
        int keycode = action.getKeycode();
        if (keycode < 0) return "Invalid keycode";
        injectKey(keycode);
        return "Key pressed: " + keycode;
    }

    private String executeText(Action action) {
        String text = action.getText();
        if (text == null || text.isEmpty()) return "No text to type";
        injectText(text);
        return "Typed: " + text;
    }

    private String executeShell(Action action) {
        String content = action.getContent();
        if (content.isEmpty()) return "No command to execute";
        String result = RootHandler.executeCommand(content);
        return result != null ? result : "Command executed";
    }

    private String executeFileRead(Action action) {
        String path = action.getPath();
        if (path.isEmpty()) return "No path specified";
        return FileAgent.getInstance().readFile(path);
    }

    private String executeFileWrite(Action action) {
        String path = action.getPath();
        String content = action.getContent();
        if (path.isEmpty()) return "No path specified";
        return FileAgent.getInstance().writeFile(path, content, false);
    }

    private String executeAppOpen(Action action) {
        String pkg = action.getPackage();
        if (pkg.isEmpty()) return "No package specified";
        android.content.Context ctx = com.ilmi.termon.App.getAppContext();
        if (ctx == null) return "Context unavailable";
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            android.content.Intent intent = pm.getLaunchIntentForPackage(pkg);
            if (intent != null) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
                return "Opened: " + pkg;
            }
            return "App not found: " + pkg;
        } catch (Exception e) {
            return "Open app error: " + e.getMessage();
        }
    }

    private String executeUrlOpen(Action action) {
        String url = action.getUrl();
        if (url.isEmpty()) return "No URL specified";
        return BrowserAgent.getInstance().openUrl(url) ? "Opened: " + url : "Failed to open: " + url;
    }

    private String executeWait(Action action) {
        int duration = Math.max(0, Math.min(30000, action.getDuration()));
        try {
            Thread.sleep(duration);
            return "Waited " + duration + "ms";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Wait interrupted";
        }
    }

    private String executeBack(Action action) {
        injectKey(4);
        return "Back pressed";
    }

    private String executeHome(Action action) {
        injectKey(3);
        return "Home pressed";
    }
}
