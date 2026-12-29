package com.vktea.msg.info;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.SwitchCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.msg.MessageAvatars;
import com.vktea.msg.info.ChatInfoModels.Member;

import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

/** Классический список экрана беседы: строки и карточки расположены как у Coffee. */
final class ChatInfoAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> implements ChatCardDecoration.Blocks {
    enum Type { HEADER, TITLE, SWITCH, SUMMARY, ATTACHMENTS, ADD_MEMBER, MEMBER, BUTTON, PAD }

    static final class Row {
        final Type type;
        final int flags;
        final int text;
        final Member member;

        private Row(Type type, int flags, int text, Member member) {
            this.type = type; this.flags = flags; this.text = text; this.member = member;
        }

        static Row header() { return new Row(Type.HEADER, ChatCardDecoration.BOTTOM, 0, null); }
        static Row title(int text) { return new Row(Type.TITLE, ChatCardDecoration.TOP, text, null); }
        static Row sound() { return new Row(Type.SWITCH, ChatCardDecoration.MIDDLE, R.string.chat_info_sound, null); }
        static Row dnd() { return new Row(Type.SUMMARY, ChatCardDecoration.MIDDLE, R.string.chat_info_dnd, null); }
        static Row pad() { return new Row(Type.PAD, ChatCardDecoration.BOTTOM, 0, null); }
        static Row attachments() {
            return new Row(Type.ATTACHMENTS, ChatCardDecoration.TOP | ChatCardDecoration.BOTTOM,
                    R.string.chat_info_attachments, null);
        }
        static Row addMember() { return new Row(Type.ADD_MEMBER, ChatCardDecoration.MIDDLE, 0, null); }
        static Row member(Member member) { return new Row(Type.MEMBER, ChatCardDecoration.MIDDLE, 0, member); }
        static Row button(int text) {
            return new Row(Type.BUTTON, ChatCardDecoration.TOP | ChatCardDecoration.BOTTOM, text, null);
        }
    }

    interface Listener {
        void onRename(String title);
        void onSoundChanged(boolean sound);
        void onDndClicked();
        void onAttachmentsClicked();
        void onAddMemberClicked();
        void onMemberClicked(Member member);
        boolean onMemberLongClicked(Member member);
        void onRemoveMemberClicked(Member member);
        void onButtonClicked();
    }

    private final Listener listener;
    private List<Row> rows = Collections.emptyList();
    private String title = "";
    private boolean titleEnabled;
    private boolean sound;
    private String dnd = "";
    private Predicate<Member> removeRule = member -> false;
    private Function<Member, String> subtitles = member -> "";

    ChatInfoAdapter(Listener listener) { this.listener = listener; }

    void submit(List<Row> rows, String title, boolean titleEnabled, boolean sound, String dnd,
                Predicate<Member> removeRule, Function<Member, String> subtitles) {
        this.rows = rows;
        this.title = title == null ? "" : title;
        this.titleEnabled = titleEnabled;
        this.sound = sound;
        this.dnd = dnd == null ? "" : dnd;
        this.removeRule = removeRule;
        this.subtitles = subtitles;
        notifyDataSetChanged();
    }

    @Override public int blockFlags(int position) {
        return position < 0 || position >= rows.size() ? ChatCardDecoration.MIDDLE : rows.get(position).flags;
    }

    @Override public int getItemViewType(int position) { return rows.get(position).type.ordinal(); }

    @Override public int getItemCount() { return rows.size(); }

