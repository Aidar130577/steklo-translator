package kz.translator.probe;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

public final class DictionaryActivity extends Activity {
    private static final String[] CODES = {"ru", "zh", "en", "kk"};
    private static final String[] LANGUAGES = {"Русский", "Китайский", "Английский", "Казахский"};
    private PersonalDictionary dictionary;
    private LinearLayout entries;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dictionary = new PersonalDictionary(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        TextView title = new TextView(this);
        title.setText("Личный словарь");
        title.setTextSize(24);
        content.addView(title);
        Spinner source = languagePicker(content, "Исходный язык");
        Spinner target = languagePicker(content, "Язык перевода");
        target.setSelection(1);
        EditText text = field(content, "Термин или фраза");
        EditText translation = field(content, "Предпочтительный перевод");
        TextView status = new TextView(this);
        content.addView(status);
        Button save = new Button(this);
        save.setText("Сохранить");
        save.setOnClickListener(v -> {
            boolean saved = dictionary.put(CODES[source.getSelectedItemPosition()],
                    CODES[target.getSelectedItemPosition()], text.getText().toString(),
                    translation.getText().toString());
            status.setText(saved ? "Сохранено. Запись с такой же фразой и парой языков заменяется."
                    : "Выберите разные языки и заполните оба поля.");
            if (saved) {
                text.setText("");
                translation.setText("");
                renderEntries();
            }
        });
        content.addView(save);
        entries = new LinearLayout(this);
        entries.setOrientation(LinearLayout.VERTICAL);
        content.addView(entries);
        renderEntries();
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        setContentView(scroll);
    }

    private Spinner languagePicker(LinearLayout content, String hint) {
        TextView label = new TextView(this);
        label.setText(hint);
        content.addView(label);
        Spinner picker = new Spinner(this);
        picker.setContentDescription(hint);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, LANGUAGES);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        picker.setAdapter(adapter);
        content.addView(picker);
        return picker;
    }

    private EditText field(LinearLayout content, String hint) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(PersonalDictionary.LIMIT)});
        content.addView(field);
        return field;
    }

    private void renderEntries() {
        entries.removeAllViews();
        for (PersonalDictionary.Entry entry : dictionary.list()) {
            Button row = new Button(this);
            row.setAllCaps(false);
            row.setText(getString(R.string.dictionary_entry, entry.source(), entry.target(), entry.text(), entry.translation()));
            row.setOnClickListener(view -> new AlertDialog.Builder(this)
                    .setTitle("Удалить запись?")
                    .setMessage(entry.text())
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton("Удалить", (dialog, which) -> {
                        dictionary.remove(entry);
                        renderEntries();
                    }).show());
            entries.addView(row);
        }
    }
}
