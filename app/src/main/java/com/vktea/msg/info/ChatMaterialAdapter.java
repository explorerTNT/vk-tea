package com.vktea.msg.info;

import android.content.Context;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.vktea.R;
import com.vktea.msg.info.ChatInfoModels.Material;
import com.vktea.msg.info.ChatInfoModels.Page;
import com.vktea.ui.StyleBCards;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Один тип вложений переписки: фотографии сеткой, остальное списком. */
final class ChatMaterialAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    interface Listener {
        void onPhotoClicked(int position);
        void onMaterialClicked(Material material);
    }

    static final int PHOTO = 0, VIDEO = 1, LINK = 2, FILE = 3, AUDIO = 4;

    final String type;
    private final boolean modern;
    private final Listener listener;
    private final List<Material> items = new ArrayList<>();

    ChatMaterialAdapter(String type, boolean modern, Listener listener) {
        this.type = type;
        this.modern = modern;
        this.listener = listener;
    }

    static int kind(String type) {
        switch (type) {
            case ChatInfoModels.VIDEO: return VIDEO;
            case ChatInfoModels.LINK: return LINK;
            case ChatInfoModels.FILE: return FILE;
            case ChatInfoModels.AUDIO: return AUDIO;
            default: return PHOTO;
        }
    }

    void submit(Page<Material> page) {
        int start = items.size();
        items.addAll(page.items);
        if (start == 0) notifyDataSetChanged();
        else notifyItemRangeInserted(start, items.size() - start);
    }

    void clear() {
        int size = items.size();
        items.clear();
        if (size > 0) notifyItemRangeRemoved(0, size);
    }

    boolean isEmpty() { return items.isEmpty(); }

    /** Адреса всех показанных фотографий, чтобы листать их в просмотрщике. */
    List<String> photoUrls() {
        List<String> urls = new ArrayList<>();
        for (Material item : items) urls.add(item.url);
        return urls;
    }

    static String size(long bytes) {
        if (bytes <= 0) return "";
        if (bytes < 1024) return bytes + " Б";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f КБ", bytes / 1024d);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.ROOT, "%.1f МБ", bytes / (1024d * 1024));
        return String.format(Locale.ROOT, "%.1f ГБ", bytes / (1024d * 1024 * 1024));
    }

    @Override public int getItemCount() { return items.size(); }

    @Override public int getItemViewType(int position) { return kind(type); }

    @NonNull
    @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int kind) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        View view;
        switch (kind) {
            case VIDEO:
                view = inflater.inflate(modern ? R.layout.item_video_card_b : R.layout.item_video_card, parent, false);
                if (modern) StyleBCards.card(view, true, 12, 4);
                return new VideoHolder(view);
            case LINK: return new LinkHolder(inflater.inflate(R.layout.item_chat_link, parent, false));
            case FILE: return new FileHolder(inflater.inflate(R.layout.item_document, parent, false));
            case AUDIO: return new AudioHolder(inflater.inflate(R.layout.item_audio_track, parent, false));
            default: return new PhotoHolder(inflater.inflate(R.layout.item_chat_material_photo, parent, false));
        }
    }

    @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Material item = items.get(position);
        switch (kind(type)) {
            case VIDEO: ((VideoHolder) holder).bind(item, listener); break;
            case LINK: ((LinkHolder) holder).bind(item, listener); break;
            case FILE: ((FileHolder) holder).bind(item, listener); break;
            case AUDIO: ((AudioHolder) holder).bind(item, listener); break;
            default: ((PhotoHolder) holder).bind(item, position, listener); break;
        }
    }

    @Override public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        ImageView image = null;
        if (holder instanceof PhotoHolder) image = ((PhotoHolder) holder).image;
        else if (holder instanceof VideoHolder) image = ((VideoHolder) holder).preview;
        else if (holder instanceof LinkHolder) image = ((LinkHolder) holder).image;
        if (image != null) Glide.with(image).clear(image);
    }

    static final class PhotoHolder extends RecyclerView.ViewHolder {
        final ImageView image;
        PhotoHolder(View view) {
            super(view);
            image = view.findViewById(R.id.photo_cell_image);
        }
        void bind(Material item, int position, Listener listener) {
            image.setImageBitmap(null);
            Glide.with(image).load(item.thumb.isEmpty() ? item.url : item.thumb).centerCrop().into(image);
            image.setOnClickListener(v -> listener.onPhotoClicked(position));
        }
    }

    static final class VideoHolder extends RecyclerView.ViewHolder {
        final ImageView preview;
        final TextView duration, title, meta;
        VideoHolder(View view) {
            super(view);
            preview = view.findViewById(R.id.video_preview);
            duration = view.findViewById(R.id.video_duration);
            title = view.findViewById(R.id.video_title);
            meta = view.findViewById(R.id.video_meta);
        }
        void bind(Material item, Listener listener) {
            Glide.with(preview).load(item.thumb).centerCrop().into(preview);
            duration.setText(item.duration > 0 ? ChatInfoAdapter.duration(item.duration) : "");
            title.setText(item.title);
            meta.setText("");
            itemView.setOnClickListener(v -> listener.onMaterialClicked(item));
        }
    }

    static final class LinkHolder extends RecyclerView.ViewHolder {
        final TextView letter, title, url;
        final ImageView image;
        LinkHolder(View view) {
            super(view);
            letter = view.findViewById(R.id.chat_link_letter);
            image = view.findViewById(R.id.chat_link_image);
            title = view.findViewById(R.id.chat_link_title);
            url = view.findViewById(R.id.chat_link_url);
        }
        void bind(Material item, Listener listener) {
            String name = item.title.isEmpty() ? item.url : item.title;
            title.setText(name);
            url.setText(host(item.url));
            String first = name.trim().isEmpty() ? "" : name.trim().substring(0, 1).toUpperCase(Locale.getDefault());
            letter.setText(first);
            letter.setVisibility(item.thumb.isEmpty() ? View.VISIBLE : View.INVISIBLE);
            Glide.with(image).clear(image);
            image.setImageDrawable(null);
            if (!item.thumb.isEmpty())
                Glide.with(image).load(item.thumb).centerInside().into(image);
            itemView.setOnClickListener(v -> listener.onMaterialClicked(item));
        }
    }

    /** Сайт без схемы: vk.com, а не https://vk.com/im. */
    static String host(String url) {
        String value = url == null ? "" : url.trim();
        if (value.isEmpty()) return "";
        Uri uri = Uri.parse(value.contains("://") ? value : "https://" + value);
        String host = uri.getHost();
        return host == null || host.isEmpty() ? value : host;
    }

    static final class FileHolder extends RecyclerView.ViewHolder {
        final TextView title, detail;
        FileHolder(View view) {
            super(view);
            title = view.findViewById(R.id.document_title);
            detail = view.findViewById(R.id.document_detail);
        }
        void bind(Material item, Listener listener) {
            Context context = itemView.getContext();
            String ext = item.ext.isEmpty() ? context.getString(R.string.documents_no_extension) : item.ext;
            String size = size(item.size);
            detail.setText(size.isEmpty() ? ext : context.getString(R.string.chat_info_file_info, ext, size));
            title.setText(item.title.isEmpty() ? context.getString(R.string.documents_no_extension) : item.title);
            itemView.setOnClickListener(v -> listener.onMaterialClicked(item));
        }
    }

    static final class AudioHolder extends RecyclerView.ViewHolder {
        final TextView title, artist, duration;
        AudioHolder(View view) {
            super(view);
            title = view.findViewById(R.id.audio_track_title);
            artist = view.findViewById(R.id.audio_track_artist);
            duration = view.findViewById(R.id.audio_list_duration);
        }
        void bind(Material item, Listener listener) {
            title.setText(item.title);
            artist.setText(item.subtitle);
            duration.setText(item.duration > 0 ? ChatInfoAdapter.duration(item.duration) : "");
            itemView.setOnClickListener(v -> listener.onMaterialClicked(item));
        }
    }

    /** Где стоит материал в списке или -1. */
    int itemPosition(Material material) { return material == null ? -1 : items.indexOf(material); }
}
