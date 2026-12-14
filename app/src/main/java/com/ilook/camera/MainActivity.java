package com.ilook.camera;

import android.Manifest;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Size;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.MeteringPoint;
import androidx.camera.core.Preview;
import androidx.camera.core.ZoomState;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * iLook Camera: a simple camera that gives photos an iPhone-style look.
 * Live preview is an approximation; the saved photo gets the full treatment (see ColorEngine).
 */
public class MainActivity extends ComponentActivity {

    private SharedPreferences prefs;
    private PreviewView previewView;
    private ProcessCameraProvider provider;
    private ImageCapture capture;
    private Camera camera;

    private boolean front = false;
    private int flashMode = ImageCapture.FLASH_MODE_OFF;
    private int styleIdx = 0;
    private volatile boolean busy = false;

    private final List<TextView> chips = new ArrayList<>();
    private TextView flashBtn;
    private View shutter;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ActivityResultLauncher<String> permissionLauncher;

    // ------------------------------------------------------------------ setup

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("ilook", MODE_PRIVATE);
        styleIdx = Math.max(0, Math.min(Style.ALL.length - 1, prefs.getInt("style", 0)));

        buildUi();

        permissionLauncher = registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (granted) startCamera();
            else Toast.makeText(this, "Camera permission is needed to take photos", Toast.LENGTH_LONG).show();
        });

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA);
        }
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void buildUi() {
        int screenW = getResources().getDisplayMetrics().widthPixels;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        // Viewfinder, 3:4 like the photo that gets saved.
        previewView = new PreviewView(this);
        previewView.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        previewView.setScaleType(PreviewView.ScaleType.FIT_CENTER);
        root.addView(previewView, new LinearLayout.LayoutParams(screenW, screenW * 4 / 3));

        // The live colour filter must be re-applied whenever the preview (re)starts.
        previewView.getPreviewStreamState().observe(this, state -> {
            if (state == PreviewView.StreamState.STREAMING) applyPreviewLook();
        });

        // Pinch to zoom, tap to focus.
        final ScaleGestureDetector scale = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector d) {
                        if (camera == null) return true;
                        ZoomState zs = camera.getCameraInfo().getZoomState().getValue();
                        if (zs == null) return true;
                        float z = zs.getZoomRatio() * d.getScaleFactor();
                        z = Math.max(zs.getMinZoomRatio(), Math.min(zs.getMaxZoomRatio(), z));
                        camera.getCameraControl().setZoomRatio(z);
                        return true;
                    }
                });
        final GestureDetector tap = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                focusAt(e.getX(), e.getY());
                return true;
            }
        });
        previewView.setOnTouchListener((v, ev) -> {
            scale.onTouchEvent(ev);
            if (!scale.isInProgress()) tap.onTouchEvent(ev);
            return true;
        });

        // Bottom panel.
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        root.addView(panel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Style chips.
        HorizontalScrollView scroller = new HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setGravity(Gravity.CENTER);
        chipRow.setPadding(dp(12), 0, dp(12), 0);
        for (int i = 0; i < Style.ALL.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(Style.ALL[i].name);
            chip.setTextSize(14f);
            chip.setPadding(dp(16), dp(8), dp(16), dp(8));
            chip.setOnClickListener(v -> selectStyle(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(4), 0, dp(4), 0);
            chipRow.addView(chip, lp);
            chips.add(chip);
        }
        scroller.addView(chipRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        panel.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        refreshChips();

        // Controls: flash, shutter, flip.
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);

        flashBtn = new TextView(this);
        flashBtn.setTextColor(Color.WHITE);
        flashBtn.setTextSize(15f);
        flashBtn.setText(flashLabel());
        flashBtn.setPadding(dp(14), dp(10), dp(14), dp(10));
        flashBtn.setBackground(pill(0x33FFFFFF));
        flashBtn.setOnClickListener(v -> cycleFlash());

        shutter = new View(this);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Color.WHITE);
        ring.setStroke(dp(5), 0xFF555555);
        shutter.setBackground(ring);
        shutter.setOnClickListener(v -> takePhoto());

        TextView flipBtn = new TextView(this);
        flipBtn.setTextColor(Color.WHITE);
        flipBtn.setTextSize(15f);
        flipBtn.setText("Flip");
        flipBtn.setPadding(dp(14), dp(10), dp(14), dp(10));
        flipBtn.setBackground(pill(0x33FFFFFF));
        flipBtn.setOnClickListener(v -> {
            front = !front;
            bind();
        });

        controls.addView(cell(flashBtn, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                new LinearLayout.LayoutParams(0, dp(100), 1f));
        controls.addView(cell(shutter, dp(76), dp(76)), new LinearLayout.LayoutParams(0, dp(100), 1f));
        controls.addView(cell(flipBtn, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                new LinearLayout.LayoutParams(0, dp(100), 1f));
        panel.addView(controls, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(100)));

        setContentView(root);
    }

    private FrameLayout cell(View child, int w, int h) {
        FrameLayout fl = new FrameLayout(this);
        fl.addView(child, new FrameLayout.LayoutParams(w, h, Gravity.CENTER));
        return fl;
    }

    private GradientDrawable pill(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(20));
        d.setColor(color);
        return d;
    }

    private void refreshChips() {
        for (int i = 0; i < chips.size(); i++) {
            boolean on = i == styleIdx;
            TextView c = chips.get(i);
            c.setTextColor(on ? Color.BLACK : Color.WHITE);
            c.setBackground(pill(on ? 0xFFFFC107 : 0x33FFFFFF));
        }
    }

    private void selectStyle(int idx) {
        styleIdx = idx;
        prefs.edit().putInt("style", idx).apply();
        refreshChips();
        applyPreviewLook();
    }

    // ------------------------------------------------------------------ camera

    private void startCamera() {
        final ListenableFuture<ProcessCameraProvider> f = ProcessCameraProvider.getInstance(this);
        f.addListener(() -> {
            try {
                provider = f.get();
                bind();
            } catch (Exception e) {
                Toast.makeText(this, "Could not start the camera: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void bind() {
        if (provider == null) return;
        try {
            provider.unbindAll();

            Preview preview = new Preview.Builder().build();
            preview.setSurfaceProvider(previewView.getSurfaceProvider());

            // About 12 megapixels, 4:3: sharp, and quick enough to process on the phone.
            ResolutionSelector sel = new ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(new ResolutionStrategy(new Size(4000, 3000),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                    .build();
            capture = new ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setResolutionSelector(sel)
                    .setFlashMode(flashMode)
                    .build();

            CameraSelector cs = front ? CameraSelector.DEFAULT_FRONT_CAMERA : CameraSelector.DEFAULT_BACK_CAMERA;
            camera = provider.bindToLifecycle(this, cs, preview, capture);
        } catch (Exception e) {
            Toast.makeText(this, "Camera error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void focusAt(float x, float y) {
        if (camera == null) return;
        MeteringPoint pt = previewView.getMeteringPointFactory().createPoint(x, y);
        camera.getCameraControl().startFocusAndMetering(new FocusMeteringAction.Builder(pt).build());
    }

    private String flashLabel() {
        if (flashMode == ImageCapture.FLASH_MODE_ON) return "Flash: On";
        if (flashMode == ImageCapture.FLASH_MODE_AUTO) return "Flash: Auto";
        return "Flash: Off";
    }

    private void cycleFlash() {
        if (flashMode == ImageCapture.FLASH_MODE_OFF) flashMode = ImageCapture.FLASH_MODE_AUTO;
        else if (flashMode == ImageCapture.FLASH_MODE_AUTO) flashMode = ImageCapture.FLASH_MODE_ON;
        else flashMode = ImageCapture.FLASH_MODE_OFF;
        if (capture != null) capture.setFlashMode(flashMode);
        flashBtn.setText(flashLabel());
    }

    /** Shows the current look live in the viewfinder (colour only; the saved photo gets the full look). */
    private void applyPreviewLook() {
        TextureView tv = findTexture(previewView);
        if (tv == null) return;
        Style st = Style.ALL[styleIdx];
        if (st.identity) {
            tv.setLayerType(View.LAYER_TYPE_NONE, null);
            return;
        }
        Paint p = new Paint();
        p.setColorFilter(new ColorMatrixColorFilter(new ColorMatrix(st.previewMatrix())));
        tv.setLayerType(View.LAYER_TYPE_HARDWARE, p);
    }

    private static TextureView findTexture(View v) {
        if (v instanceof TextureView) return (TextureView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextureView t = findTexture(g.getChildAt(i));
                if (t != null) return t;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ taking and saving photos

    private void takePhoto() {
        if (capture == null || busy) return;
        busy = true;
        shutter.setAlpha(0.4f);
        final Style st = Style.ALL[styleIdx];

        capture.takePicture(worker, new ImageCapture.OnImageCapturedCallback() {
            @Override
            public void onCaptureSuccess(ImageProxy image) {
                Bitmap bmp;
                try {
                    bmp = image.toBitmap();
                    int rot = image.getImageInfo().getRotationDegrees();
                    if (rot != 0) {
                        Matrix m = new Matrix();
                        m.postRotate(rot);
                        Bitmap rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
                        bmp.recycle();
                        bmp = rotated;
                    }
                } catch (Throwable t) {
                    image.close();
                    done("Could not read the photo: " + t.getMessage());
                    return;
                }
                image.close();
                finishPhoto(bmp, st);
            }

            @Override
            public void onError(ImageCaptureException e) {
                done("Capture failed: " + e.getMessage());
            }
        });
    }

    /** Runs on the worker thread: apply the look, save, tell the user. */
    private void finishPhoto(Bitmap bmp, Style st) {
        Bitmap out = bmp;
        try {
            out = applyStyle(bmp, st);
        } catch (Throwable t) {
            out = bmp; // never lose a photo: save it without the look if processing fails
        }
        Uri uri = savePhoto(out);
        done(uri != null ? "Saved to Pictures/iLook" : "Could not save the photo");
    }

    private static Bitmap applyStyle(Bitmap src, Style st) throws Exception {
        if (st.identity) return src;
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        ColorEngine.process(px, w, h, st);
        Bitmap out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        src.recycle();
        return out;
    }

    private Uri savePhoto(Bitmap bmp) {
        String name = "iLook_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg";
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/iLook");
        cv.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
        if (uri == null) return null;
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
            if (os == null || !bmp.compress(Bitmap.CompressFormat.JPEG, 96, os)) {
                throw new RuntimeException("write failed");
            }
            ContentValues ok = new ContentValues();
            ok.put(MediaStore.Images.Media.IS_PENDING, 0);
            getContentResolver().update(uri, ok, null, null);
            return uri;
        } catch (Exception e) {
            getContentResolver().delete(uri, null, null);
            return null;
        }
    }

    private void done(final String message) {
        runOnUiThread(() -> {
            busy = false;
            shutter.setAlpha(1f);
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        });
    }
}
