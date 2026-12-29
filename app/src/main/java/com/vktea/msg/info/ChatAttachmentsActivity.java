package com.vktea.msg.info;

import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.vktea.R;
import com.vktea.ui.TeaActivity;

/** Вложения переписки в классической теме: пять вкладок, как в Coffee. */
public class ChatAttachmentsActivity extends TeaActivity implements ChatMaterialsFragment.Source {
    public static final String EXTRA_PEER_ID = "peer_id";

    private static final String[] TYPES = {ChatInfoModels.PHOTO, ChatInfoModels.VIDEO, ChatInfoModels.AUDIO,
            ChatInfoModels.FILE, ChatInfoModels.LINK};
    private static final int[] TITLES = {R.string.chat_info_tab_photos, R.string.chat_info_tab_videos,
            R.string.chat_info_tab_audio, R.string.chat_info_tab_docs, R.string.chat_info_tab_links};

    private long peerId;
    private ChatInfoRepository repository;

    /** Граница для офлайн-проверок. */
    protected ChatInfoRepository createRepository() { return ChatInfoRepository.create(this); }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        peerId = getIntent().getLongExtra(EXTRA_PEER_ID, 0);
        if (peerId == 0) { finish(); return; }
        setContentView(R.layout.activity_chat_attachments);
        MaterialToolbar toolbar = findViewById(R.id.chat_info_toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        toolbar.setNavigationOnClickListener(v -> finish());
        ViewPager2 pager = findViewById(R.id.chat_info_pager);
        pager.setAdapter(new FragmentStateAdapter(this) {
            @NonNull @Override public Fragment createFragment(int position) {
                return ChatMaterialsFragment.newInstance(peerId, TYPES[position]);
            }
            @Override public int getItemCount() { return TYPES.length; }
        });
        pager.setOffscreenPageLimit(TYPES.length - 1);
        TabLayout tabs = findViewById(R.id.chat_info_tabs);
        new TabLayoutMediator(tabs, pager, (tab, position) -> tab.setText(TITLES[position])).attach();
        repository = createRepository();
    }

    @Override public ChatInfoRepository materialsRepository() { return repository; }

    @Override protected void onDestroy() {
        if (repository != null) repository.close();
        super.onDestroy();
    }
}
