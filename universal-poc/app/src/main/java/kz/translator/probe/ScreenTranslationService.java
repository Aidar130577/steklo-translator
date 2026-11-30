package kz.translator.probe;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.PowerManager;
import android.util.LruCache;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public final class ScreenTranslationService extends AccessibilityService {
    private static final int MAX_ITEMS = 8;
    private static final int MAX_NODES = 220;
    private record Item(String source, String text, Rect bounds) {}
    private LocalTranslation translation;
    private WindowManager windows;
    private Button control;
    private FrameLayout layer;
    private int activeWindow = -1;
    private long generation;
    private final LruCache<String, String> cache = new LruCache<>(48);

    @Override
    protected void onServiceConnected() {
        translation = new LocalTranslation(this);
        windows = getSystemService(WindowManager.class);
        updateControl();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (translation == null) return;
        CharSequence pkg = event.getPackageName();
        if (pkg != null && getPackageName().contentEquals(pkg)) return;
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || (event.getWindowId() == activeWindow
                && (type == AccessibilityEvent.TYPE_VIEW_SCROLLED
                || type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED))) clear();
        updateControl();
    }

    private boolean unlocked() {
        return !getSystemService(KeyguardManager.class).isKeyguardLocked()
                && getSystemService(PowerManager.class).isInteractive();
    }

    private AccessibilityNodeInfo foregroundRoot() {
        if (!unlocked()) return null;
        boolean systemFocused = false;
        for (AccessibilityWindowInfo window : getWindows()) {
            try {
                if ((window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD
                        || window.getType() == AccessibilityWindowInfo.TYPE_SYSTEM)
                        && (window.isActive() || window.isFocused())) systemFocused = true;
            } finally {
                window.recycle();
            }
        }
        if (systemFocused) return null;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        CharSequence packageName = root.getPackageName();
        if (packageName != null && !getPackageName().contentEquals(packageName)) {
            try {
                ApplicationInfo application = getPackageManager().getApplicationInfo(packageName.toString(), 0);
                if ((application.flags & ApplicationInfo.FLAG_SYSTEM) == 0 || packageName.toString().startsWith("com.xunmeng.")) return root;
            } catch (PackageManager.NameNotFoundException ignored) {
                // Android may hide package metadata even for the visible foreground application.
                if (isActiveApplicationWindow(root.getWindowId())) return root;
            }
        }
        root.recycle();
        return null;
    }

    private boolean isActiveApplicationWindow(int id) {
        boolean found = false;
        for (AccessibilityWindowInfo window : getWindows()) {
            try {
                if (window.getId() == id && window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION
                        && window.isActive()) found = true;
            } finally {
                window.recycle();
            }
        }
        return found;
    }

    private void updateControl() {
        AccessibilityNodeInfo root = foregroundRoot();
        if (root == null) {
            clear();
            if (control != null) {
                windows.removeViewImmediate(control);
                control = null;
            }
            return;
        }
        root.recycle();
        if (control != null) return;
        Button button = new Button(this);
        button.setText("Перевести");
        button.setOnClickListener(v -> translatePage());
        WindowManager.LayoutParams params = params(-2, dp(48), false);
        params.gravity = Gravity.TOP | Gravity.END;
        params.y = dp(28);
        windows.addView(button, params);
        control = button;
    }

    private void translatePage() {
        if (layer != null) {
            clear();
            return;
        }
        if (!translation.installed()) {
            Toast.makeText(this, "Скачайте модель в режиме голосового перевода.", Toast.LENGTH_SHORT).show();
            return;
        }
        AccessibilityNodeInfo root = foregroundRoot();
        if (root == null) return;
        List<Item> items = new ArrayList<>();
        try {
            activeWindow = root.getWindowId();
            collect(root, items, new int[]{MAX_NODES}, 0);
        } finally {
            root.recycle();
        }
        if (items.isEmpty()) {
            Toast.makeText(this, "Приложение не предоставило китайский или английский текст.", Toast.LENGTH_SHORT).show();
            return;
        }
        layer = new FrameLayout(this);
        layer.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        windows.addView(layer, params(-1, -1, true));
        translateNext(items, 0, ++generation);
    }

    private void collect(AccessibilityNodeInfo node, List<Item> items, int[] remaining, int depth) {
        if (--remaining[0] < 0 || depth > 24 || !node.isVisibleToUser() || node.isPassword()
                || node.isEditable() || items.size() == MAX_ITEMS
                || (android.os.Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive())) return;
        if (node.getText() != null) {
            String text = node.getText().toString().trim();
            String source = sourceOf(text);
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            if (source != null && !bounds.isEmpty()) items.add(new Item(source, text, bounds));
        }
        for (int i = 0; i < node.getChildCount() && remaining[0] > 0 && items.size() < MAX_ITEMS; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                collect(child, items, remaining, depth + 1);
            } finally {
                child.recycle();
            }
        }
    }

    private static String sourceOf(String text) {
        if (text.length() < 2 || text.length() > 180) return null;
        boolean latin = false;
        for (int offset = 0; offset < text.length(); ) {
            int code = text.codePointAt(offset);
            offset += Character.charCount(code);
            Character.UnicodeScript script = Character.UnicodeScript.of(code);
            if (script == Character.UnicodeScript.HAN) return "zh";
            if (script == Character.UnicodeScript.CYRILLIC) return null;
            if (script == Character.UnicodeScript.LATIN) latin = true;
        }
        return latin ? "en" : null;
    }

    private void translateNext(List<Item> items, int index, long ticket) {
        if (ticket != generation || layer == null || index == items.size()) return;
        if (!unlocked()) {
            clear();
            return;
        }
        Item item = items.get(index);
        String key = item.source() + item.text();
        String stored = cache.get(key);
        if (stored != null) {
            show(item, stored);
            translateNext(items, index + 1, ticket);
            return;
        }
        translation.translate(item.source(), "ru", item.text(), result -> {
            if (ticket != generation || layer == null || !unlocked()) return;
            if (result != null && numbers(item.text()).equals(numbers(result))) {
                cache.put(key, result);
                show(item, result);
            }
            translateNext(items, index + 1, ticket);
        });
    }

    private static List<String> numbers(String text) {
        List<String> numbers = new ArrayList<>();
        var matcher = java.util.regex.Pattern.compile("[0-9]+(?:[.,][0-9]+)*").matcher(text);
        while (matcher.find()) numbers.add(matcher.group().replace(',', '.'));
        return numbers;
    }

    private void show(Item item, String result) {
        int[] position = new int[2];
        layer.getLocationOnScreen(position);
        TextView label = new TextView(this);
        label.setText(result);
        label.setTextSize(13);
        label.setTextColor(Color.WHITE);
        label.setBackgroundColor(0xdd17202a);
        label.setPadding(dp(4), dp(2), dp(4), dp(2));
        label.setMaxLines(2);
        int x = Math.max(0, item.bounds().left - position[0]);
        int y = Math.max(0, item.bounds().bottom - position[1]);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(
                Math.max(dp(100), Math.min(dp(240), item.bounds().width())), -2, Gravity.TOP | Gravity.LEFT);
        p.leftMargin = x;
        p.topMargin = y;
        layer.addView(label, p);
    }

    private WindowManager.LayoutParams params(int width, int height, boolean passthrough) {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        if (passthrough) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        return new WindowManager.LayoutParams(width, height, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                flags, PixelFormat.TRANSLUCENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void clear() {
        if (layer == null) return;
        generation++;
        activeWindow = -1;
        translation.releaseMemory();
        windows.removeViewImmediate(layer);
        layer = null;
        cache.evictAll();
    }

    @Override
    public void onInterrupt() {
        clear();
    }

    @Override
    public void onDestroy() {
        clear();
        if (control != null) windows.removeViewImmediate(control);
        if (translation != null) translation.close();
        super.onDestroy();
    }
}
