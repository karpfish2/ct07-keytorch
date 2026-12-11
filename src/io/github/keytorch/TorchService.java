package io.github.keytorch;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.hardware.Camera;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Фоновый сервис управления задним светодиодом (без root):
 * постоянный свет, стробоскоп, SOS и азбука Морзе через стандартный Camera API.
 */
@SuppressWarnings("deprecation")
public final class TorchService extends Service {
    private static final String TAG = "KeyTorch";

    static final int MODE_OFF = 0;
    static final int MODE_STEADY = 1;
    static final int MODE_STROBE = 2;
    static final int MODE_SOS = 3;
    static final int MODE_MORSE = 4;

    static final String[] SPEED_NAMES = {"Медленно", "Стандарт", "Быстро"};
    static final int[] SPEED_UNIT_MS = {240, 160, 100};

    static final String[] STROBE_NAMES = {"Постоянно", "Строб 1 Гц", "Строб 2 Гц", "Строб 4 Гц", "Строб 7 Гц"};
    static final int[] STROBE_HALF_MS = {0, 500, 250, 125, 70};

    interface Listener {
        void onTorchState(int mode, boolean lampOn, int charIdx, int symIdx, String error);
    }

    private static final String A_STOP = "stop";
    private static final String A_STEADY = "steady";
    private static final String A_STROBE = "strobe";
    private static final String A_SOS = "sos";
    private static final String A_MORSE = "morse";

    private static volatile TorchService instance;
    static Listener listener;

    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread hwThread;
    private Handler hw;
    private PowerManager.WakeLock wake;
    private volatile boolean stopping;
    private volatile int lastStartId;

    private Camera camera;
    private CameraManager camMgr;
    private String cam2Id;
    private boolean useCam2;
    private boolean camLedOn;
    private ToneGenerator tone;

    volatile int mode = MODE_OFF;
    volatile boolean lampOn;
    volatile int activeChar = -1;
    volatile int activeSym = -1;
    volatile String currentText = "";
    volatile int currentSpeed = 1;
    volatile int currentStrobe = 0;
    volatile boolean currentRepeat = true;
    volatile boolean currentSound = false;

    private Morse.Plan plan;
    private int stepIdx;
    private volatile int runGen;

    static TorchService get() {
        return instance;
    }

    static void startSteady(Context c) {
        c.startService(new Intent(c, TorchService.class).setAction(A_STEADY));
    }

    static void startStrobe(Context c, int strobeIdx) {
        c.startService(new Intent(c, TorchService.class).setAction(A_STROBE)
                .putExtra("strobe", strobeIdx));
    }

    static void startSos(Context c, int speed, boolean sound) {
        c.startService(new Intent(c, TorchService.class).setAction(A_SOS)
                .putExtra("speed", speed)
                .putExtra("sound", sound));
    }

    static void startMorse(Context c, String text, boolean prosign, int speed,
                           boolean repeat, boolean sound) {
        c.startService(new Intent(c, TorchService.class).setAction(A_MORSE)
                .putExtra("text", text)
                .putExtra("prosign", prosign)
                .putExtra("speed", speed)
                .putExtra("repeat", repeat)
                .putExtra("sound", sound));
    }

    static void stop(Context c) {
        if (instance == null) return;
        c.startService(new Intent(c, TorchService.class).setAction(A_STOP));
    }

    void updateLiveParams(int speed, boolean repeat, boolean sound, int strobeIdx) {
        currentSpeed = clamp(speed, 0, SPEED_UNIT_MS.length - 1);
        currentRepeat = repeat;
        currentSound = sound;
        currentStrobe = clamp(strobeIdx, 0, STROBE_HALF_MS.length - 1);
        if (hw != null && mode != MODE_OFF && !currentSound) {
            hw.post(new Runnable() {
                @Override
                public void run() {
                    stopTone();
                }
            });
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        hwThread = new HandlerThread("torch-hw");
        hwThread.start();
        hw = new Handler(hwThread.getLooper());
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "keytorch:led");
        wake.setReferenceCounted(false);
        camMgr = (CameraManager) getSystemService(CAMERA_SERVICE);
        cam2Id = findBackFlashCamera();
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        lastStartId = id;
        String a = i != null ? i.getAction() : null;
        if (A_STOP.equals(a)) {
            stopWork(null);
            return START_NOT_STICKY;
        }
        if (A_STEADY.equals(a)) {
            currentStrobe = 0;
            currentText = "";
            beginSteady();
        } else if (A_STROBE.equals(a)) {
            currentStrobe = clamp(i.getIntExtra("strobe", 1), 1, STROBE_HALF_MS.length - 1);
            currentText = "";
            beginStrobe();
        } else if (A_SOS.equals(a)) {
            currentSpeed = clamp(i.getIntExtra("speed", 1), 0, SPEED_UNIT_MS.length - 1);
            currentSound = i.getBooleanExtra("sound", false);
            currentRepeat = true;
            currentText = "SOS";
            beginMorse(Morse.compile("SOS", true), MODE_SOS);
        } else if (A_MORSE.equals(a)) {
            String text = i.getStringExtra("text");
            boolean prosign = i.getBooleanExtra("prosign", false);
            currentSpeed = clamp(i.getIntExtra("speed", 1), 0, SPEED_UNIT_MS.length - 1);
            currentRepeat = i.getBooleanExtra("repeat", true);
            currentSound = i.getBooleanExtra("sound", false);
            Morse.Plan p = Morse.compile(text, prosign);
            if (p.isEmpty()) {
                stopWork("Нет символов для Морзе");
                return START_NOT_STICKY;
            }
            currentText = p.text;
            beginMorse(p, MODE_MORSE);
        } else if (mode == MODE_OFF) {
            stopSelfResult(id);
        }
        return START_NOT_STICKY;
    }

