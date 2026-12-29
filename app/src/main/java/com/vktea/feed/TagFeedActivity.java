package com.vktea.feed;

import com.vktea.R;

/** Записи по хэштегу: открывается из текста записи вместо веб-страницы поиска VK. */
public class TagFeedActivity extends com.vktea.ui.TeaActivity {
    public static final String EXTRA_TAG = "tag";

    @Override protected void onCreate(android.os.Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String tag = getIntent().getStringExtra(EXTRA_TAG);
        if (tag == null || tag.trim().isEmpty()) {
            finish();
            return;
        }
        String query = tag.trim();
        setContentView(R.layout.activity_tag_feed);
        com.google.android.material.appbar.MaterialToolbar toolbar = findViewById(R.id.tag_feed_toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("#" + query);
        }
        toolbar.setNavigationOnClickListener(v -> finish());
        if (savedInstanceState == null) {
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.tag_feed_container, NewsFeedFragment.forTag(query)).commitNow();
        }
    }
}
