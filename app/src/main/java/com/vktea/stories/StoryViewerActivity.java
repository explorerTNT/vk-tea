package com.vktea.stories;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import com.vktea.msg.ChatActivity;
import com.vktea.stories.StoryModels.Owner;
import com.vktea.stories.StoryModels.Story;
import com.vktea.stories.StoryModels.StoryFeed;
import com.vktea.ui.TeaActivity;
import com.vktea.util.Links;

/** Полноэкранный просмотрщик историй: по странице на владельца, листаются как в Coffee. */
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public class StoryViewerActivity extends TeaActivity implements StoryPageFragment.Host {
    public static final String EXTRA_OWNER_ID = "owner_id";
    /** Лента передаётся статически: объекты ленты не сериализуются в Intent. */
    private static StoryFeed pendingFeed;

    private StorySession session;
    private ViewPager2 pager;
    private ExoPlayer player;

    private final ViewPager2.OnPageChangeCallback pageChange = new ViewPager2.OnPageChangeCallback() {
        @Override public void onPageSelected(int position) {
            if (session != null && position != session.ownerIndex()) session.showOwner(position);
        }
    };

    /** @param startOwner владелец, на которого нажали в ленте новостей. */
    public static void open(Context context, StoryFeed feed, long startOwner) {
        pendingFeed = feed;
        Intent intent = new Intent(context, StoryViewerActivity.class);
        intent.putExtra(EXTRA_OWNER_ID, startOwner);
        if (!(context instanceof android.app.Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(intent);
    }

    @Override protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        StoryFeed feed = pendingFeed;
        pendingFeed = null;
        if (feed == null || feed.isEmpty()) {
            finish();
            return;
        }
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_story_viewer);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                .hide(WindowInsetsCompat.Type.systemBars());
        session = createSession(feed, getIntent().getLongExtra(EXTRA_OWNER_ID, 0));
        pager = findViewById(R.id.story_pager);
        pager.setAdapter(new Pages(this));
        pager.setOffscreenPageLimit(1);
        pager.registerOnPageChangeCallback(pageChange);
        pager.setCurrentItem(session.ownerIndex(), false);
        player = createPlayer();
    }

    protected StorySession createSession(StoryFeed feed, long startOwner) {
        return new StorySession(feed, startOwner);
    }

    /** Плеер один на все страницы: страница сама подключает его к своему окну. */
    @Nullable protected ExoPlayer createPlayer() {
        return new ExoPlayer.Builder(this).build();
    }

    @Override protected void onDestroy() {
        if (pager != null) pager.unregisterOnPageChangeCallback(pageChange);
        if (player != null) player.release();
        player = null;
        super.onDestroy();
    }

    // StoryPageFragment.Host

    @Override public StorySession session() { return session; }

    @Nullable @Override public ExoPlayer player() { return player; }

    @Override public void markSeen(Story story) {
        if (story.seen) return;
        String params = "owner_id=" + story.ownerId + "&story_id=" + story.id;
        if (story.accessKey != null && !story.accessKey.isEmpty()) params += "&access_key=" + story.accessKey;
        VKApi.mutate(this, "stories.markSeen", params, new VKApi.Callback() {
            @Override public void success(org.json.JSONObject response) { }
            @Override public void error(Exception e) { }
        });
    }

    @Override public void onOwnerChanged() {
        if (pager != null && pager.getCurrentItem() != session.ownerIndex()) {
            pager.setCurrentItem(session.ownerIndex(), true);
        }
    }

    @Override public void onFinished() { finish(); }

    @Override public void onReply(Owner owner, Story story) {
        Intent intent = new Intent(this, ChatActivity.class);
        intent.putExtra(ChatActivity.EXTRA_PEER_ID, owner.id);
        intent.putExtra(ChatActivity.EXTRA_TITLE, owner.name);
        intent.putExtra(ChatActivity.EXTRA_DRAFT, story.link() + "\n");
        startActivity(intent);
    }

    @Override public void showActions(View anchor, Owner owner, Story story) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(R.string.story_open_profile).setOnMenuItemClickListener(item -> {
            openProfile(owner);
            return true;
        });
        menu.getMenu().add(R.string.story_copy_link).setOnMenuItemClickListener(item -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("story", story.link()));
                Toast.makeText(this, R.string.story_link_copied, Toast.LENGTH_SHORT).show();
            }
            return true;
        });
        if (!isSelf(owner)) {
            menu.getMenu().add(R.string.story_hide).setOnMenuItemClickListener(item -> {
                hide(owner);
                return true;
            });
        }
        menu.show();
    }

    /** stories.banOwner: истории автора больше не показываются в ленте новостей. */
    protected void hide(Owner owner) {
        VKApi.mutate(this, "stories.banOwner", "owners_ids=" + owner.id, new VKApi.Callback() {
            @Override public void success(org.json.JSONObject response) {
                Toast.makeText(StoryViewerActivity.this, R.string.story_hidden, Toast.LENGTH_SHORT).show();
                finish();
            }

            @Override public void error(Exception e) {
                Toast.makeText(StoryViewerActivity.this, R.string.chat_info_action_failed_plain, Toast.LENGTH_LONG).show();
            }
        });
    }

    @Override public void openProfile(Owner owner) {
        long id = owner.group ? -owner.id : owner.id;
        Links.open(this, "https://vk.com/" + (owner.group ? "club" : "id") + id);
    }

    @Override public boolean isSelf(Owner owner) {
        String me = Session.getUserId(this);
        if (me == null || me.isEmpty()) return false;
        try { return Long.parseLong(me) == owner.id; }
        catch (NumberFormatException ignored) { return false; }
    }

    private final class Pages extends FragmentStateAdapter {
        Pages(@NonNull FragmentActivity activity) { super(activity); }

        @NonNull @Override public Fragment createFragment(int position) {
            return StoryPageFragment.newInstance(position);
        }

        @Override public int getItemCount() { return session.feed().owners.size(); }
    }
}