    private void beginSteady() {
        final int gen = ++runGen;
        mode = MODE_STEADY;
        activeChar = -1;
        activeSym = -1;
        plan = null;
        ensureForeground("Фонарик включён");
        hw.removeCallbacksAndMessages(null);
        hw.post(new Runnable() {
            @Override
            public void run() {
                if (stopping || gen != runGen) return;
                stopTone();
                String err = setHardwareLed(true);
                if (stopping) return;
                if (err != null) {
                    stopWork(err);
                    return;
                }
                lampOn = true;
                notifyListener(null);
            }
        });
    }

    private void beginStrobe() {
        final int gen = ++runGen;
        mode = MODE_STROBE;
        activeChar = -1;
        activeSym = -1;
        plan = null;
        ensureForeground("Фонарик · " + STROBE_NAMES[currentStrobe]);
        hw.removeCallbacksAndMessages(null);
        hw.post(new Runnable() {
            boolean nextOn = true;

            @Override
            public void run() {
                if (stopping || gen != runGen || mode != MODE_STROBE) return;
                stopTone();
                String err = setHardwareLed(nextOn);
                if (stopping) return;
                if (err != null) {
                    stopWork(err);
                    return;
                }
                lampOn = nextOn;
                notifyListener(null);
                nextOn = !nextOn;
                int half = STROBE_HALF_MS[clamp(currentStrobe, 1, STROBE_HALF_MS.length - 1)];
                hw.postDelayed(this, half);
            }
        });
    }

    private void beginMorse(final Morse.Plan p, final int targetMode) {
        final int gen = ++runGen;
        mode = targetMode;
        plan = p;
        stepIdx = 0;
        activeChar = -1;
        activeSym = -1;
        String label = targetMode == MODE_SOS ? "Сигнал SOS" : ("Морзе: " + p.text);
        ensureForeground(label);
        hw.removeCallbacksAndMessages(null);
        hw.post(new Runnable() {
            @Override
            public void run() {
                if (stopping || gen != runGen || mode != targetMode) return;
                if (plan == null || plan.steps.length == 0) {
                    stopWork(null);
                    return;
                }
                if (stepIdx >= plan.steps.length) {
                    if (!currentRepeat) {
                        stopWork(null);
                        return;
                    }
                    stepIdx = 0;
                    applyOutput(false);
                    if (stopping) return;
                    lampOn = false;
                    activeChar = -1;
                    activeSym = -1;
                    notifyListener(null);
                    int unit = SPEED_UNIT_MS[clamp(currentSpeed, 0, SPEED_UNIT_MS.length - 1)];
                    hw.postDelayed(this, unit * 7L);
                    return;
                }
                Morse.Step st = plan.steps[stepIdx++];
                String err = applyOutput(st.on);
                if (stopping) return;
                if (err != null) {
                    stopWork(err);
                    return;
                }
                lampOn = st.on;
                activeChar = st.charIdx;
                activeSym = st.symIdx;
                notifyListener(null);
                int unit = SPEED_UNIT_MS[clamp(currentSpeed, 0, SPEED_UNIT_MS.length - 1)];
                hw.postDelayed(this, (long) st.units * unit);
            }
        });
    }

    private String applyOutput(boolean on) {
        if (currentSound) {
            if (on) startTone();
            else stopTone();
        } else {
            stopTone();
        }
        return setHardwareLed(on);
    }

    private void stopWork(final String error) {
        if (stopping) return;
        ++runGen;
        mode = MODE_OFF;
        lampOn = false;
        activeChar = -1;
        activeSym = -1;
        plan = null;
        if (hw != null) {
            hw.removeCallbacksAndMessages(null);
            hw.post(new Runnable() {
                @Override
                public void run() {
                    stopTone();
                    releaseTone();
                    setHardwareLed(false);
                    releaseCamera();
                }
            });
        }
        if (wake != null && wake.isHeld()) wake.release();
        stopForeground(true);
        notifyListener(error);
        stopSelfResult(lastStartId);
    }

