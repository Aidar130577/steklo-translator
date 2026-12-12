package kz.translator.probe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;

public final class HomeActivity extends Activity {
    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        menu.setPadding(padding, padding * 2, padding, padding);
        addMode(menu, "Голосовой перевод", () -> startActivity(new Intent(this, DialogueActivity.class)));
        addMode(menu, "Видеоперевод", () -> startActivity(new Intent(this, ProbeActivity.class)));
        addMode(menu, "Перевод экрана", () -> new AlertDialog.Builder(this)
                .setMessage("Включите службу «Перевод экрана» в специальных возможностях Android. Откройте Pinduoduo или другое приложение и нажмите «Перевести». По нажатию служба читает доступный текст. В Pinduoduo на Android 14+ она также распознаёт китайский текст изображения, если окно разрешает снимок.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Настройки", (dialog, which) -> startActivity(
                        new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))).show());
        ScrollView scroll = new ScrollView(this);
        scroll.addView(menu);
        setContentView(scroll);
    }

    private void addMode(LinearLayout menu, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(22);
        button.setMinHeight(Math.round(80 * getResources().getDisplayMetrics().density));
        button.setOnClickListener(view -> action.run());
        menu.addView(button, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }
}
