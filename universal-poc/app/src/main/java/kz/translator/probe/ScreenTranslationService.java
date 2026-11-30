package kz.translator.probe;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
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

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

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
    private TextRecognizer ocr;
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
                || (layer != null && type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)))) clear();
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
        if (activeWindow != -1) {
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
        Scan scan = new Scan();
        Rect windowBounds = new Rect();
        CharSequence packageName = root.getPackageName();
        boolean pinduoduo = packageName != null && "com.xunmeng.pinduoduo".contentEquals(packageName);
        try {
            activeWindow = root.getWindowId();
            root.getBoundsInScreen(windowBounds);
            collect(root, items, scan, 0);
        } finally {
            root.recycle();
        }
        long ticket = ++generation;
        if (!items.isEmpty()) {
            render(items, ticket);
        } else if (Build.VERSION.SDK_INT >= 34 && pinduoduo && !scan.sensitive && scan.remaining > 0) {
            scanImage(activeWindow, windowBounds, ticket);
        } else {
            unavailable(ticket);
        }
    }

    @android.annotation.TargetApi(34)
    private void scanImage(int window, Rect bounds, long ticket) {
        takeScreenshotOfWindow(window, getMainExecutor(), new TakeScreenshotCallback() {
            @Override public void onSuccess(ScreenshotResult screenshot) {
                Bitmap copy = null;
                try (android.hardware.HardwareBuffer buffer = screenshot.getHardwareBuffer()) {
                    if (ticket != generation || !unlocked()) return;
                    Bitmap hardware = Bitmap.wrapHardwareBuffer(buffer, screenshot.getColorSpace());
                    if (hardware != null) {
                        try {
                            copy = hardware.copy(Bitmap.Config.ARGB_8888, false);
                        } finally {
                            hardware.recycle();
                        }
                    }
                }
                if (copy == null) {
                    unavailable(ticket);
                    return;
                }
                Bitmap image = copy;
                if (ocr == null) {
                    ocr = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
                }
                ocr.process(InputImage.fromBitmap(image, 0)).addOnCompleteListener(task -> {
                    try {
                        if (ticket != generation || !unlocked()) return;
                        if (!task.isSuccessful()) {
                            unavailable(ticket);
                            return;
                        }
                        List<Item> text = new ArrayList<>();
                        for (var block : task.getResult().getTextBlocks()) {
                            for (var line : block.getLines()) {
                                if (text.size() >= MAX_ITEMS) break;
                                Rect area = line.getBoundingBox();
                                String source = sourceOf(line.getText());
                                if (area == null || source == null) continue;
                                Rect positioned = new Rect(area);
                                positioned.offset(bounds.left, bounds.top);
                                text.add(new Item(source, line.getText(), positioned));
                            }
                        }
                        if (text.isEmpty()) unavailable(ticket);
                        else render(text, ticket);
                    } finally {
                        image.recycle();
                    }
                });
            }
            @Override public void onFailure(int errorCode) {
                unavailable(ticket);
            }
        });
    }

    private void unavailable(long ticket) {
        if (ticket != generation) return;
        clear();
        Toast.makeText(this, "Текст страницы недоступен для перевода.", Toast.LENGTH_SHORT).show();
    }

    private void render(List<Item> items, long ticket) {
        if (ticket != generation || !unlocked()) return;
        layer = new FrameLayout(this);
        layer.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        windows.addView(layer, params(-1, -1, true));
        translateNext(items, 0, ticket);
    }

    private static final class Scan {
        int remaining = MAX_NODES;
        boolean sensitive;
    }

    private void collect(AccessibilityNodeInfo node, List<Item> items, Scan scan, int depth) {
        if (--scan.remaining < 0 || !node.isVisibleToUser()) return;
        if (depth > 24) {
            scan.sensitive = true;
            return;
        }
        if (node.isPassword() || node.isEditable()
                || (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive())) {
            scan.sensitive = true;
            return;
        }
        if (items.size() < MAX_ITEMS && node.getText() != null) {
            String text = node.getText().toString().trim();
            String source = sourceOf(text);
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            if (source != null && !bounds.isEmpty()) items.add(new Item(source, text, bounds));
        }
        for (int i = 0; i < node.getChildCount() && scan.remaining > 0; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                collect(child, items, scan, depth + 1);
            } finally {
                child.recycle();
            }
        }
    }

    private static String sourceOf(String text) {
        if (text.length() < 2 || text.length() > 180) return null;
        boolean latin = false;
        boolean cyrillic = false;
        boolean kazakh = false;
        for (int offset = 0; offset < text.length(); ) {
            int code = text.codePointAt(offset);
            offset += Character.charCount(code);
            Character.UnicodeScript script = Character.UnicodeScript.of(code);
            if (script == Character.UnicodeScript.HAN) return "zh";
            if (script == Character.UnicodeScript.CYRILLIC) {
                cyrillic = true;
                if ("әғқңөұүһі".indexOf(Character.toLowerCase(code)) >= 0) kazakh = true;
            }
            if (script == Character.UnicodeScript.LATIN) latin = true;
        }
        if (kazakh) return "kk";
        return latin && !cyrillic ? "en" : null;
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
        if (activeWindow == -1) return;
        generation++;
        activeWindow = -1;
        translation.releaseMemory();
        if (layer != null) {
            windows.removeViewImmediate(layer);
            layer = null;
        }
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
        if (ocr != null) ocr.close();
        super.onDestroy();
    }
}
