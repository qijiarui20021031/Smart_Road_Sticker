 package com.example.blemulticontrol;

 import android.Manifest;
 import android.annotation.SuppressLint;
 import android.app.Activity;
 import android.bluetooth.*;
 import android.bluetooth.le.*;
 import android.content.pm.PackageManager;
 import android.os.*;
 import android.util.Log;
 import android.view.View;
 import android.widget.*;
 import androidx.annotation.NonNull;
 import androidx.core.app.ActivityCompat;
 import java.util.*;

 public class MainActivity extends Activity {
     private static final String TAG = "BLEMultiControl";
     private static final String DEVICE_NAME = "QBLE";
     private static final UUID LED_SERVICE_UUID = UUID.fromString("19B10000-E8F2-537E-4F6C-D104768A1214");
     private static final UUID LED_CHAR_UUID = UUID.fromString("19B10001-E8F2-537E-4F6C-D104768A1214");
     private static final long SCAN_PERIOD = 5000;

     private BluetoothAdapter bluetoothAdapter;
     private BluetoothLeScanner scanner;
     private List<BluetoothDevice> targetDevices = new ArrayList<>();
     private int deviceIndex = 0;
     private byte commandToSend = 0x01;

     private Handler handler = new Handler(Looper.getMainLooper());

     private Button btnOn, btnOff;
     private TextView tvStatus;
     private TextView tvLog;

     private static final int REQ_CODE = 1001;
     private static final String[] BLE_PERMISSIONS = new String[]{
             Manifest.permission.BLUETOOTH,
             Manifest.permission.BLUETOOTH_ADMIN,
             Manifest.permission.BLUETOOTH_SCAN,
             Manifest.permission.BLUETOOTH_CONNECT,
             Manifest.permission.ACCESS_FINE_LOCATION
     };

     private boolean destroyed = false; // 标记Activity是否已销毁

     @Override
     protected void onCreate(Bundle savedInstanceState) {
         super.onCreate(savedInstanceState);
         setContentView(R.layout.activity_main);

         btnOn = findViewById(R.id.btnOn);
         btnOff = findViewById(R.id.btnOff);
         tvStatus = findViewById(R.id.tvStatus);
         tvLog = findViewById(R.id.tvLog);

         findViewById(R.id.btnA).setOnClickListener(v -> startProcess((byte) 'A'));
         findViewById(R.id.btnB).setOnClickListener(v -> startProcess((byte) 'B'));
         findViewById(R.id.btnC).setOnClickListener(v -> startProcess((byte) 'C'));
         findViewById(R.id.btnD).setOnClickListener(v -> startProcess((byte) 'D'));
         findViewById(R.id.btnE).setOnClickListener(v -> startProcess((byte) 'E'));
         findViewById(R.id.btnF).setOnClickListener(v -> startProcess((byte) 'F'));

         btnOn.setOnClickListener(v -> startProcess((byte) 0x01));
         btnOff.setOnClickListener(v -> startProcess((byte) 0x00));

         tvStatus.setText(getString(R.string.ready));
         checkAndRequestPermissions();
     }

     @Override
     protected void onDestroy() {
         destroyed = true;
         if (handler != null) {
             handler.removeCallbacksAndMessages(null);
         }
         super.onDestroy();
     }

     private boolean hasAllPermissions() {
         for (String perm : BLE_PERMISSIONS) {
             if (ActivityCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
                 return false;
             }
         }
         return true;
     }

     private void checkAndRequestPermissions() {
         if (!hasAllPermissions()) {
             ActivityCompat.requestPermissions(this, BLE_PERMISSIONS, REQ_CODE);
         } else {
             initBluetooth();
         }
     }

     private void initBluetooth() {
         BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
         bluetoothAdapter = bluetoothManager.getAdapter();
         scanner = bluetoothAdapter.getBluetoothLeScanner();
         if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled()) {
             safeToast("Please turn on Bluetooth!");
             finish();
         }
     }

     private void startProcess(byte command) {
         if (!hasAllPermissions()) {
             checkAndRequestPermissions();
             safeSetStatus(getString(R.string.permission_denied));
             return;
         }
         commandToSend = command;
         targetDevices.clear();
         deviceIndex = 0;
         safeSetEnabled(btnOn, false);
         safeSetEnabled(btnOff, false);
         safeSetStatus(getString(R.string.scanning));
         safeSetText(tvLog, "");
         appendLog("Start scanning...");
         scanDevices();
     }

     private void scanDevices() {
         if (!hasAllPermissions()) {
             checkAndRequestPermissions();
             safeSetStatus(getString(R.string.permission_denied));
             return;
         }
         ScanCallback scanCallback = new ScanCallback() {
             @Override
             public void onScanResult(int callbackType, ScanResult result) {
                 BluetoothDevice device = result.getDevice();
                 if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                     return;
                 }
                 if (DEVICE_NAME.equals(device.getName()) && !targetDevices.contains(device)) {
                     targetDevices.add(device);
                     Log.d(TAG, "Device found: " + device.getAddress());
                     appendLog("Device found: " + device.getName() + " (" + device.getAddress() + ")");
                 }
             }
             @Override
             public void onScanFailed(int errorCode) {
                 Log.e(TAG, "Scan failed: " + errorCode);
                 safeSetStatus(getString(R.string.scan_failed));
                 appendLog("Scan failed, error code: " + errorCode);
                 safeSetEnabled(btnOn, true);
                 safeSetEnabled(btnOff, true);
             }
         };

         if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
             return;
         }
         scanner.startScan(scanCallback);

         handler.postDelayed(() -> {
             if (destroyed) return;
             scanner.stopScan(scanCallback);
             if (targetDevices.isEmpty()) {
                 safeSetStatus(getString(R.string.device_not_found));
                 appendLog("No QBLE device found.");
                 safeSetEnabled(btnOn, true);
                 safeSetEnabled(btnOff, true);
             } else {
                 safeSetStatus(getString(R.string.found_devices, targetDevices.size()));
                 appendLog("Scan finished, " + targetDevices.size() + " device(s) found.");
                 deviceIndex = 0;
                 controlNextDevice();
             }
         }, SCAN_PERIOD);
     }

     private void controlNextDevice() {
         if (destroyed) return;
         if (deviceIndex >= targetDevices.size()) {
             safeSetStatus(getString(R.string.all_done));
             appendLog("All operations completed!");
             safeSetEnabled(btnOn, true);
             safeSetEnabled(btnOff, true);
             return;
         }

         BluetoothDevice device = targetDevices.get(deviceIndex);
         safeSetStatus("Controlling device " + (deviceIndex + 1) + " of " + targetDevices.size());
         appendLog("Connecting: " + device.getAddress());

         if (!hasAllPermissions() ||
                 ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
             appendLog("No Bluetooth connect permission, aborting.");
             safeSetEnabled(btnOn, true);
             safeSetEnabled(btnOff, true);
             return;
         }

         BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
             BluetoothGatt mGatt;

             @SuppressLint("MissingPermission")
             @Override
             public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
                 if (destroyed) return;
                 appendLog("onConnectionStateChange: status=" + status + ", newState=" + newState);
                 if (newState == BluetoothProfile.STATE_CONNECTED) {
                     appendLog("Ready to log connected.");
                     try {
                         String addr = gatt.getDevice() != null ? gatt.getDevice().getAddress() : "null";
                         appendLog("Connected: " + addr);
                     } catch (Exception e) {
                         appendLog("Connected: address error: " + e.getMessage());
                     }
                     appendLog("Logged connected.");

                     boolean discover = gatt.discoverServices();
                     appendLog("Called discoverServices(), returned: " + discover);
                 } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                     appendLog("Disconnected: " + gatt.getDevice().getAddress());
                     try { gatt.close(); } catch (Exception e) {}
                     handler.postDelayed(() -> {
                         if (!destroyed) {
                             deviceIndex++;
                             controlNextDevice();
                         }
                     }, 300); // 可适当缩短等待
                 }
             }

             @Override
             public void onServicesDiscovered(BluetoothGatt gatt, int status) {
                 if (destroyed) return;
                 appendLog("onServicesDiscovered: status=" + status + ", device: " + gatt.getDevice().getAddress());
                 BluetoothGattService service = gatt.getService(LED_SERVICE_UUID);
                 if (service == null) {
                     appendLog("Service not found, UUID wrong?");
                     safeSetStatus("Service not found, skipping this device");
                     safeSetEnabled(btnOn, true);
                     safeSetEnabled(btnOff, true);
                     if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                         // TODO: Consider calling
                         //    ActivityCompat#requestPermissions
                         // here to request the missing permissions, and then overriding
                         //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
                         //                                          int[] grantResults)
                         // to handle the case where the user grants the permission. See the documentation
                         // for ActivityCompat#requestPermissions for more details.
                         return;
                     }
                     gatt.disconnect();
                     return;
                 }
                 BluetoothGattCharacteristic charac = service.getCharacteristic(LED_CHAR_UUID);
                 if (charac == null) {
                     appendLog("Characteristic not found, UUID wrong?");
                     safeSetStatus("Characteristic not found, skipping this device");
                     safeSetEnabled(btnOn, true);
                     safeSetEnabled(btnOff, true);
                     gatt.disconnect();
                     return;
                 }
                 charac.setValue(new byte[]{commandToSend});
                 if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                     appendLog("No write permission, abort.");
                     safeSetEnabled(btnOn, true);
                     safeSetEnabled(btnOff, true);
                     gatt.disconnect();
                     return;
                 }
                 boolean writeOk = false;
                 try {
                     writeOk = gatt.writeCharacteristic(charac);
                 } catch (Exception e) {
                     appendLog("writeCharacteristic() exception: " + e.getMessage());
                 }
                 appendLog("Try write command, writeCharacteristic returns: " + writeOk);
                 if (!writeOk) {
                     appendLog("Write command failed, skip this device");
                     safeSetEnabled(btnOn, true);
                     safeSetEnabled(btnOff, true);
                     gatt.disconnect();
                 }
             }

             @Override
             public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
                 if (destroyed) return;
                 appendLog("Write complete: " + gatt.getDevice().getAddress()
                         + ", value=" + characteristic.getIntValue(BluetoothGattCharacteristic.FORMAT_UINT8, 0)
                         + (status == BluetoothGatt.GATT_SUCCESS ? " (Success)" : " (Fail)"));
                 if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                     // TODO: Consider calling
                     //    ActivityCompat#requestPermissions
                     // here to request the missing permissions, and then overriding
                     //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
                     //                                          int[] grantResults)
                     // to handle the case where the user grants the permission. See the documentation
                     // for ActivityCompat#requestPermissions for more details.
                     return;
                 }
                 gatt.disconnect();
             }
         };

         BluetoothGatt gatt;
         if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
             gatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
             appendLog("Called connectGatt(..., TRANSPORT_LE)");
         } else {
             gatt = device.connectGatt(this, false, gattCallback);
             appendLog("Called connectGatt(...)");
         }
     }

     // ----------- UI防闪退安全方法 -----------
     private void safeSetText(TextView view, String text) {
         if (destroyed || view == null) return;
         runOnUiThread(() -> {
             try { view.setText(text); } catch (Exception ignored) {}
         });
     }
     private void safeSetStatus(String text) {
         safeSetText(tvStatus, text);
     }
     private void safeSetEnabled(View view, boolean enabled) {
         if (destroyed || view == null) return;
         runOnUiThread(() -> {
             try { view.setEnabled(enabled); } catch (Exception ignored) {}
         });
     }
     private void safeToast(String msg) {
         if (destroyed) return;
         runOnUiThread(() -> {
             try { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); } catch (Exception ignored) {}
         });
     }
     private void appendLog(String msg) {
         if (destroyed || tvLog == null) return;
         runOnUiThread(() -> {
             try {
                 tvLog.append(msg + "\n");
                 final View parent = (View) tvLog.getParent();
                 if (parent instanceof ScrollView) {
                     parent.post(() -> ((ScrollView)parent).fullScroll(View.FOCUS_DOWN));
                 }
             } catch (Exception e) {
                 Log.e(TAG, "appendLog error: " + e.getMessage());
             }
         });
     }

     @Override
     public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
         super.onRequestPermissionsResult(requestCode, permissions, grantResults);
         if (requestCode == REQ_CODE) {
             if (hasAllPermissions()) {
                 initBluetooth();
             } else {
                 safeToast("No Bluetooth/Location permission, cannot use App");
                 finish();
             }
         }
     }
 }


