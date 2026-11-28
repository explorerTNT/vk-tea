package com.vktea.menu;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Edits a draft; cancelling the dialog leaves both preferences and the drawer untouched. */
public final class MenuOrderDialog {
    private MenuOrderDialog() { }

    public static void show(Context context, List<MenuEntry> current, List<MenuEntry> defaults,
                            Consumer<List<MenuEntry>> onSave) {
        List<MenuEntry> draft = new ArrayList<>(current);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        TextView hint = new TextView(context);
        int padding = Math.round(16 * context.getResources().getDisplayMetrics().density);
        hint.setPadding(padding, padding, padding, padding / 2);
        hint.setText(R.string.menu_order_hint);
        hint.setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.almost_black));
        root.addView(hint);
        RecyclerView list = new RecyclerView(context);
        list.setLayoutManager(new LinearLayoutManager(context));
        Adapter adapter = new Adapter(draft);
        list.setAdapter(adapter);
        int maxHeight = Math.round(480 * context.getResources().getDisplayMetrics().density);
        int height = Math.min(maxHeight, Math.round(context.getResources().getDisplayMetrics().heightPixels * 0.55f));
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));

        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            @Override public boolean onMove(@NonNull RecyclerView recyclerView,
                                            @NonNull RecyclerView.ViewHolder from,
                                            @NonNull RecyclerView.ViewHolder to) {
                int source = from.getBindingAdapterPosition();
                int target = to.getBindingAdapterPosition();
                if (source == RecyclerView.NO_POSITION || target == RecyclerView.NO_POSITION) return false;
                adapter.move(source, target);
                return true;
            }
            @Override public void onSwiped(@NonNull RecyclerView.ViewHolder holder, int direction) { }
        }).attachToRecyclerView(list);

        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(R.string.settings_menu_order)
                .setView(root)
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.menu_order_reset, null)
                .setPositiveButton(R.string.menu_order_save, (d, which) -> onSave.accept(new ArrayList<>(draft)))
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            for (int i = 0; i < defaults.size(); i++) {
                int id = defaults.get(i).id;
                for (int j = i; j < draft.size(); j++) {
                    if (draft.get(j).id == id) {
                        adapter.move(j, i);
                        break;
                    }
                }
            }
            list.scrollToPosition(0);
        }));
        dialog.show();
    }

    private static final class Adapter extends RecyclerView.Adapter<Adapter.Holder> {
        private final List<MenuEntry> entries;

        Adapter(List<MenuEntry> entries) { this.entries = entries; }

        void move(int from, int to) {
            if (from < 0 || to < 0 || from >= entries.size() || to >= entries.size() || from == to) return;
            entries.add(to, entries.remove(from));
            notifyItemMoved(from, to);
            notifyItemRangeChanged(Math.min(from, to), Math.abs(from - to) + 1);
        }

        @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_menu_order, parent, false));
        }

        @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
            MenuEntry entry = entries.get(position);
            holder.title.setText(entry.titleRes);
            holder.icon.setImageResource(entry.iconRes);
            CharSequence name = holder.title.getText();
            holder.up.setContentDescription(holder.itemView.getContext().getString(R.string.menu_order_up, name));
            holder.down.setContentDescription(holder.itemView.getContext().getString(R.string.menu_order_down, name));
            holder.up.setEnabled(position > 0);
            holder.down.setEnabled(position < entries.size() - 1);
            holder.up.setAlpha(holder.up.isEnabled() ? 1f : 0.3f);
            holder.down.setAlpha(holder.down.isEnabled() ? 1f : 0.3f);
        }

        @Override public int getItemCount() { return entries.size(); }

        final class Holder extends RecyclerView.ViewHolder {
            final TextView title;
            final ImageView icon;
            final ImageButton up, down;
            Holder(@NonNull View view) {
                super(view);
                title = view.findViewById(R.id.order_title);
                icon = view.findViewById(R.id.order_icon);
                up = view.findViewById(R.id.order_up);
                down = view.findViewById(R.id.order_down);
                up.setOnClickListener(v -> {
                    int position = getBindingAdapterPosition();
                    if (position != RecyclerView.NO_POSITION) move(position, position - 1);
                });
                down.setOnClickListener(v -> {
                    int position = getBindingAdapterPosition();
                    if (position != RecyclerView.NO_POSITION) move(position, position + 1);
                });
            }
        }
    }
}