    private void ensureForeground(String subtitle) {
        if (wake != null && !wake.isHeld()) wake.acquire();
        Intent open = new Intent(this, TorchActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this)
                .setSmallIcon(R.drawable.ic_stat_torch)
                .setContentTitle("Фонарик")
                .setContentText(subtitle)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
        startForeground(1, n);
    }

    private void notifyListener(final String error) {
        final int m = mode;
        final boolean on = lampOn;
        final int ci = activeChar;
        final int si = activeSym;
        main.post(new Runnable() {
            @Override
            public void run() {
                Listener l = listener;
                if (l != null) l.onTorchState(m, on, ci, si, error);
            }
        });
    }

    // ---------------- управление вспышкой через Camera API ----------------

    private String findBackFlashCamera() {
        if (camMgr == null) return null;
        try {
            String[] ids = camMgr.getCameraIdList();
            for (int i = 0; i < ids.length; i++) {
                CameraCharacteristics cc = camMgr.getCameraCharacteristics(ids[i]);
                Boolean hasFlash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(hasFlash) && facing != null
                        && facing.intValue() == CameraCharacteristics.LENS_FACING_BACK) {
                    return ids[i];
                }
            }
            if (ids.length > 0) return ids[0];
        } catch (Exception e) {
            Log.e(TAG, "findBackFlashCamera: " + e);
        }
        return null;
    }

    private String setHardwareLed(boolean on) {
        if (stopping) return null;
        if (on == camLedOn && (camera != null || useCam2)) return null;
        if (!useCam2) {
            if (camera == null && on) {
                try {
                    camera = Camera.open(0);
                } catch (Exception e) {
                    Log.e(TAG, "Camera.open failed, try Camera2: " + e);
                    camera = null;
                    useCam2 = true;
                }
                if (stopping) {
                    releaseCamera();
                    return null;
                }
            }
            if (camera != null) {
                try {
                    Camera.Parameters p = camera.getParameters();
                    if (stopping) {
                        releaseCamera();
                        return null;
                    }
                    p.setFlashMode(on ? Camera.Parameters.FLASH_MODE_TORCH
                            : Camera.Parameters.FLASH_MODE_OFF);
                    camera.setParameters(p);
                    if (stopping) {
                        releaseCamera();
                        return null;
                    }
                    camLedOn = on;
                    return null;
                } catch (Exception e) {
                    Log.e(TAG, "Camera1 setFlashMode failed: " + e);
                    releaseCamera();
                    useCam2 = true;
                }
            }
        }
        if (camMgr != null && cam2Id != null) {
            try {
                camMgr.setTorchMode(cam2Id, on);
                camLedOn = on;
                if (stopping) {
                    releaseCamera();
                    return null;
                }
                return null;
            } catch (Exception e) {
                Log.e(TAG, "Camera2 setTorchMode failed: " + e);
                camLedOn = false;
                return on ? "Не удалось включить вспышку" : null;
            }
        }
        camLedOn = false;
        return on ? "Вспышка недоступна" : null;
    }

    private void releaseCamera() {
        if (camera != null) {
            try {
                Camera.Parameters p = camera.getParameters();
                p.setFlashMode(Camera.Parameters.FLASH_MODE_OFF);
                camera.setParameters(p);
            } catch (Exception ignored) {
            }
            try {
                camera.release();
            } catch (Exception ignored) {
            }
            camera = null;
        }
        if (useCam2 && camLedOn && camMgr != null && cam2Id != null) {
            try {
                camMgr.setTorchMode(cam2Id, false);
            } catch (Exception ignored) {
            }
        }
        camLedOn = false;
        useCam2 = false;
    }

    private void startTone() {
        if (stopping) return;
        try {
            if (tone == null) {
                tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 60);
                if (stopping) {
                    releaseTone();
                    return;
                }
            }
            tone.startTone(ToneGenerator.TONE_SUP_DIAL);
            if (stopping) stopTone();
        } catch (Exception ignored) {
        }
    }

    private void stopTone() {
        if (tone != null) {
            try {
                tone.stopTone();
            } catch (Exception ignored) {
            }
        }
    }

    private void releaseTone() {
        if (tone != null) {
            try {
                tone.release();
            } catch (Exception ignored) {
            }
            tone = null;
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    @Override
    public void onDestroy() {
        stopping = true;
        ++runGen;
        mode = MODE_OFF;
        lampOn = false;
        activeChar = -1;
        activeSym = -1;
        if (hw != null) {
            hw.removeCallbacksAndMessages(null);
            final CountDownLatch released = new CountDownLatch(1);
            boolean posted = hw.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        stopTone();
                        releaseTone();
                        releaseCamera();
                    } finally {
                        released.countDown();
                    }
                }
            });
            if (!posted) released.countDown();
            try {
                if (!released.await(2, TimeUnit.SECONDS)) {
                    Log.w(TAG, "onDestroy: hw release timeout");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (wake != null && wake.isHeld()) wake.release();
        if (hwThread != null) hwThread.quitSafely();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
