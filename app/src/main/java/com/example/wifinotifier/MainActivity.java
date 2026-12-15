package com.example.wifinotifier;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    public static final String PREFS_NAME = "wifi_watcher_prefs";
    public static final String KEY_TARGET = "target_ap";
    public static final String KEY_INTERVAL = "scan_interval_sec";
    private static final int REQ_PERMISSIONS = 1001;

    private EditText editTarget;
    private EditText editInterval;
    private Button btnToggle;
    private TextView txtStatus;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        editTarget = findViewById(R.id.editTarget);
        editInterval = findViewById(R.id.editInterval);
        btnToggle = findViewById(R.id.btnToggle);
        txtStatus = findViewById(R.id.txtStatus);

        editTarget.setText(prefs.getString(KEY_TARGET, ""));
        editInterval.setText(String.valueOf(prefs.getInt(KEY_INTERVAL, 30)));

        btnToggle.setOnClickListener(v -> {
            if (WifiScannerService.isRunning) {
                stopScanner();
            } else {
                checkPermissionsAndStart();
            }
        });

        updateUiState();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateUiState();
    }

    private void checkPermissionsAndStart() {
        String target = editTarget.getText().toString().trim();
        if (target.isEmpty()) {
            Toast.makeText(this, "Введите SSID или BSSID точки", Toast.LENGTH_SHORT).show();
            return;
        }

        List<String> missing = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }

        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]), REQ_PERMISSIONS);
            return;
        }

        startScanner();
    }

    private void startScanner() {
        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && lm != null && !lm.isLocationEnabled()) {
            Toast.makeText(this, "Включите геолокацию — без неё Android скрывает Wi-Fi", Toast.LENGTH_LONG).show();
        }

        String target = editTarget.getText().toString().trim();
        int intervalSec = 30;
        try {
            intervalSec = Math.max(5, Integer.parseInt(editInterval.getText().toString().trim()));
        } catch (NumberFormatException ignored) {
        }

        prefs.edit()
                .putString(KEY_TARGET, target)
                .putInt(KEY_INTERVAL, intervalSec)
                .apply();

        Intent serviceIntent = new Intent(this, WifiScannerService.class);
        startForegroundService(serviceIntent);

        btnToggle.setText("Остановить сканер");
        txtStatus.setText("Статус: поиск \"" + target + "\" каждые " + intervalSec + " с.");
    }

    private void stopScanner() {
        stopService(new Intent(this, WifiScannerService.class));
        btnToggle.setText("Запустить сканер");
        txtStatus.setText("Статус: остановлен");
    }

    private void updateUiState() {
        if (WifiScannerService.isRunning) {
            String target = prefs.getString(KEY_TARGET, "");
            int interval = prefs.getInt(KEY_INTERVAL, 30);
            btnToggle.setText("Остановить сканер");
            txtStatus.setText("Статус: поиск \"" + target + "\" каждые " + interval + " с.");
        } else {
            btnToggle.setText("Запустить сканер");
            txtStatus.setText("Статус: остановлен");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS) {
            boolean allGranted = grantResults.length > 0;
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }
            if (allGranted) {
                startScanner();
            } else {
                Toast.makeText(this, "Нужны разрешения на геолокацию и уведомления", Toast.LENGTH_LONG).show();
            }
        }
    }
}
