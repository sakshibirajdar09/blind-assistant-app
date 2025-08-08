package com.example.objectdetectionlivefeed;

import android.Manifest;
import android.app.Fragment;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraManager;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.speech.tts.TextToSpeech;
import android.util.Log;
import android.util.Size;
import android.util.TypedValue;
import android.view.Surface;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.example.objectdetectionlivefeed.Drawing.BorderedText;
import com.example.objectdetectionlivefeed.Drawing.MultiBoxTracker;
import com.example.objectdetectionlivefeed.Drawing.OverlayView;
import com.example.objectdetectionlivefeed.ML.Classifier;
import com.example.objectdetectionlivefeed.livefeed.CameraConnectionFragment;
import com.example.objectdetectionlivefeed.livefeed.ImageUtils;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.*;

public class MainActivity extends AppCompatActivity implements ImageReader.OnImageAvailableListener {

    private Classifier classifier;
    private TextView resultTV;
    private Handler handler;
    private Matrix frameToCropTransform;
    private int sensorOrientation;
    private Matrix cropToFrameTransform;
    private static final int TF_OD_API_INPUT_SIZE = 416;
    private static final float MINIMUM_CONFIDENCE_TF_OD_API = 0.5f;
    private static final boolean MAINTAIN_ASPECT = false;
    private static final float TEXT_SIZE_DIP = 10;
    private OverlayView trackingOverlay;
    private BorderedText borderedText;

    private Bitmap rgbFrameBitmap = null;
    private Bitmap croppedBitmap = null;
    private MultiBoxTracker tracker;
    private boolean isProcessingFrame = false;
    private byte[][] yuvBytes = new byte[3][];
    private int[] rgbBytes = null;
    private int yRowStride;
    private Runnable postInferenceCallback;
    private Runnable imageConverter;
    private Set<String> announcedObjects = new HashSet<>();
    private TextToSpeech tts;
    private Map<String, String> hindiTranslations;

    private boolean isHindi = true;
    private Button btnSwitchLang;

    int previewHeight = 0, previewWidth = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        handler = new Handler();
        resultTV = findViewById(R.id.textView);
        tracker = new MultiBoxTracker(this);
        btnSwitchLang = findViewById(R.id.btnSwitchLang);

        btnSwitchLang.setOnClickListener(v -> {
            isHindi = !isHindi;
            setTTSLanguage();
            btnSwitchLang.setText(isHindi ? "Switch to English" : "Switch to Hindi");
        });

        // Hindi translations
        hindiTranslations = new HashMap<>();
        String[] englishLabels = {"person", "bicycle", "car", "motorbike", "aeroplane", "bus", "train", "truck", "boat", "traffic light", "fire hydrant", "stop sign", "parking meter", "bench", "bird", "cat", "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe", "backpack", "umbrella", "handbag", "tie", "suitcase", "frisbee", "skis", "snowboard", "sports ball", "kite", "baseball bat", "baseball glove", "skateboard", "surfboard", "tennis racket", "bottle", "wine glass", "cup", "fork", "knife", "spoon", "bowl", "banana", "apple", "sandwich", "orange", "broccoli", "carrot", "hot dog", "pizza", "donut", "cake", "chair", "sofa", "potted plant", "bed", "dining table", "toilet", "tvmonitor", "laptop", "mouse", "remote", "keyboard", "cell phone", "microwave", "oven", "toaster", "sink", "refrigerator", "book", "clock", "vase", "scissors", "teddy bear", "hair drier", "toothbrush"};
        String[] hindiLabels = {"व्यक्ति", "साइकिल", "कार", "मोटरसाइकिल", "विमान", "बस", "ट्रेन", "ट्रक", "नाव", "ट्रैफिक लाइट", "फायर हाइड्रेंट", "रुकने का संकेत", "पार्किंग मीटर", "बेंच", "पक्षी", "बिल्ली", "कुत्ता", "घोड़ा", "भेड़", "गाय", "हाथी", "भालू", "ज़ेब्रा", "जिराफ़", "बैकपैक", "छाता", "हैंडबैग", "टाई", "सूटकेस", "फ्रिसबी", "स्की", "स्नोबोर्ड", "खेल की गेंद", "पतंग", "बेसबॉल बैट", "बेसबॉल ग्लव", "स्केटबोर्ड", "सर्फबोर्ड", "टेनिस रैकेट", "बोतल", "वाइन ग्लास", "कप", "कांटा", "चाकू", "चम्मच", "कटोरा", "केला", "सेब", "सैंडविच", "संतरा", "ब्रोकोली", "गाजर", "हॉट डॉग", "पिज्जा", "डोनट", "केक", "कुर्सी", "सोफा", "गमले वाला पौधा", "बिस्तर", "भोजन की मेज", "शौचालय", "टीवी मॉनिटर", "लैपटॉप", "माउस", "रिमोट", "कीबोर्ड", "मोबाइल फोन", "माइक्रोवेव", "ओवन", "टोस्टर", "सिंक", "फ्रिज", "किताब", "घड़ी", "फूलदान", "कैंची", "टेडी बियर", "हेयर ड्रायर", "टूथब्रश"};