//package com.example.blemulticontrol;
//
//import android.Manifest;
//import android.annotation.SuppressLint;
//import android.app.Activity;
//import android.bluetooth.BluetoothAdapter;
//import android.bluetooth.BluetoothDevice;
//import android.bluetooth.BluetoothGatt;
//import android.bluetooth.BluetoothGattCallback;
//import android.bluetooth.BluetoothGattCharacteristic;
//import android.bluetooth.BluetoothGattService;
//import android.bluetooth.BluetoothManager;
//import android.bluetooth.BluetoothProfile;
//import android.bluetooth.le.BluetoothLeScanner;
//import android.bluetooth.le.ScanCallback;
//import android.bluetooth.le.ScanFilter;
//import android.bluetooth.le.ScanRecord;
//import android.bluetooth.le.ScanResult;
//import android.bluetooth.le.ScanSettings;
//import android.content.Intent;
//import android.content.pm.PackageManager;
//import android.os.Build;
//import android.os.Bundle;
//import android.os.Handler;
//import android.os.Looper;
//import android.os.ParcelUuid;
//import android.util.Log;
//import android.view.View;
//import android.widget.Button;
//import android.widget.ScrollView;
//import android.widget.TextView;
//import android.widget.Toast;
//
//import androidx.annotation.NonNull;
//import androidx.core.app.ActivityCompat;
//
//import java.util.ArrayList;
//import java.util.Collections;
//import java.util.List;
//import java.util.UUID;
//import java.util.concurrent.atomic.AtomicBoolean;
//import android.os.ParcelUuid;
//import android.bluetooth.le.ScanFilter;
//import android.bluetooth.le.ScanSettings;
//
//
///*
// * 需要在 res/values/strings.xml 中提供的字符串键：
// *   ready, permission_denied, scanning, scan_failed, found_devices, all_done, device_not_found
// * 示例：
// *   <string name="ready">Ready</string>
// *   <string name="permission_denied">Permission denied</string>
// *   <string name="scanning">Scanning…</string>
// *   <string name="scan_failed">Scan failed</string>
// *   <string name="found_devices">Found %1$d devices</string>
// *   <string name="all_done">All done</string>
// *   <string name="device_not_found">No device found</string>
// */
//
//public class MainActivity extends Activity {
//
//    private static final String TAG = "BLEMultiControl";
//    private static final String DEVICE_NAME = "QBLE";
//
//    // 固定为你当前项目使用的 UUID
//    private static final UUID LED_SERVICE_UUID = UUID.fromString("19B10000-E8F2-537E-4F6C-D104768A1214");
//    private static final UUID LED_CHAR_UUID    = UUID.fromString("19B10001-E8F2-537E-4F6C-D104768A1214");
//
//    private static final long SCAN_PERIOD_MS  = 5_000;  // 扫描时长
//    private static final long OP_TIMEOUT_MS   = 6_000;  // 单设备操作超时，防卡死
//    private static final int  REQ_CODE        = 1001;
//
//    private BluetoothAdapter bluetoothAdapter;
//    private BluetoothLeScanner scanner;
//
//    private final List<BluetoothDevice> targetDevices = new ArrayList<>();
//    private int deviceIndex = 0;
//    private byte commandToSend = 0x01;
//
//    private final Handler handler = new Handler(Looper.getMainLooper());
//
//    private Button btnOn, btnOff;
//    private TextView tvStatus, tvLog;
//
//    private boolean destroyed = false;
//
//    private ScanCallback scanCallback;         // 成员化，便于生命周期关闭
//    private BluetoothGatt currentGatt;         // 当前活跃连接，便于统一关闭
//
//    // ===== 生命周期 =====
//
//    @Override
//    protected void onCreate(Bundle savedInstanceState) {
//        super.onCreate(savedInstanceState);
//        setContentView(R.layout.activity_main);
//
//        btnOn    = findViewById(R.id.btnOn);
//        btnOff   = findViewById(R.id.btnOff);
//        tvStatus = findViewById(R.id.tvStatus);
//        tvLog    = findViewById(R.id.tvLog);
//
//        findViewById(R.id.btnA).setOnClickListener(v -> startProcess((byte) 'A'));
//        findViewById(R.id.btnB).setOnClickListener(v -> startProcess((byte) 'B'));
//        findViewById(R.id.btnC).setOnClickListener(v -> startProcess((byte) 'C'));
//        findViewById(R.id.btnD).setOnClickListener(v -> startProcess((byte) 'D'));
//        findViewById(R.id.btnE).setOnClickListener(v -> startProcess((byte) 'E'));
//        findViewById(R.id.btnF).setOnClickListener(v -> startProcess((byte) 'F'));
//
//        btnOn.setOnClickListener(v -> startProcess((byte) 0x01));
//        btnOff.setOnClickListener(v -> startProcess((byte) 0x00));
//
//        safeSetStatus(getString(R.string.ready));
//        checkAndRequestPermissions();
//    }
//
//    @Override
//    protected void onPause() {
//        super.onPause();
//        stopScanIfNeeded();
//    }
//
//    @Override
//    protected void onDestroy() {
//        destroyed = true;
//        handler.removeCallbacksAndMessages(null);
//        stopScanIfNeeded();
//        safeCloseGatt(currentGatt);
//        super.onDestroy();
//    }
//
//    // 放在 MainActivity 类内部（任意位置）
//    private boolean isLocationEnabled() {
//        android.location.LocationManager lm =
//                (android.location.LocationManager) getSystemService(LOCATION_SERVICE);
//        if (lm == null) return true;
//        try {
//            return lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)
//                    || lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER);
//        } catch (Exception e) {
//            return true; // 某些机型可能抛异常，默认不拦截
//        }
//    }
//
//
//    // ===== 权限与蓝牙初始化 =====
//
//    private String[] requiredPermissions() {
//        if (Build.VERSION.SDK_INT >= 31) {
//            return new String[] {
//                    Manifest.permission.BLUETOOTH_SCAN,
//                    Manifest.permission.BLUETOOTH_CONNECT
//                    // 如需手机端发广告：Manifest.permission.BLUETOOTH_ADVERTISE
//            };
//        } else {
//            return new String[] {
//                    Manifest.permission.ACCESS_FINE_LOCATION,
//                    Manifest.permission.BLUETOOTH,
//                    Manifest.permission.BLUETOOTH_ADMIN
//            };
//        }
//    }
//
//    private boolean hasAllPermissions() {
//        for (String p : requiredPermissions()) {
//            if (ActivityCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
//                return false;
//            }
//        }
//        return true;
//    }
//
//    private void checkAndRequestPermissions() {
//        if (!hasAllPermissions()) {
//            ActivityCompat.requestPermissions(this, requiredPermissions(), REQ_CODE);
//        } else {
//            initBluetooth();
//        }
//    }
//
//    private void initBluetooth() {
//        BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
//        bluetoothAdapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;
//
//        if (bluetoothAdapter == null) {
//            safeToast("Bluetooth not supported");
//            finish();
//            return;
//        }
//
//        if (!bluetoothAdapter.isEnabled()) {
//            // 友好地请求开启蓝牙，而不是直接 finish()
//            try {
//                Intent enableBt = new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);
//                if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
//                    // TODO: Consider calling
//                    //    ActivityCompat#requestPermissions
//                    // here to request the missing permissions, and then overriding
//                    //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
//                    //                                          int[] grantResults)
//                    // to handle the case where the user grants the permission. See the documentation
//                    // for ActivityCompat#requestPermissions for more details.
//                    return;
//                }
//                startActivity(enableBt);
//                safeToast("Please turn on Bluetooth");
//            } catch (Exception ignored) { }
//            return;
//        }
//
//        scanner = bluetoothAdapter.getBluetoothLeScanner();
//        if (scanner == null) {
//            safeToast("BLE scanner unavailable");
//        }
//    }
//
//    // ===== 主流程：扫描 → 逐台连接/写入 → 断开推进 =====
//
//    private void startProcess(byte command) {
//        if (!hasAllPermissions()) {
//            checkAndRequestPermissions();
//            safeSetStatus(getString(R.string.permission_denied));
//            return;
//        }
//        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled()) {
//            initBluetooth();
//            safeSetStatus(getString(R.string.permission_denied));
//            return;
//        }
//
//        commandToSend = command;
//        targetDevices.clear();
//        deviceIndex = 0;
//
//        safeSetEnabled(btnOn, false);
//        safeSetEnabled(btnOff, false);
//        safeSetStatus(getString(R.string.scanning));
//        safeSetText(tvLog, "");
//        appendLog("Start scanning…");
//
//        scanDevices();
//    }
//
//
//    private void scanDevices() {
//        if (scanner == null) {
//            initBluetooth();
//            if (scanner == null) { appendLog("Scanner unavailable"); enableButtons(); return; }
//        }
//
//        // 1) 权限 + 定位开关（10/11 机型）
//        if (!ensureScanPermissions()) return;
//        if (Build.VERSION.SDK_INT < 31 && !isLocationEnabled()) {
//            appendLog("Location is OFF. Turn it on for BLE scan on Android 10/11.");
//            safeToast("请到设置开启定位开关（Android 10/11 扫描需要）");
//            return;
//        }
//
//        // 2) 不用系统层过滤；在回调里自己筛
//        ScanSettings settings = new ScanSettings.Builder()
//                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
//                .build();
//
//        scanCallback = new ScanCallback() {
//            @Override
//            public void onScanResult(int cbType, ScanResult result) {
//                BluetoothDevice d = result.getDevice();
//
//                // 读取广播里的名字（有些机型 device.getName() 恒为 null）
//                ScanRecord rec = result.getScanRecord();
//                String name = null;
//                if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
//                    // TODO: Consider calling
//                    //    ActivityCompat#requestPermissions
//                    // here to request the missing permissions, and then overriding
//                    //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
//                    //                                          int[] grantResults)
//                    // to handle the case where the user grants the permission. See the documentation
//                    // for ActivityCompat#requestPermissions for more details.
//                    return;
//                }
//                if (d != null && d.getName() != null) name = d.getName();
//                else if (rec != null && rec.getDeviceName() != null) name = rec.getDeviceName();
//
//                List<ParcelUuid> uuids = (rec != null) ? rec.getServiceUuids() : null;
//
//                appendLog("-> " + (name == null ? "(no-name)" : name)
//                        + "  " + (d != null ? d.getAddress() : "no-addr")
//                        + "  rssi=" + result.getRssi()
//                        + "  uuids=" + uuids);
//
//                // ★ 临时：把看到的设备全部加入；后续在 onServicesDiscovered() 里再过滤
//                if (d != null && !containsDevice(targetDevices, d)) {
//                    targetDevices.add(d);
//                }
//            }
//
//            @Override
//            public void onBatchScanResults(List<ScanResult> results) {
//                for (ScanResult r : results) onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, r);
//            }
//
//            @Override
//            public void onScanFailed(int errorCode) {
//                appendLog("Scan failed, code: " + errorCode);
//                safeSetStatus(getString(R.string.scan_failed));
//                enableButtons();
//            }
//        };
//
//
//
//
//        // 3) 启动扫描（无 filters）
//        scanner.startScan(null, settings, scanCallback);
//        appendLog("Scanning without system filters…");
//
//        handler.postDelayed(() -> {
//            if (destroyed) return;
//            stopScanIfNeeded();
//            if (targetDevices.isEmpty()) {
//                safeSetStatus(getString(R.string.device_not_found));
//                appendLog("No QBLE device found.");
//                enableButtons();
//            } else {
//                safeSetStatus(getString(R.string.found_devices, targetDevices.size()));
//                appendLog("Scan finished, " + targetDevices.size() + " device(s) found.");
//                deviceIndex = 0;
//                controlNextDevice();
//            }
//        }, SCAN_PERIOD_MS);
//    }
//
//
//    private void enableButtons(){ safeSetEnabled(btnOn, true); safeSetEnabled(btnOff, true); }
//
//
//    private void stopScanIfNeeded() {
//        if (scanner != null && scanCallback != null) {
//            if (Build.VERSION.SDK_INT < 31 || ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED) {
//                try { scanner.stopScan(scanCallback); } catch (Exception ignored) {}
//            }
//            scanCallback = null;
//        }
//    }
//
//    private void controlNextDevice() {
//        if (destroyed) return;
//
//        if (deviceIndex >= targetDevices.size()) {
//            safeSetStatus(getString(R.string.all_done));
//            appendLog("All operations completed!");
//            safeSetEnabled(btnOn, true);
//            safeSetEnabled(btnOff, true);
//            return;
//        }
//
//        final BluetoothDevice device = targetDevices.get(deviceIndex);
//        safeSetStatus("Controlling device " + (deviceIndex + 1) + " / " + targetDevices.size());
//        appendLog("Connecting: " + device.getAddress());
//
//        if (!hasConnectPermission()) {
//            appendLog("No Bluetooth connect permission, abort.");
//            safeSetEnabled(btnOn, true);
//            safeSetEnabled(btnOff, true);
//            return;
//        }
//
//        final AtomicBoolean wrote = new AtomicBoolean(false);
//
//        BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
//            @SuppressLint("MissingPermission")
//            @Override
//            public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
//                if (destroyed) return;
//                appendLog("onConnectionStateChange: status=" + status + ", newState=" + newState);
//
//                if (newState == BluetoothProfile.STATE_CONNECTED) {
//                    try {
//                        String addr = (gatt.getDevice() != null) ? gatt.getDevice().getAddress() : "null";
//                        appendLog("Connected: " + addr);
//                    } catch (Exception e) {
//                        appendLog("Connected: address error: " + e.getMessage());
//                    }
//                    boolean discover = gatt.discoverServices();
//                    appendLog("discoverServices(): " + discover);
//                    // 启动单设备超时
//                    startOpTimeout(gatt);
//                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
//                    appendLog("Disconnected: " + device.getAddress());
//                    safeCloseGatt(gatt);
//                    // 推进到下一台
//                    handler.postDelayed(() -> {
//                        if (!destroyed) {
//                            deviceIndex++;
//                            controlNextDevice();
//                        }
//                    }, 200);
//                }
//            }
//
//            @Override
//            public void onServicesDiscovered(BluetoothGatt gatt, int status) {
//                if (destroyed) return;
//                appendLog("onServicesDiscovered: status=" + status + ", dev=" + gatt.getDevice().getAddress());
//
//                BluetoothGattService service = gatt.getService(LED_SERVICE_UUID);
//                if (service == null) {
//                    appendLog("Service not found: " + LED_SERVICE_UUID);
//                    if (hasConnectPermission())
//                        if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
//                            // TODO: Consider calling
//                            //    ActivityCompat#requestPermissions
//                            // here to request the missing permissions, and then overriding
//                            //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
//                            //                                          int[] grantResults)
//                            // to handle the case where the user grants the permission. See the documentation
//                            // for ActivityCompat#requestPermissions for more details.
//                            return;
//                        }gatt.disconnect();
//                    return;
//                }
//
//                BluetoothGattCharacteristic ch = service.getCharacteristic(LED_CHAR_UUID);
//                if (ch == null) {
//                    appendLog("Characteristic not found: " + LED_CHAR_UUID);
//                    if (hasConnectPermission()) gatt.disconnect();
//                    return;
//                }
//
//                int props = ch.getProperties();
//                boolean canWrite = (props & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
//                        || (props & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0;
//
//                if (!canWrite) {
//                    appendLog("Characteristic not writable, props=" + props);
//                    if (hasConnectPermission()) gatt.disconnect();
//                    return;
//                }
//
//                // 依据固件特性选择：WRITE_TYPE_DEFAULT(有响应) 或 WRITE_TYPE_NO_RESPONSE
//                ch.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
//                ch.setValue(new byte[]{commandToSend});
//
//                boolean ok = false;
//                try {
//                    ok = gatt.writeCharacteristic(ch);
//                } catch (Exception e) {
//                    appendLog("writeCharacteristic() exception: " + e.getMessage());
//                }
//                appendLog("writeCharacteristic(): " + ok);
//
//                if (!ok) {
//                    if (hasConnectPermission()) gatt.disconnect();
//                }
//            }
//
//            @Override
//            public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
//                if (destroyed) return;
//                int value = -1;
//                try {
//                    Integer v = characteristic.getIntValue(BluetoothGattCharacteristic.FORMAT_UINT8, 0);
//                    value = (v != null) ? v : -1;
//                } catch (Exception ignored) {}
//
//                appendLog("Write complete: " + gatt.getDevice().getAddress()
//                        + ", value=" + value
//                        + (status == BluetoothGatt.GATT_SUCCESS ? " (Success)" : " (Fail)"));
//                wrote.set(true);
//
//                if (hasConnectPermission()) {
//                    try {
//                        if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
//                            // TODO: Consider calling
//                            //    ActivityCompat#requestPermissions
//                            // here to request the missing permissions, and then overriding
//                            //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
//                            //                                          int[] grantResults)
//                            // to handle the case where the user grants the permission. See the documentation
//                            // for ActivityCompat#requestPermissions for more details.
//                            return;
//                        }
//                        gatt.disconnect(); } catch (Exception ignored) {}
//                }
//            }
//        };
//
//        // 建立连接
//        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
//            currentGatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
//            appendLog("connectGatt(..., TRANSPORT_LE)");
//        } else {
//            currentGatt = device.connectGatt(this, false, gattCallback);
//            appendLog("connectGatt(...)");
//        }
//    }
//
//    // ===== 工具与安全封装 =====
//
//    private boolean hasConnectPermission() {
//        return Build.VERSION.SDK_INT < 31
//                || ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
//    }
//
//    private void startOpTimeout(BluetoothGatt gatt) {
//        handler.postDelayed(() -> {
//            if (destroyed) return;
//            try {
//                appendLog("Operation timeout, force disconnect");
//                if (hasConnectPermission())
//                    if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
//                        // TODO: Consider calling
//                        //    ActivityCompat#requestPermissions
//                        // here to request the missing permissions, and then overriding
//                        //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
//                        //                                          int[] grantResults)
//                        // to handle the case where the user grants the permission. See the documentation
//                        // for ActivityCompat#requestPermissions for more details.
//                        return;
//                    }gatt.disconnect();
//            } catch (Exception ignored) {}
//        }, OP_TIMEOUT_MS);
//    }
//
//    private void safeCloseGatt(BluetoothGatt g) {
//        if (g == null) return;
//        try {
//            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
//                // TODO: Consider calling
//                //    ActivityCompat#requestPermissions
//                // here to request the missing permissions, and then overriding
//                //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
//                //                                          int[] grantResults)
//                // to handle the case where the user grants the permission. See the documentation
//                // for ActivityCompat#requestPermissions for more details.
//                return;
//            }
//            g.disconnect(); } catch (Exception ignored) {}
//        try { g.close(); } catch (Exception ignored) {}
//        if (g == currentGatt) currentGatt = null;
//    }
//
//    private boolean containsDevice(List<BluetoothDevice> list, BluetoothDevice d) {
//        if (d == null) return false;
//        String a = d.getAddress();
//        for (BluetoothDevice x : list) {
//            if (a.equals(x.getAddress())) return true;
//        }
//        return false;
//    }
//
//    private void safeSetText(TextView view, String text) {
//        if (destroyed || view == null) return;
//        runOnUiThread(() -> { try { view.setText(text); } catch (Exception ignored) {} });
//    }
//
//    private void safeSetStatus(String text) { safeSetText(tvStatus, text); }
//
//    private void safeSetEnabled(View view, boolean enabled) {
//        if (destroyed || view == null) return;
//        runOnUiThread(() -> { try { view.setEnabled(enabled); } catch (Exception ignored) {} });
//    }
//
//    private void safeToast(String msg) {
//        if (destroyed) return;
//        runOnUiThread(() -> { try { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); } catch (Exception ignored) {} });
//    }
//
//    private void appendLog(String msg) {
//        if (destroyed || tvLog == null) return;
//        runOnUiThread(() -> {
//            try {
//                tvLog.append(msg + "\n");
//                View parent = (View) tvLog.getParent();
//                if (parent instanceof ScrollView) {
//                    parent.post(() -> ((ScrollView) parent).fullScroll(View.FOCUS_DOWN));
//                }
//            } catch (Exception e) {
//                Log.e(TAG, "appendLog error: " + e.getMessage());
//            }
//        });
//    }
//
//    // ===== 权限结果回调 =====
//
//    @Override
//    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
//                                           @NonNull int[] grantResults) {
//        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
//        if (requestCode == REQ_CODE) {
//            if (hasAllPermissions()) {
//                initBluetooth();
//            } else {
//                safeToast("No required permissions, cannot use App");
//                finish();
//            }
//        }
//    }
//
//    // 放在 MainActivity 类内部（任意位置都行）
//    private boolean ensureScanPermissions() {
//        if (Build.VERSION.SDK_INT >= 31) {
//            // Android 12+ 需要 BLUETOOTH_SCAN / CONNECT
//            boolean hasScan =
//                    ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN)
//                            == PackageManager.PERMISSION_GRANTED;
//            boolean hasConn =
//                    ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
//                            == PackageManager.PERMISSION_GRANTED;
//            if (!hasScan || !hasConn) {
//                ActivityCompat.requestPermissions(
//                        this,
//                        new String[]{ Manifest.permission.BLUETOOTH_SCAN,
//                                Manifest.permission.BLUETOOTH_CONNECT },
//                        REQ_CODE
//                );
//                return false;
//            }
//            return true;
//        } else {
//            // Android 10/11 需要 FINE LOCATION 才能扫描 BLE
//            boolean hasLoc =
//                    ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
//                            == PackageManager.PERMISSION_GRANTED;
//            if (!hasLoc) {
//                ActivityCompat.requestPermissions(
//                        this,
//                        new String[]{ Manifest.permission.ACCESS_FINE_LOCATION },
//                        REQ_CODE
//                );
//                return false;
//            }
//            return true;
//        }
//    }
//
//}
