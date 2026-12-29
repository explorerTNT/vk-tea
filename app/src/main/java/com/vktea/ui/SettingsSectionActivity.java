package com.vktea.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;

import com.google.android.material.appbar.MaterialToolbar;
import com.vktea.R;

/** Вложенный экран настроек классической темы: строки одного раздела под шапкой с кнопкой назад. */
public class SettingsSectionActivity extends TeaActivity {
    public static final String EXTRA_SECTION = "section";
    /** Ключ действия из {@link SettingsItems}, которое вложенный экран просит выполнить главный экран. */
    public static final String EXTRA_ACTION = "action";

    @Override protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String section = getIntent().getStringExtra(EXTRA_SECTION);
        if (section == null || SettingsItems.section(section).isEmpty()) {
            finish();
            return;
        }
        setContentView(R.layout.activity_settings_section);
        MaterialToolbar toolbar = findViewById(R.id.settings_section_toolbar);
        setSupportActionBar(toolbar);
        ActionBar bar = getSupportActionBar();
        if (bar != null) {
            bar.setDisplayShowTitleEnabled(true);
            bar.setDisplayHomeAsUpEnabled(true);
            bar.setTitle(SettingsItems.sectionTitle(section));
        }
        toolbar.setNavigationOnClickListener(v -> finish());
        if (savedInstanceState == null) {
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.settings_section_container, SettingsFragment.section(section))
                    .commit();
        }
    }
}