        for (int i = 0; i < englishLabels.length; i++) {
            hindiTranslations.put(englishLabels[i], hindiLabels[i]);
        }

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                setTTSLanguage();
            }
        });

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_DENIED) {
                requestPermissions(new String[]{Manifest.permission.CAMERA}, 121);
            } else {
                setFragment();
            }
        }

        try {
            classifier = new Classifier(getAssets(), "yolov4-416.tflite", "labelmap.txt");
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private void setTTSLanguage() {
        if (tts != null) {
            tts.setLanguage(isHindi ? new Locale("hi", "IN") : Locale.ENGLISH);
        }
    }

    protected void setFragment() {
        final CameraManager manager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        String cameraId = null;
        try {
            cameraId = manager.getCameraIdList()[0];
        } catch (CameraAccessException e) {
            e.printStackTrace();
        }

        Fragment fragment;
        CameraConnectionFragment camera2Fragment = CameraConnectionFragment.newInstance(
                (size, rotation) -> {
                    previewHeight = size.getHeight();
                    previewWidth = size.getWidth();

                    borderedText = new BorderedText(TypedValue.applyDimension(
                            TypedValue.COMPLEX_UNIT_DIP, TEXT_SIZE_DIP, getResources().getDisplayMetrics()));
                    borderedText.setTypeface(Typeface.MONOSPACE);

                    tracker = new MultiBoxTracker(MainActivity.this);

                    sensorOrientation = rotation - getScreenOrientation();

                    rgbFrameBitmap = Bitmap.createBitmap(previewWidth, previewHeight, Bitmap.Config.ARGB_8888);
                    croppedBitmap = Bitmap.createBitmap(TF_OD_API_INPUT_SIZE, TF_OD_API_INPUT_SIZE, Bitmap.Config.ARGB_8888);

                    frameToCropTransform = ImageUtils.getTransformationMatrix(
                            previewWidth, previewHeight,
                            TF_OD_API_INPUT_SIZE, TF_OD_API_INPUT_SIZE,
                            sensorOrientation, MAINTAIN_ASPECT);

                    cropToFrameTransform = new Matrix();
                    frameToCropTransform.invert(cropToFrameTransform);

                    trackingOverlay = findViewById(R.id.tracking_overlay);
                    trackingOverlay.addCallback(canvas -> tracker.draw(canvas));
                    tracker.setFrameConfiguration(previewWidth, previewHeight, sensorOrientation);
                },
                this,
                R.layout.camera_fragment,
                new Size(640, 480));

        camera2Fragment.setCamera(cameraId);
        fragment = camera2Fragment;
        getFragmentManager().beginTransaction().replace(R.id.container, fragment).commit();
    }

    @Override
    public void onImageAvailable(ImageReader reader) {
        if (previewWidth == 0 || previewHeight == 0) return;
        if (rgbBytes == null) rgbBytes = new int[previewWidth * previewHeight];

        try {
            final Image image = reader.acquireLatestImage();
            if (image == null) return;
            if (isProcessingFrame) {
                image.close();
                return;
            }
            isProcessingFrame = true;

            final Image.Plane[] planes = image.getPlanes();
            fillBytes(planes, yuvBytes);
            yRowStride = planes[0].getRowStride();
            final int uvRowStride = planes[1].getRowStride();
            final int uvPixelStride = planes[1].getPixelStride();

            imageConverter = () -> ImageUtils.convertYUV420ToARGB8888(
                    yuvBytes[0], yuvBytes[1], yuvBytes[2],
                    previewWidth, previewHeight,
                    yRowStride, uvRowStride, uvPixelStride,
                    rgbBytes);

            postInferenceCallback = () -> {
                image.close();
                isProcessingFrame = false;
            };

            processImage();

        } catch (Exception e) {
            Log.d("tryError", e.getMessage());
        }
    }

    public void processImage() {
        imageConverter.run();
        rgbFrameBitmap.setPixels(rgbBytes, 0, previewWidth, 0, 0, previewWidth, previewHeight);

        final Canvas canvas = new Canvas(croppedBitmap);
        canvas.drawBitmap(rgbFrameBitmap, frameToCropTransform, null);

        new Handler().post(() -> {
            final List<Classifier.Recognition> results = classifier.recognizeImage(croppedBitmap);
            final List<Classifier.Recognition> mappedRecognitions = new ArrayList<>();
            Set<String> currentFrameObjects = new HashSet<>();

            for (final Classifier.Recognition result : results) {
                final RectF location = result.getLocation();
                if (location != null && result.getConfidence() >= MINIMUM_CONFIDENCE_TF_OD_API) {
                    cropToFrameTransform.mapRect(location);
                    result.setLocation(location);
                    mappedRecognitions.add(result);

                    String label = result.getTitle();
                    currentFrameObjects.add(label);

                    if (!announcedObjects.contains(label)) {
                        String direction = getObjectDirection(location);
                        speakObject(label, direction);
                        announcedObjects.add(label);
                    }
                }
            }

            announcedObjects.retainAll(currentFrameObjects);

            tracker.trackResults(mappedRecognitions, 10);
            trackingOverlay.postInvalidate();
            postInferenceCallback.run();
        });
    }

    private String getObjectDirection(RectF location) {
        float centerX = location.centerX();
        if (centerX < previewWidth / 3f) return isHindi ? "बाएं" : "on the left";
        else if (centerX < 2 * previewWidth / 3f) return isHindi ? "सामने" : "in front";
        else return isHindi ? "दाएं" : "on the right";
    }

    private void speakObject(String label, String direction) {
        String textToSpeak;
        if (isHindi) {
            String hindi = hindiTranslations.getOrDefault(label, label);
            textToSpeak = hindi + " " + direction + " पाया गया";
        } else {
            textToSpeak = label + " " + direction + " found";
        }

        if (tts != null && !tts.isSpeaking()) {
            tts.speak(textToSpeak, TextToSpeech.QUEUE_FLUSH, null, null);
        }
    }

    protected void fillBytes(final Image.Plane[] planes, final byte[][] yuvBytes) {
        for (int i = 0; i < planes.length; ++i) {
            final ByteBuffer buffer = planes[i].getBuffer();
            if (yuvBytes[i] == null) {
                yuvBytes[i] = new byte[buffer.capacity()];
            }
            buffer.get(yuvBytes[i]);
        }
    }

    protected int getScreenOrientation() {
        switch (getWindowManager().getDefaultDisplay().getRotation()) {
            case Surface.ROTATION_270: return 270;
            case Surface.ROTATION_180: return 180;
            case Surface.ROTATION_90: return 90;
            default: return 0;
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        if (requestCode == 121 && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            setFragment();
        }
    }

    @Override
    protected void onDestroy() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        super.onDestroy();
    }
}
