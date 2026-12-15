package com.example.wifinotifier;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiSsid;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.nio.charset.StandardCharsets;
import java.util.List;

public class WifiScannerService extends Service {

    public static volatile boolean isRunning = false;

    private static final String ACTION_STOP = "com.example.wifinotifier.ACTION_STOP";
    private static final String CHANNEL_SERVICE = "wifi_watcher_service";
    private static final String CHANNEL_ALERT = "wifi_watcher_alert";
    private static final int NOTIF_SERVICE_ID = 1;
    private static final int NOTIF_ALERT_ID = 2;

    private WifiManager wifiManager;
    private NotificationManager notificationManager;
    private Handler handler;

    private String targetAp = "";
    private long scanIntervalMs = 30_000L;

    private boolean isCurrentlyVisible = false;
    private int missedScans = 0;

    private final Runnable scanRunnable = new Runnable() {
        @Override
        public void run() {
            triggerWifiScan();
            handler.postDelayed(this, scanIntervalMs);
        }
    };

    private final BroadcastReceiver wifiReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (WifiManager.SCAN_RESULTS_AVAILABLE_ACTION.equals(intent.getAction())) {
                processScanResults();
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        wifiManager = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        handler = new Handler(Looper.getMainLooper());

        createNotificationChannels();

        IntentFilter filter = new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(wifiReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(wifiReceiver, filter);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }

        SharedPreferences prefs = getSharedPreferences(MainActivity.PREFS_NAME, MODE_PRIVATE);
        targetAp = prefs.getString(MainActivity.KEY_TARGET, "").trim();
        int intervalSec = prefs.getInt(MainActivity.KEY_INTERVAL, 30);
        scanIntervalMs = Math.max(5, intervalSec) * 1000L;

        if (targetAp.isEmpty()) {
            stopSelf();
            return START_NOT_STICKY;
        }

        Notification serviceNotification = buildServiceNotification(targetAp);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_SERVICE_ID, serviceNotification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            } else {
                startForeground(NOTIF_SERVICE_ID, serviceNotification);
            }
        } catch (Exception e) {
            stopSelf();
            return START_NOT_STICKY;
        }

        isRunning = true;
        isCurrentlyVisible = false;
        missedScans = 0;

        handler.removeCallbacks(scanRunnable);
        handler.post(scanRunnable);
        processScanResults();

        return START_STICKY;
    }

    @SuppressWarnings("deprecation")
    private void triggerWifiScan() {
        if (wifiManager == null || !wifiManager.isWifiEnabled()) {
            return;
        }
        try {
            wifiManager.startScan();
        } catch (SecurityException ignored) {
        }
    }

    private void processScanResults() {
        if (wifiManager == null || targetAp.isEmpty()) {
            return;
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }

        List<ScanResult> results;
        try {
            results = wifiManager.getScanResults();
        } catch (SecurityException e) {
            return;
        }
        if (results == null) {
            return;
        }

        ScanResult matched = null;
        for (ScanResult result : results) {
            String ssid = extractSsid(result);
            String bssid = result.BSSID != null ? result.BSSID : "";

            if (ssid.equalsIgnoreCase(targetAp) || bssid.equalsIgnoreCase(targetAp)) {
                matched = result;
                break;
            }
        }

        if (matched != null) {
            missedScans = 0;
            if (!isCurrentlyVisible) {
                isCurrentlyVisible = true;
                sendAlertNotification(extractSsid(matched), matched.BSSID, matched.level);
            }
        } else if (isCurrentlyVisible) {
            missedScans++;
            if (missedScans >= 2) {
                isCurrentlyVisible = false;
                missedScans = 0;
            }
        }
    }

    @SuppressWarnings("deprecation")
    private String extractSsid(ScanResult result) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            WifiSsid wifiSsid = result.getWifiSsid();
            if (wifiSsid != null) {
                byte[] bytes = wifiSsid.getBytes();
                if (bytes != null) {
                    return new String(bytes, StandardCharsets.UTF_8);
                }
            }
            return "";
        }
        return result.SSID != null ? result.SSID : "";
    }

    private void createNotificationChannels() {
        NotificationChannel serviceChannel = new NotificationChannel(
                CHANNEL_SERVICE,
                "Фоновый сканер Wi-Fi",
                NotificationManager.IMPORTANCE_LOW
        );
        serviceChannel.setDescription("Постоянное уведомление активного сканера");

        NotificationChannel alertChannel = new NotificationChannel(
                CHANNEL_ALERT,
                "Обнаружение точки доступа",
                NotificationManager.IMPORTANCE_HIGH
        );
        alertChannel.setDescription("Уведомления при появлении целевой сети Wi-Fi");
        alertChannel.enableVibration(true);

        notificationManager.createNotificationChannel(serviceChannel);
        notificationManager.createNotificationChannel(alertChannel);
    }

    private Notification buildServiceNotification(String target) {
        Intent openAppIntent = new Intent(this, MainActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(
                this, 0, openAppIntent, PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, WifiScannerService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, CHANNEL_SERVICE)
                .setContentTitle("Wi-Fi сканер активен")
                .setContentText("Ожидание сети: " + target)
                .setSmallIcon(R.drawable.ic_wifi)
                .setContentIntent(openPending)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        (Icon) null, "Остановить", stopPending).build())
                .build();
    }

    private void sendAlertNotification(String ssid, String bssid, int rssi) {
        String title = "Точка в зоне видимости: " + (ssid.isEmpty() ? bssid : ssid);
        String text = "BSSID: " + bssid + " | Сигнал: " + rssi + " dBm";

        Intent openAppIntent = new Intent(this, MainActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(
                this, 2, openAppIntent, PendingIntent.FLAG_IMMUTABLE);

        Notification alert = new Notification.Builder(this, CHANNEL_ALERT)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_wifi)
                .setContentIntent(openPending)
                .setAutoCancel(true)
                .build();

        notificationManager.notify(NOTIF_ALERT_ID, alert);
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        handler.removeCallbacks(scanRunnable);
        try {
            unregisterReceiver(wifiReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
