package com.vktea.stories;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

import com.bumptech.glide.Glide;
import com.vktea.R;
import com.vktea.msg.MessageAvatars;
import com.vktea.stories.StoryModels.Owner;
import com.vktea.stories.StoryModels.Story;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Одна страница просмотрщика: истории одного владельца подряд. */
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public final class StoryPageFragment extends Fragment implements StoryTicker.Host {
    private static final String ARG_OWNER = "owner";
    /** Снимок показывается пять секунд: успеть рассмотреть, но не заскучать. */
    static final long PHOTO_MILLIS = 5_000;
    /** История, которую уже нельзя посмотреть, не задерживает. */
    static final long EXPIRED_MILLIS = 3_000;
    /** Если длительность видео неизвестна, ориентируемся на это значение. */
    static final long FALLBACK_VIDEO_MILLIS = 15_000;
    private static final long TAP_MILLIS = 500;

    /** Экран, которому принадлежит страница: он хранит ленту, плеер и ходит в VK. */
    public interface Host {
        StorySession session();

        ExoPlayer player();

        void markSeen(Story story);

        /** Истории владельца закончились и сеанс перешёл к следующему. */
        void onOwnerChanged();

        /** Больше нечего показывать. */
        void onFinished();

        void onReply(Owner owner, Story story);

        void showActions(View anchor, Owner owner, Story story);

        void openProfile(Owner owner);

        boolean isSelf(Owner owner);
    }

    private Host host;
    private StorySession session;
    private StoryTicker ticker;
    private ImageView photo;
    private PlayerView video;
    private StoryProgressView progress;
    private TextView date;
    private View expiredView;
    private TextView reply;
    private Story shown;
    private int ownerAtShow;
    private boolean videoActive;
    private boolean endedHandled;
    private boolean paused;
    private int touchSlop;
    private float downX;
    private float downY;
    private long downAt;

    private final Player.Listener videoListener = new Player.Listener() {
        @Override public void onEvents(@NonNull Player player, @NonNull Player.Events events) {
            if (!videoActive || shown == null || ticker == null) return;
            long duration = player.getDuration() > 0 ? player.getDuration() : shown.durationMs;
            if (duration > 0) ticker.externally(player.getCurrentPosition(), duration);
        }

        @Override public void onPlaybackStateChanged(int state) {
            if (videoActive && state == Player.STATE_ENDED && !endedHandled) {
                endedHandled = true;
                ticker.stop();
                if (progress != null && session != null) progress.setProgress(session.storyIndex(), 1f);
                step(1);
            }
        }
    };

    static StoryPageFragment newInstance(int ownerIndex) {
        StoryPageFragment fragment = new StoryPageFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_OWNER, ownerIndex);
        fragment.setArguments(args);
        return fragment;
    }

    @Override public void onAttach(@NonNull Context context) {
        super.onAttach(context);
        host = context instanceof Host ? (Host) context : null;
    }

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_story_page, container, false);
        photo = view.findViewById(R.id.story_photo);
        video = view.findViewById(R.id.story_video);
        progress = view.findViewById(R.id.story_progress);
        avatar = view.findViewById(R.id.story_avatar);
        name = view.findViewById(R.id.story_name);
        date = view.findViewById(R.id.story_date);
        expiredView = view.findViewById(R.id.story_expired);
        reply = view.findViewById(R.id.story_reply);
        touchSlop = ViewConfiguration.get(requireContext()).getScaledTouchSlop();
        ticker = new StoryTicker(new Handler(Looper.getMainLooper()), this);

        View prev = view.findViewById(R.id.story_prev);
        View next = view.findViewById(R.id.story_next);
        prev.setOnClickListener(v -> step(-1));
        next.setOnClickListener(v -> step(1));
        View.OnTouchListener press = this::onZoneTouch;
        prev.setOnTouchListener(press);
        next.setOnTouchListener(press);
        view.findViewById(R.id.story_header).setOnClickListener(v -> {
            if (session != null && host != null) host.openProfile(session.owner());
        });
        view.findViewById(R.id.story_more).setOnClickListener(v -> {
            if (session != null && host != null && shown != null) host.showActions(v, session.owner(), shown);
        });
        view.findViewById(R.id.story_close).setOnClickListener(v -> requireActivity().finish());
        reply.setOnClickListener(v -> {
            if (session != null && host != null && shown != null) host.onReply(session.owner(), shown);
        });
        return view;
    }

    private ImageView avatar;
    private TextView name;

    @Override public void onResume() {
        super.onResume();
        show();
    }

    @Override public void onPause() {
        if (ticker != null) ticker.stop();
        releaseVideo();
        super.onPause();
    }

    @Override public void onDestroyView() {
        if (ticker != null) ticker.stop();
        if (photo != null) Glide.with(photo).clear(photo);
        photo = null;
        video = null;
        progress = null;
        avatar = null;
        name = null;
        super.onDestroyView();
    }

    /** Показывает текущую историю сеанса с начала. */
    private void show() {
        if (host == null || getView() == null || ticker == null) return;
        session = host.session();
        Story story = session.story();
        if (story == null) {
            host.onFinished();
            return;
        }
        shown = story;
        ownerAtShow = session.ownerIndex();
        endedHandled = false;
        Owner owner = session.owner();
        progress.setSegments(owner.stories.size(), session.storyIndex());
        name.setText(owner.name);
        date.setText(moment(story.date));
        MessageAvatars.bind(avatar, owner.photo, false);
        expiredView.setVisibility(View.GONE);
        reply.setVisibility(host.isSelf(owner) ? View.GONE : View.VISIBLE);
        host.markSeen(story);
        releaseVideo();
        if (story.expired) {
            showStill(story.previewUrl, null);
            expiredView.setVisibility(View.VISIBLE);
            ticker.start(EXPIRED_MILLIS);
        } else if (story.isVideo()) {
            if (startVideo(story)) return;
            showStill(story.firstFrame, story.previewUrl);
            ticker.start(FALLBACK_VIDEO_MILLIS);
        } else {
            showStill(story.photoUrl, story.previewUrl);
            ticker.start(PHOTO_MILLIS);
        }
    }

    /** Сегодняшние истории отмечаем временем, остальные днём. */
    static String moment(long epochSeconds) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(epochSeconds * 1000L);
        Calendar now = Calendar.getInstance();
        boolean today = now.get(Calendar.YEAR) == calendar.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == calendar.get(Calendar.DAY_OF_YEAR);
        return new SimpleDateFormat(today ? "HH:mm" : "d MMM", Locale.getDefault())
                .format(new Date(calendar.getTimeInMillis()));
    }

    private void showStill(String url, String preview) {
        photo.setVisibility(View.VISIBLE);
        video.setVisibility(View.GONE);
        if (url == null || url.isEmpty()) {
            photo.setImageDrawable(null);
            return;
        }
        // Маленькая копия появляется сразу, большой снимок приходит следом.
        if (preview == null || preview.isEmpty()) Glide.with(this).load(url).centerCrop().into(photo);
        else Glide.with(this).load(url).thumbnail(Glide.with(this).load(preview)).centerCrop().into(photo);
    }

    private boolean startVideo(Story story) {
        ExoPlayer player = host == null ? null : host.player();
        if (player == null || story.videoUrl == null || story.videoUrl.isEmpty()) return false;
        photo.setVisibility(View.GONE);
        video.setVisibility(View.VISIBLE);
        video.setPlayer(player);
        player.addListener(videoListener);
        player.setMediaItem(MediaItem.fromUri(story.videoUrl));
        player.prepare();
        player.play();
        videoActive = true;
        if (paused) player.pause();
        ticker.externally(0, story.durationMs > 0 ? story.durationMs : FALLBACK_VIDEO_MILLIS);
        return true;
    }

    private void releaseVideo() {
        ExoPlayer player = host == null ? null : host.player();
        if (player != null) {
            player.removeListener(videoListener);
            if (videoActive) player.pause();
        }
        if (video != null) video.setPlayer(null);
        videoActive = false;
    }

    /** @return true, пока нажатие обрабатывается здесь. */
    private boolean onZoneTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                downAt = SystemClock.uptimeMillis();
                view.setPressed(true);
                setPaused(true);
                return true;
            case MotionEvent.ACTION_UP:
                view.setPressed(false);
                setPaused(false);
                boolean still = Math.abs(event.getX() - downX) < touchSlop
                        && Math.abs(event.getY() - downY) < touchSlop;
                if (still && SystemClock.uptimeMillis() - downAt < TAP_MILLIS) view.performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                view.setPressed(false);
                setPaused(false);
                return true;
            default:
                return false;
        }
    }

    /** Удержание пальца останавливает историю, отпускание продолжает. */
    private void setPaused(boolean value) {
        if (paused == value || ticker == null) return;
        paused = value;
        ExoPlayer player = host == null ? null : host.player();
        if (paused) {
            ticker.pause();
            if (videoActive && player != null) player.pause();
        } else {
            ticker.resume();
            if (videoActive && player != null) player.play();
        }
    }

    private void step(int direction) {
        if (session == null || host == null) return;
        boolean moved = direction > 0 ? session.next() : session.previous();
        if (!moved) {
            // В конце ленты закрываемся, в начале первой истории просто показываем её снова.
            if (direction > 0) host.onFinished();
            else show();
            return;
        }
        if (session.ownerIndex() != ownerAtShow) {
            host.onOwnerChanged();
            return;
        }
        show();
    }

    @Override public void onProgress(float fraction) {
        if (progress != null && session != null) progress.setProgress(session.storyIndex(), fraction);
    }

    @Override public void onFinished() { step(1); }
}
