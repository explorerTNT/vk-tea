package com.vktea.photos;

import android.app.Application;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModelProvider;
import com.vktea.R;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Local photo editor. It never writes to the original URI and never sends a network request. */
public final class PhotoCropActivity extends AppCompatActivity {
    private Editor editor;
    private PhotoCropView crop;
    private TextView status;
    private Button rotate, done;

    @Override protected void onCreate(@Nullable Bundle savedState) {
        super.onCreate(savedState);
        editor = new ViewModelProvider(this).get(Editor.class);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(android.graphics.Color.BLACK);
        TextView title = new TextView(this); title.setText(R.string.photo_crop_title);
        title.setTextColor(android.graphics.Color.WHITE); title.setTextSize(20); title.setGravity(Gravity.CENTER);
        title.setPadding(12, 16, 12, 8); root.addView(title);
        crop = new PhotoCropView(this); root.addView(crop, new LinearLayout.LayoutParams(-1, 0, 1));
        status = new TextView(this); status.setTextColor(android.graphics.Color.WHITE); status.setGravity(Gravity.CENTER);
        status.setText(R.string.photo_crop_loading); root.addView(status);
        LinearLayout bar = new LinearLayout(this);
        Button cancel = new Button(this); cancel.setText(android.R.string.cancel); cancel.setOnClickListener(v -> finish());
        rotate = new Button(this); rotate.setText(R.string.photo_crop_rotate);
        rotate.setOnClickListener(v -> { crop.rotateClockwise(); saveGeometry(); });
        done = new Button(this); done.setText(R.string.photo_crop_done);
        done.setOnClickListener(v -> { saveGeometry(); editor.write(); });
        bar.addView(cancel, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(rotate, new LinearLayout.LayoutParams(0, -2, 1)); root.addView(bar);
        LinearLayout finalBar = new LinearLayout(this);
        Button original = new Button(this); original.setText(R.string.photo_crop_original);
        original.setOnClickListener(v -> {
            Uri source = getIntent() == null ? null : getIntent().getData();
            if (source != null && "content".equals(source.getScheme())) {
                setResult(RESULT_OK, new Intent().setData(source).putExtra("original", true));
                finish();
            }
        });
        finalBar.addView(original, new LinearLayout.LayoutParams(0, -2, 1));
        finalBar.addView(done, new LinearLayout.LayoutParams(0, -2, 1)); root.addView(finalBar); setContentView(root);
        crop.setState(editor.rotation, editor.rectangle);
        editor.bitmap.observe(this, value -> { if (value != null) crop.setImage(value); });
        editor.status.observe(this, value -> {
            if (value == null) return;
            boolean ready = value == Editor.READY;
            crop.setEnabled(ready); rotate.setEnabled(ready); done.setEnabled(ready);
            status.setText(value == Editor.READY ? R.string.photo_crop_instruction
                    : value == Editor.ANIMATED ? R.string.photo_crop_animated
                    : value == Editor.FAILED ? R.string.photo_crop_error : R.string.photo_crop_loading);
        });
        editor.output.observe(this, value -> {
            if (value == null || isFinishing() || isDestroyed()) return;
            Uri uri = editor.takeOutput();
            if (uri != null) { setResult(RESULT_OK, new Intent().setData(uri)); finish(); }
        });
        if (!editor.started) {
            Uri source = getIntent() == null ? null : getIntent().getData();
            editor.load(source);
        }
    }
    @Override protected void onPause() { saveGeometry(); super.onPause(); }
    private void saveGeometry() {
        if (editor != null && crop != null) { editor.rectangle = crop.crop(); editor.rotation = crop.rotation(); }
    }

    /** Retains only a bounded in-memory preview and geometry during configuration changes. */
    public static final class Editor extends AndroidViewModel {
        static final int LOADING = 0, READY = 1, SAVING = 2, FAILED = 3, ANIMATED = 4;
        final MutableLiveData<Bitmap> bitmap = new MutableLiveData<>();
        final MutableLiveData<Integer> status = new MutableLiveData<>(LOADING);
        final MutableLiveData<PhotoEditProcessor.Output> output = new MutableLiveData<>();
        private final ExecutorService worker = Executors.newSingleThreadExecutor();
        private volatile boolean closed, taken;
        private volatile Bitmap preview;
        private volatile PhotoEditProcessor.Output result;
        boolean started;
        int rotation;
        RectF rectangle = new RectF(0, 0, 1, 1);

        public Editor(@NonNull Application app) { super(app); }
        void load(@Nullable Uri source) {
            if (started) return;
            started = true;
            if (source == null || !"content".equals(source.getScheme())) { status.setValue(FAILED); return; }
            worker.execute(() -> {
                try {
                    Bitmap loaded = PhotoEditProcessor.load(getApplication(), source);
                    preview = loaded;
                    if (!closed) { bitmap.postValue(loaded); status.postValue(READY); }
                } catch (PhotoEditProcessor.AnimatedImageException failure) {
                    if (!closed) status.postValue(ANIMATED);
                } catch (IOException | RuntimeException | OutOfMemoryError failure) {
                    if (!closed) status.postValue(FAILED);
                }
            });
        }
        void write() {
            if (!Integer.valueOf(READY).equals(status.getValue()) || preview == null) return;
            final int angle = rotation; final RectF area = new RectF(rectangle);
            status.setValue(SAVING);
            worker.execute(() -> {
                Bitmap transformed = null;
                try {
                    transformed = PhotoEditProcessor.transform(preview, angle, area);
                    PhotoEditProcessor.Output saved = PhotoEditProcessor.write(getApplication(), transformed);
                    result = saved;
                    if (closed) PhotoEditProcessor.delete(saved);
                    else output.postValue(saved);
                } catch (IOException | RuntimeException | OutOfMemoryError failure) {
                    if (!closed) status.postValue(FAILED);
                } finally {
                    if (transformed != null && transformed != preview && !transformed.isRecycled()) transformed.recycle();
                }
            });
        }
        @Nullable Uri takeOutput() {
            PhotoEditProcessor.Output saved = result;
            if (saved == null || taken) return null;
            taken = true;
            return saved.uri;
        }
        @Override protected void onCleared() {
            closed = true;
            worker.execute(() -> {
                if (!taken && result != null) PhotoEditProcessor.delete(result);
                if (preview != null && !preview.isRecycled()) preview.recycle();
            });
            worker.shutdown();
        }
    }
}