    @NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        switch (Type.values()[viewType]) {
            case HEADER: return new HeaderHolder(inflater.inflate(R.layout.item_chat_info_header, parent, false));
            case TITLE: return new TextHolder(inflater.inflate(R.layout.item_chat_title, parent, false), R.id.chat_info_row_title);
            case SWITCH: return new SwitchHolder(inflater.inflate(R.layout.item_chat_switch, parent, false));
            case SUMMARY: return new SummaryHolder(inflater.inflate(R.layout.item_chat_summary, parent, false));
            case ATTACHMENTS: return new TextHolder(inflater.inflate(R.layout.item_chat_attachments_row, parent, false), R.id.chat_info_row_text);
            case ADD_MEMBER: return new ClickHolder(inflater.inflate(R.layout.item_chat_add_member, parent, false),
                    v -> listener.onAddMemberClicked());
            case MEMBER: return new MemberHolder(inflater.inflate(R.layout.item_chat_member, parent, false));
            case BUTTON: return new ButtonHolder(inflater.inflate(R.layout.item_chat_button, parent, false));
            default: return new PadHolder(inflater.inflate(R.layout.item_chat_pad, parent, false));
        }
    }

    @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Row row = rows.get(position);
        switch (row.type) {
            case HEADER: ((HeaderHolder) holder).bind(title, titleEnabled, listener); break;
            case TITLE: ((TextHolder) holder).text.setText(row.text); break;
            case SWITCH: ((SwitchHolder) holder).bind(sound, listener); break;
            case SUMMARY: ((SummaryHolder) holder).bind(row.text, dnd, listener); break;
            case ATTACHMENTS:
                ((TextHolder) holder).text.setText(row.text);
                holder.itemView.setOnClickListener(v -> listener.onAttachmentsClicked());
                break;
            case MEMBER: ((MemberHolder) holder).bind(row.member, removeRule, subtitles, listener); break;
            case BUTTON: ((ButtonHolder) holder).bind(row.text, listener); break;
            default: break;
        }
    }

    static String duration(int seconds) {
        if (seconds >= 3600) return String.format(java.util.Locale.ROOT, "%d:%02d:%02d",
                seconds / 3600, (seconds % 3600) / 60, seconds % 60);
        return String.format(java.util.Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    /** Название сохраняется по «Готово» на клавиатуре, как в Coffee. */
    static boolean done(int actionId, KeyEvent event) {
        if (actionId == EditorInfo.IME_ACTION_DONE) return true;
        return actionId == EditorInfo.IME_NULL && event != null
                && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN;
    }

    static final class HeaderHolder extends RecyclerView.ViewHolder {
        final EditText name;
        HeaderHolder(View item) {
            super(item);
            name = item.findViewById(R.id.chat_info_name);
            name.setOnEditorActionListener((view, actionId, event) -> {
                if (!done(actionId, event)) return false;
                Listener listener = (Listener) view.getTag(R.id.chat_info_name);
                if (listener != null) listener.onRename(view.getText().toString().trim());
                return true;
            });
        }
        void bind(String title, boolean enabled, Listener listener) {
            name.setTag(R.id.chat_info_name, listener);
            name.setText(title);
            name.setSelection(title == null ? 0 : title.length());
            name.setEnabled(enabled);
        }
    }

    static final class TextHolder extends RecyclerView.ViewHolder {
        final TextView text;
        TextHolder(View item, int id) { super(item); text = item.findViewById(id); }
    }

    static final class SwitchHolder extends RecyclerView.ViewHolder implements CompoundButton.OnCheckedChangeListener {
        final SwitchCompat toggle;
        Listener listener;
        SwitchHolder(View item) {
            super(item);
            ((TextView) item.findViewById(R.id.chat_info_switch_label)).setText(R.string.chat_info_sound);
            toggle = item.findViewById(R.id.chat_info_switch);
        }
        void bind(boolean checked, Listener listener) {
            this.listener = listener;
            toggle.setOnCheckedChangeListener(null);
            toggle.setChecked(checked);
            toggle.setOnCheckedChangeListener(this);
        }
        @Override public void onCheckedChanged(CompoundButton button, boolean checked) { listener.onSoundChanged(checked); }
    }

    static final class SummaryHolder extends RecyclerView.ViewHolder {
        final TextView title, summary;
        SummaryHolder(View item) {
            super(item);
            title = item.findViewById(R.id.chat_info_summary_title);
            summary = item.findViewById(R.id.chat_info_summary_text);
        }
        void bind(int text, String dnd, Listener listener) {
            title.setText(text);
            summary.setText(dnd);
            summary.setVisibility(TextUtils.isEmpty(dnd) ? View.GONE : View.VISIBLE);
            itemView.setOnClickListener(v -> listener.onDndClicked());
        }
    }

    static final class ClickHolder extends RecyclerView.ViewHolder {
        ClickHolder(View item, View.OnClickListener listener) { super(item); item.setOnClickListener(listener); }
    }

    static final class PadHolder extends RecyclerView.ViewHolder { PadHolder(View item) { super(item); } }

    static final class ButtonHolder extends RecyclerView.ViewHolder {
        final TextView button;
        ButtonHolder(View item) { super(item); button = item.findViewById(R.id.chat_info_button); }
        void bind(int text, Listener listener) {
            button.setText(text);
            itemView.setOnClickListener(v -> listener.onButtonClicked());
        }
    }

    static final class MemberHolder extends RecyclerView.ViewHolder {
        final ImageView photo, online, remove;
        final TextView name, subtitle;
        MemberHolder(View item) {
            super(item);
            photo = item.findViewById(R.id.chat_member_photo);
            online = item.findViewById(R.id.chat_member_online);
            remove = item.findViewById(R.id.chat_member_remove);
            name = item.findViewById(R.id.chat_member_name);
            subtitle = item.findViewById(R.id.chat_member_subtitle);
        }
        void bind(Member member, Predicate<Member> removeRule, Function<Member, String> subtitles, Listener listener) {
            name.setText(member.name);
            String caption = subtitles.apply(member);
            subtitle.setText(caption);
            subtitle.setVisibility(TextUtils.isEmpty(caption) ? View.GONE : View.VISIBLE);
            MessageAvatars.bind(photo, member.id, member.photo, member.group());
            online.setVisibility(member.online ? View.VISIBLE : View.GONE);
            remove.setVisibility(removeRule.test(member) ? View.VISIBLE : View.GONE);
            remove.setOnClickListener(v -> listener.onRemoveMemberClicked(member));
            remove.setOnLongClickListener(v -> listener.onMemberLongClicked(member));
            itemView.setOnClickListener(v -> listener.onMemberClicked(member));
            itemView.setOnLongClickListener(v -> listener.onMemberLongClicked(member));
            itemView.setContentDescription(member.name);
        }
    }
}
