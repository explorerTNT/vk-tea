package com.vktea.msg.info;

import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.ImageViewCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.msg.info.ChatInfoModels.Member;
import com.vktea.ui.AppearanceSettings;
import com.vktea.ui.StyleBCards;
import com.vktea.util.RecyclerSteady;

import java.util.Collections;
import java.util.List;

/** Современная тема: вкладка «Участники» экрана беседы. */
public final class ChatMembersFragment extends Fragment {
    /** Экран, которому принадлежит вкладка: он же выполняет все действия. */
    public interface Host {
        boolean ready();
        List<Member> members();
        String subtitle(Member member);
        boolean actionsAvailable(Member member);
        void showActions(Member member);
        void openProfile(long userId);
        void watch(Runnable listener);
        void unwatch(Runnable listener);
    }

    private static final String ARG_PEER_ID = "peer_id";
    private Host host;
    private MemberAdapter adapter;
    private final Runnable refresh = this::render;

    static ChatMembersFragment newInstance(long peerId) {
        ChatMembersFragment fragment = new ChatMembersFragment();
        Bundle args = new Bundle();
        args.putLong(ARG_PEER_ID, peerId);
        fragment.setArguments(args);
        return fragment;
    }

    @Override public void onAttach(@NonNull Context context) {
        super.onAttach(context);
        host = context instanceof Host ? (Host) context : null;
    }

    @Nullable @Override public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                                                 @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_chat_members, container, false);
        RecyclerView list = view.findViewById(R.id.chat_members_list);
        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        RecyclerSteady.steady(list);
        adapter = new MemberAdapter();
        list.setAdapter(adapter);
        return view;
    }

    @Override public void onStart() {
        super.onStart();
        if (host != null) host.watch(refresh);
        render();
    }

    @Override public void onStop() {
        if (host != null) host.unwatch(refresh);
        super.onStop();
    }

    void render() {
        if (adapter == null) return;
        List<Member> members = host != null && host.ready() ? host.members() : null;
        adapter.submit(members == null ? Collections.<Member>emptyList() : members);
    }

    private final class MemberAdapter extends RecyclerView.Adapter<ChatInfoAdapter.MemberHolder> {
        private List<Member> members = Collections.emptyList();
        private final ChatInfoAdapter.Listener listener = new ChatInfoAdapter.Listener() {
            @Override public void onRename(String title) { }
            @Override public void onSoundChanged(boolean sound) { }
            @Override public void onDndClicked() { }
            @Override public void onAttachmentsClicked() { }
            @Override public void onAddMemberClicked() { }
            @Override public void onMemberClicked(Member member) { if (host != null) host.openProfile(member.id); }
            @Override public boolean onMemberLongClicked(Member member) {
                if (host == null || !host.actionsAvailable(member)) return false;
                host.showActions(member);
                return true;
            }
            @Override public void onRemoveMemberClicked(Member member) { }
            @Override public void onButtonClicked() { }
        };

        void submit(List<Member> value) {
            members = value;
            notifyDataSetChanged();
        }

        @Override public int getItemCount() { return members.size(); }

        @NonNull @Override public ChatInfoAdapter.MemberHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View item = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_chat_member, parent, false);
            if (AppearanceSettings.isStyleB(parent.getContext())) StyleBCards.card(item, true, 12, 4);
            return new ChatInfoAdapter.MemberHolder(item);
        }

        @Override public void onBindViewHolder(@NonNull ChatInfoAdapter.MemberHolder row, int position) {
            Member member = members.get(position);
            row.bind(member, m -> false, m -> host == null ? "" : host.subtitle(m), listener);
            // Кнопка справа превращается в «ещё»: всё, что можно сделать с участником, живёт в одном диалоге.
            boolean actions = host != null && host.ready() && host.actionsAvailable(member);
            row.remove.setVisibility(actions ? View.VISIBLE : View.GONE);
            row.remove.setImageResource(R.drawable.ic_chat_info_more);
            ImageViewCompat.setImageTintList(row.remove, ColorStateList.valueOf(
                    ChatCardDecoration.attrColor(row.remove.getContext(), R.attr.teaPostTime)));
            row.remove.setOnLongClickListener(null);
            row.remove.setOnClickListener(v -> host.showActions(member));
        }
    }
}
